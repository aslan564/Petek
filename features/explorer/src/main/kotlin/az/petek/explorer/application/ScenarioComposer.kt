/*
 * Pətək — multi-agent AI test platform. https://github.com/aslan564/Petek
 * Copyright (c) 2026 Kodcraft. Author: Aslan Aslanov.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in
 * compliance with the License. You may obtain a copy of the License at https://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software distributed under the License is
 * distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and limitations under the License.
 */

package az.petek.explorer.application

import az.petek.browser.domain.FormParts
import az.petek.campaign.domain.ActorExpression
import az.petek.campaign.domain.ActorExpressionParser
import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.EmitSpec
import az.petek.campaign.domain.IdSource
import az.petek.campaign.domain.RequestPattern
import az.petek.campaign.domain.ScenarioStep
import az.petek.campaign.domain.StepAction
import az.petek.campaign.domain.StepPhase
import az.petek.campaign.domain.TemplateRenderer
import az.petek.campaign.domain.Tenant
import az.petek.campaign.domain.TrialValue
import az.petek.campaign.domain.WaitForSpec
import az.petek.core.model.RegistrationMode
import az.petek.core.model.Role
import az.petek.explorer.domain.ActionKind
import az.petek.explorer.domain.ActionModel
import az.petek.explorer.domain.AskedArea
import az.petek.explorer.domain.CoveredIdea
import az.petek.explorer.domain.Drafts
import az.petek.explorer.domain.FieldModel
import az.petek.explorer.domain.FormClassifier
import az.petek.explorer.domain.FormModel
import az.petek.explorer.domain.FormTrials
import az.petek.explorer.domain.Keywords
import az.petek.explorer.domain.LinkPolicy
import az.petek.explorer.domain.ListPages
import az.petek.explorer.domain.MaySend
import az.petek.explorer.domain.NewRecordForms
import az.petek.explorer.domain.NotOurs
import az.petek.explorer.domain.PageModel
import az.petek.explorer.domain.Resources
import az.petek.explorer.domain.Selectors
import az.petek.explorer.domain.ShopPages
import az.petek.explorer.domain.SiteModel
import az.petek.explorer.domain.SiteModelAccumulator
import az.petek.explorer.domain.SkippedIdea
import az.petek.explorer.domain.Slugs
import az.petek.explorer.domain.TestIdea
import az.petek.explorer.domain.TestPattern
import az.petek.explorer.domain.TrialOutcome
import az.petek.explorer.domain.UrlPatterns

/**
 * Turns test ideas into campaign steps, by code only (the LLM is not involved): short `do` texts made from action
 * names, and the assertions that make each idea checkable by code (AGENTS.md rule 2):
 *
 * | idea | steps and assertions |
 * |---|---|
 * | HAPPY_PATH of CREATE | the creator types a marker text; `visible_text` of it, `oracle` contains it when the test API serves the resource, `saved_once`; emits `<resource>_created` |
 * | HAPPY_PATH of UPDATE/ASSIGN/SUBMIT | the action on the page (on the created object when the page needs one); for UPDATE also `edit_form`: the change is still there after a reload |
 * | REALTIME | receivers open the page before the creation and `wait_for` it right after; `visible_text` of the marker and `latency_max` |
 * | PERMISSION | a role that was not offered the action tries it; `not_visible` of its element, `http_status` 403 on its form's path; for something the draft did not create the page is only opened |
 * | RACE | two testers of an allowed role, `parallel`, on the created object; `only_one_succeeds` |
 * | IDEMPOTENCY of CREATE | double submit; `count` of list items with the marker equals 1, or `double_click` when no item has a test id (always for SUBMIT) |
 * | BOUNDARY of LOGIN | `wrong_login`: nothing typed and a wrong password must not get in |
 * | BOUNDARY | `empty_form`: the form with its text fields empty, a wrong e-mail or a wrong number, must not be taken like the filled one; `search_form` for a search, a filter or a sorting, which must change its list |
 *
 * Ideas it cannot express are skipped with the reason: no campaign role (admin, manager, employee) was seen using the
 * action, no observed action creates the object an action needs (or a page needs more than one object), no list
 * selector, a form without a text field, the normal use of sign-up and sign-in (the setup run functions do those), deletions
 * (never generated from an exploration), selectors with braces. Texts taken from the site never become template
 * placeholders: braces are replaced in texts, and a selector with braces is never written, so every draft validates.
 *
 * Objects are named by what the form creates: its action path's last segment (`/company/departments` ->
 * `departments`, `/tickets/new` -> `tickets`), and an object page by the segment before its id (`/tickets/{id}`).
 * A create form on an object page (a comment on `/tickets/{id}`) first needs that object created. When no step can create it but
 * the visitor saw such objects listed, the form is tried on the first one of that list (`/>/tickets/` and an asterisk).
 */
internal class ScenarioComposer(
    private val whole: SiteModel,
    private val settings: ScenarioSettings,
    private val testApi: Boolean,
    private val templates: TemplateRenderer,
    private val actors: ActorExpressionParser,
    private val readOnly: Boolean = false,
    /** What the owner asked about: its forms and lists are tried first. */
    private val area: AskedArea = AskedArea.of(null, whole.target),
) {
    private val model = area.allowed(whole)

    private sealed interface Outcome {
        data class Covered(
            val stepIds: List<String>,
        ) : Outcome

        data class Skipped(
            val reason: String,
        ) : Outcome
    }

    /**
     * A step that creates objects of a resource, what it needs first, and what the others need to refer to them.
     * [page] is the address the creating step opens (a template when it is an object's page).
     */
    private data class Creator(
        val stepId: String,
        val event: String,
        val marker: String,
        val prerequisites: List<String>,
        val page: String,
    ) {
        /** The steps that bring such an object into being, in order. */
        val steps: List<String> get() = prerequisites + stepId
    }

    private val steps = mutableListOf<ScenarioStep>()
    private val stepIds = HashSet<String>()
    private val creators = LinkedHashMap<String, Creator>()
    private val creatorsByResource = LinkedHashMap<String, Creator>()

    /** Actions whose creator is being composed right now: a create form that needs its own kind of object first fails. */
    private val composing = HashSet<String>()
    val idSources = LinkedHashMap<String, IdSource>()

    /** Checks of the pages anyone may see, done in setup before anyone signs in (see [siteChecks]). */
    private val beforeSignIn = mutableListOf<ScenarioStep>()

    /** The sign-in and sign-up forms sent wrongly before anyone signs in; they write, so the pages are looked at first. */
    private val gateChecks = mutableListOf<ScenarioStep>()

    /** Changes of what earlier steps wrote ([ownOnly]). */
    private val edits = mutableListOf<ScenarioStep>()

    /** Steps that sign their tester out on the way: they come after everything else. */
    private val last = mutableListOf<ScenarioStep>()

    /** The lists of the site the draft makes no records for, worked before it writes anything. */
    private val listed = mutableListOf<ScenarioStep>()
    private val lists = mutableListOf<ScenarioStep>() // every check of a list, wherever it stands, the most telling first

    /** What the drafted `record_checks` make, as [ListPages.listedAs] calls it. */
    private val recorded = HashSet<String>()

    val mainSteps: List<ScenarioStep> get() = listed + steps + edits + last

    private val leftAside = LinkedHashMap<String, MutableList<String>>()

    /** What no step tries, by the reason: forms nobody may send or tell apart, and checks there is no time for. */
    val leftOut: Map<String, List<String>> get() = leftAside

    /** The steps that take a minute or two, and the minutes the checks of lists and records may take beside them. */
    val shortSteps: Int get() = setupSteps().size + mainSteps.size - mainSteps.count { minutesOf(it) > 0 }
    val longMinutes: Int get() = mainSteps.sumOf(::minutesOf)

    private fun minutesOf(step: ScenarioStep): Int =
        when ((step.action as? StepAction.Run)?.function) {
            settings.setup.listChecks -> ScenarioSettings.LIST_MINUTES
            settings.setup.recordChecks, settings.setup.controlChecks -> ScenarioSettings.RECORD_MINUTES
            else -> 0
        }

    private fun leaveOut(
        reason: String,
        what: String,
    ) {
        val named = leftAside.getOrPut(reason) { mutableListOf() }
        if (what !in named) named += what
    }

    /**
     * The main steps of [ideas]: first the steps of each action idea, in the ideas' order, then the site-wide checks of
     * all site-wide ideas together ([siteChecks]). Call it before [setupSteps]: the checks done before signing in are
     * setup steps.
     */
    fun compose(ideas: List<TestIdea>): Pair<List<CoveredIdea>, List<SkippedIdea>> {
        val covered = mutableListOf<CoveredIdea>()
        val skipped = mutableListOf<SkippedIdea>()
        val (siteWide, actions) = ideas.partition { it.pattern.siteWide }
        val ofActions =
            actions.map { idea ->
                val action = model.action(idea.actionId)
                idea to
                    when {
                        action != null -> ideaSteps(idea, action)
                        whole.action(idea.actionId) != null -> Outcome.Skipped(LEFT_ALONE)
                        else -> Outcome.Skipped("the action is not in site model v${model.version}")
                    }
            }
        // Before the checks of the pages, which end the run: following a record is more telling than one more look.
        if (!readOnly) listOf(::recordChecks, ::basketChecks, ::formParts, ::listChecks, ::markupForms, ::controlChecks).forEach { it() }
        val outcomes = ofActions + siteChecks(siteWide)
        formTrials()
        fitLongChecks()
        outcomes.forEach { (idea, outcome) ->
            when (outcome) {
                is Outcome.Covered -> covered += CoveredIdea(idea, outcome.stepIds)
                is Outcome.Skipped -> skipped += SkippedIdea(idea, outcome.reason)
            }
        }
        return covered to skipped
    }

    /** The setup: the checks done before signing in and the wrong sign-ins ([compose] makes them), then every tester passes its gate. */
    fun setupSteps(): List<ScenarioStep> = beforeSignIn + gateChecks + gateSteps()

    private fun gateSteps(): List<ScenarioStep> {
        val functions = settings.setup
        if (settings.tenant == Tenant.NONE) {
            // No company to create: every tester passes its own gate (sign-up, owner's account or visit).
            return listOf(step("gates", StepPhase.SETUP, everybody(), StepAction.Run(functions.join)))
        }
        return buildList {
            add(step("owner_signup", StepPhase.SETUP, "admin", StepAction.Run(functions.registerOwner)))
            add(step("seed", StepPhase.SETUP, "admin", StepAction.Run(functions.seedCompany)))
            val joiners =
                listOfNotNull("employee[*]".takeIf { settings.team.employee > 0 }, "manager[*]".takeIf { settings.team.manager > 0 })
            if (joiners.isNotEmpty()) add(step("join", StepPhase.SETUP, joiners.joinToString(" | "), StepAction.Run(functions.join)))
        }
    }

    private fun ideaSteps(
        idea: TestIdea,
        action: ActionModel,
    ): Outcome {
        val page = model.page(action.pageId) ?: return Outcome.Skipped("the page of the action is not in the model")
        if (idea.pattern !in REFUSED_PATTERNS && action.kind != ActionKind.DELETE && irreversible(action, page)) {
            return Outcome.Skipped("'${site(action.name)}' deletes or closes something for good; no step of a draft presses it")
        }
        if (idea.pattern !in REFUSED_PATTERNS && openAdminPage(page)) {
            return Outcome.Skipped(
                "${page.urlPattern} is an administration page open to everybody; its forms change the site for all, so they are only looked at",
            )
        }
        if (idea.pattern !in REFUSED_PATTERNS && cancels(action, page) && !isOwnObject(page)) {
            if (page.forms.none { it.submitSelector == action.selector && it.fields.isNotEmpty() }) {
                leaveOut(MaySend.CANCELS, "'${site(action.name)}' of ${page.urlPattern}")
            }
            return Outcome.Skipped("'${site(action.name)}' is pressed by no step of a draft: ${MaySend.CANCELS}")
        }
        // On the page of an object no step makes, some checks take the first one the site lists.
        if (idea.pattern !in REFUSED_PATTERNS && decides(action, page) && UrlPatterns.ID in page.urlPattern && !isOwnObject(page)) {
            return noCreator(action, page)
        }
        if (idea.pattern != TestPattern.PERMISSION && decides(action, page) && endsWhatWasThere(action, page)) {
            return Outcome.Skipped(
                "'${site(action.name)}' decides about something that was there before the run; write the step by hand if it may",
            )
        }
        if (idea.pattern == TestPattern.RACE && endsWhatWasThere(action, page)) {
            return Outcome.Skipped("'${site(action.name)}' changes something that was there before the run, so nobody races for it")
        }
        if (idea.pattern !in REFUSED_PATTERNS) {
            // An action whose form was not told apart may send any form of its page.
            val forms =
                page.forms.filter { it.submitSelector == action.selector }.ifEmpty { page.forms }
            forms.firstNotNullOfOrNull { NotOurs.reason(it, page.urlPattern) }?.let {
                return Outcome.Skipped("'${site(action.name)}' is sent by no step of a draft: $it; write the step by hand if it may")
            }
            if (!action.onlyShows && forms.ifEmpty { listOf(null) }.any { rewritesText(action.kind, it, page) }) {
                return if (idea.pattern == TestPattern.HAPPY_PATH) {
                    ownOnly(action, page)
                } else {
                    Outcome.Skipped(
                        "'${site(action.name)}' may write over a text that was there before the run; write the step by hand if it may",
                    )
                }
            }
        }
        return when (idea.pattern) {
            TestPattern.HAPPY_PATH -> happyPath(action, page)
            TestPattern.REALTIME -> realtime(action, page)
            TestPattern.PERMISSION -> permission(action, page)
            TestPattern.RACE -> race(action, page)
            TestPattern.IDEMPOTENCY -> idempotency(action, page)
            TestPattern.BOUNDARY -> boundary(action, page)
            TestPattern.DIRECT_URL -> directUrl(action, page)
            else -> Outcome.Skipped("${idea.pattern.name.lowercase()} is a site-wide check")
        }
    }

    /** One `record_checks` step per kind of record the site lets a tester make ([NewRecordForms]), whatever the ideas. */
    private fun recordChecks() {
        NewRecordForms.leftAlone(model, area).forEach { (candidate, reason) ->
            leaveOut("no record is made with it: $reason", named(candidate.form, candidate.page))
        }
        NewRecordForms
            .of(model, area)
            .sortedByDescending { area.of(it.form, it.page) }
            .filter { literal(it.submit) && literal(it.form.opener.orEmpty()) && (it.rule || maySend(it.form, it.page)) }
            .take(MAX_RECORDS)
            .forEach { (page, form, submit, list) ->
                val action = actionOf(form, page)
                val role = roleOf(form, action, page) ?: return@forEach
                val (address, _) = objectPage(page) ?: return@forEach
                val open = form.openedFrom(address)
                val sentEmpty =
                    steps.any {
                        val run = it.action as? StepAction.Run
                        run?.function == settings.setup.emptyForm && run.args["submit"] == submit && run.args["page"] == open
                    }
                val args =
                    listOfNotNull(
                        "page" to open,
                        "submit" to submit,
                        list?.let { "list" to it },
                        ("leave_out" to "below_zero").takeIf { sentEmpty },
                    )
                val id = Slugs.firstFree("${Slugs.of(action?.id ?: form.purpose).ifEmpty { "form" }}-record") { it !in stepIds }
                steps += step(id, StepPhase.MAIN, single(role), StepAction.Run(settings.setup.recordChecks, args.toMap()))
                // `/tickets/new` makes tickets; a form beside its list makes what that page is called.
                recorded += ListPages.listedAs(list ?: page.urlPattern.substringBefore('?').replace(MAKING, ""))
            }
    }

    /** `basket_checks` on the pages of a shop ([ShopPages]); the check itself says so when nothing there has a price. */
    private fun basketChecks() {
        val pages = ShopPages.of(model)
        if (area.forbidden.any(ShopPages::isBasket)) return pages.forEach { leaveOut(LEFT_ALONE, "the basket of ${it.urlPattern}") }
        pages.drop(MAX_SHOPS).forEach { leaveOut("a draft fills the baskets of at most $MAX_SHOPS pages", it.urlPattern) }
        pages.take(MAX_SHOPS).forEach { page ->
            val role = campaignRoles(page.reachableBy).firstOrNull { settings.team.count(it) > 0 } ?: return@forEach
            val (address, _) = objectPage(page) ?: return@forEach
            val id = Slugs.firstFree("${Slugs.of(page.urlPattern).ifEmpty { "shop" }}-basket") { it !in stepIds }
            steps += step(id, StepPhase.MAIN, single(role), StepAction.Run(settings.setup.basketChecks, mapOf("page" to address)))
        }
    }

    /** `form_parts` from the first part of a form in several parts: the one nobody has to pass another part to reach. */
    private fun formParts() {
        val inner = model.pages.flatMap { page -> page.forms.filter { it.behindForm }.map { page.id to it.submitSelector } }.toSet()
        model.pages
            .flatMap { page -> page.forms.filter { it.leadsOn && it.opener == null }.map { page to it } }
            .filterNot { (page, form) -> (page.id to form.submitSelector) in inner }
            // The parts with addresses of their own stand below the first one's.
            .filterNot { (page, _) ->
                model.pages.any {
                    it.id != page.id && page.urlPattern.startsWith("${it.urlPattern.trimEnd('/')}/") && it.forms.any(FormModel::leadsOn)
                }
            }.filter { (page, form) ->
                !LinkPolicy.isAdminPage(page.urlPattern) && maySend(form, page) && mayPass(form, page)
            }.forEachIndexed { place, (page, form) ->
                if (place >= MAX_PARTED) {
                    return@forEachIndexed leaveOut("a draft walks $MAX_PARTED forms in parts at most", named(form, page))
                }
                val submit = form.submitSelector?.takeIf(::literal) ?: return@forEachIndexed
                val role = campaignRoles(page.reachableBy).firstOrNull { settings.team.count(it) > 0 } ?: return@forEachIndexed
                val (address, _) = objectPage(page) ?: return@forEachIndexed
                val id = Slugs.firstFree("${Slugs.of(page.urlPattern).ifEmpty { "form" }}-parts") { it !in stepIds }
                val args = mapOf("page" to address, "submit" to submit)
                steps += step(id, StepPhase.MAIN, single(role), StepAction.Run(settings.setup.formParts, args))
            }
    }

    /** `markup_form` for the forms that make something new or search, and take a free text. */
    private fun markupForms() {
        val listOf = NewRecordForms.of(model, area).associate { (it.page.id to it.submit) to it.list }
        model.pages
            .flatMap { page -> page.forms.map { page to it } }
            .filter { (page, form) ->
                val makes = form.kind == ActionKind.CREATE || form.kind == ActionKind.SUBMIT
                form.fields.any { it.type in FREE_TEXT } && !form.behindForm && !LinkPolicy.isAdminPage(page.urlPattern) &&
                    (form.purpose == SEARCH_FORM || (makes && (UrlPatterns.ID !in page.urlPattern || isOwnObject(page))))
            }.filter { (page, form) -> maySend(form, page) && (!form.leadsOn || mayPass(form, page)) }
            .sortedByDescending { (page, form) -> area.of(form, page) }
            .forEachIndexed { place, (page, form) ->
                if (place >= MAX_MARKED) {
                    return@forEachIndexed leaveOut("a draft types a tag into $MAX_MARKED forms at most", named(form, page))
                }
                val submit = form.submitSelector?.takeIf(::literal) ?: return@forEachIndexed
                if (!literal(form.opener.orEmpty())) return@forEachIndexed
                val action = actionOf(form, page)
                val role = roleOf(form, action, page) ?: return@forEachIndexed
                val (address, _) = objectPage(page) ?: return@forEachIndexed
                val id = Slugs.firstFree("${Slugs.of(action?.id ?: form.purpose).ifEmpty { "form" }}-markup") { it !in stepIds }
                val list = listOf[page.id to submit]?.let { mapOf("list" to it) }.orEmpty()
                val args = mapOf("page" to form.openedFrom(address), "submit" to submit) + list
                steps += step(id, StepPhase.MAIN, single(role), StepAction.Run(settings.setup.markupForm, args))
            }
    }

    /**
     * `control_checks` for the buttons of the pages, one step for each role: what one role is shown another may not be. The pages
     * where people sign in or up, and those only a visitor was shown, are looked at before anybody signs in.
     */
    private fun controlChecks() {
        val pages =
            model.pages.filter { page ->
                !LinkPolicy.isAdminPage(page.urlPattern) && ',' !in page.address && literal(page.address)
            }

        fun roleOn(page: PageModel) = campaignRoles(page.reachableBy).firstOrNull { settings.team.count(it) > 0 }
        val (gates, inside) = pages.partition { page -> roleOn(page) == null || page.forms.any { it.kind in GATES } }
        pressed("gate-controls", gates, settings.team.roles.first(), StepPhase.SETUP)?.let(gateChecks::add)
        inside
            .groupBy(::roleOn)
            .forEach { (role, own) -> role?.let { pressed("${it.key}-controls", own, it, StepPhase.MAIN) }?.let(steps::add) }
    }

    private fun pressed(
        name: String,
        pages: List<PageModel>,
        role: Role,
        phase: StepPhase,
    ): ScenarioStep? {
        val open =
            pages.sortedByDescending { area.of(it) }.mapNotNull { page ->
                // One step makes no object of its own to look at, so an object's page is looked at where one is listed.
                formPage(page)?.takeIf { (_, before) -> before.isEmpty() }?.first?.let { page to it }
            }
        open.drop(MAX_PRESSED).forEach { (page, _) ->
            leaveOut("a draft presses the buttons of $MAX_PRESSED pages of a role", page.urlPattern)
        }
        val addresses = open.take(MAX_PRESSED).map { it.second }.ifEmpty { return null }
        val run = StepAction.Run(settings.setup.controlChecks, mapOf("pages" to addresses.joinToString(",")))
        return step(Slugs.firstFree(name) { it !in stepIds }, phase, single(role), run)
    }

    private fun actionOf(
        form: FormModel,
        page: PageModel,
    ) = model.actions.firstOrNull { it.pageId == page.id && it.selector == form.submitSelector }

    /** Whether every part of [form] may be sent on ([FormParts.refusal]); one that may not is named. */
    private fun mayPass(
        form: FormModel,
        page: PageModel,
    ): Boolean {
        val name = actionOf(form, page)?.name.orEmpty()
        val reason =
            FormParts.refusal(page.urlPattern, name, form.fields.map { "${it.label} ${it.name}" })
                ?: "the part behind it was not seen and may be one to leave alone".takeIf { !area.knowsTheWay(page) }
                ?: return true
        leaveOut("its parts are not gone through: $reason", named(form, page))
        return false
    }

    /**
     * One `form_trials` step per form the explorer wrote trials for, whatever the ideas: they need none of their own, as
     * the page itself says what must hold. A visitor's sign-up form is tried before anyone signs in.
     */
    private fun formTrials() {
        if (readOnly) return
        model.pages
            .flatMap { page -> page.forms.map { page to it.withTrialsOf(page) } }
            .filter { (page, form) -> maySend(form, page) && (form.trials != null || form.opener != null) }
            .sortedByDescending { (page, form) -> area.of(form, page) }
            .also { forms ->
                forms.drop(MAX_TRIED_FORMS).forEach { (page, form) ->
                    leaveOut("a draft tries the rules of at most $MAX_TRIED_FORMS forms", named(form, page))
                }
            }.take(MAX_TRIED_FORMS)
            .forEach { (page, form) ->
                val submit = form.submitSelector?.takeIf(::literal) ?: return@forEach
                val args = form.trials?.let(::trialArgs).orEmpty()
                val opener = form.opener
                if ((args.size < 2 && opener == null) || (opener != null && !literal(opener))) return@forEach
                val action = actionOf(form, page)
                val signsUp = form.kind == ActionKind.REGISTER
                val role =
                    if (signsUp) {
                        settings.team.roles.first()
                    } else {
                        roleOf(form, action, page) ?: return@forEach
                    }
                val (address, _) = formPage(page) ?: return@forEach
                val open = form.openedFrom(address)
                val name = Slugs.of(action?.id ?: form.purpose).ifEmpty { "form" }
                // No idea was written for a form behind a button: what every form must refuse is tried here.
                if (opener != null && form.kind in SENT_EMPTY && FormClassifier.READING_FORMS.none { form.purpose.startsWith(it) }) {
                    val empty = StepAction.Run(settings.setup.emptyForm, mapOf("page" to open, "submit" to submit))
                    steps += step(Slugs.firstFree("$name-empty-form") { it !in stepIds }, StepPhase.MAIN, single(role), empty)
                }
                if (args.size < 2) return@forEach
                val id = Slugs.firstFree("$name-rules") { it !in stepIds }
                val run = StepAction.Run(settings.setup.formTrials, mapOf("page" to open, "submit" to submit) + args)
                if (signsUp) {
                    gateChecks += step(id, StepPhase.SETUP, single(role), run)
                } else {
                    steps += step(id, StepPhase.MAIN, single(role), run)
                }
            }
    }

    /** Whether [form] may be tried; one that may not is named with the reason, unless there is nothing to try. */
    private fun maySend(
        form: FormModel,
        page: PageModel,
    ): Boolean {
        val action = actionOf(form, page)
        val reason =
            MaySend.refusal(form, page.urlPattern, page.reachableBy, action?.name.orEmpty(), action?.httpPath.orEmpty())
                ?: "it may write over a text that was there before the run".takeIf { rewritesText(form.kind, form, page) }
                ?: "it decides about something that was there before the run".takeIf { decidesOnOthers(form, action, page) }
                ?: MaySend.mixUp(form, page)
        if (reason != null && form.submitSelector != null && form.fields.isNotEmpty()) leaveOut(reason, named(form, page))
        return reason == null
    }

    /** Whether [form] approves, rejects, hands on or closes something no step of the draft made. */
    private fun decidesOnOthers(
        form: FormModel,
        action: ActionModel?,
        page: PageModel,
    ): Boolean {
        val name = action?.name?.takeIf { it.isNotBlank() } ?: form.purpose
        if (!MaySend.decides(form.kind, form.purpose, form.actionPath.orEmpty(), action?.name.orEmpty()) &&
            !MaySend.mayChangeTheThing(form.kind, page.urlPattern, name)
        ) {
            return false
        }
        if (UrlPatterns.ID !in page.urlPattern) return true
        // Without anything to try, no object is made for it.
        return (form.trials != null || form.opener != null) && !isOwnObject(page)
    }

    private fun named(
        form: FormModel,
        page: PageModel,
    ): String = "${site(form.purpose)} of ${page.urlPattern}"

    /** One role may find a form open on the page and another behind a button: the rules the page says hold for both. */
    private fun FormModel.withTrialsOf(page: PageModel): FormModel =
        if (trials !=
            null
        ) {
            this
        } else {
            copy(trials = page.forms.firstOrNull { it.submitSelector == submitSelector && it.trials != null }?.trials)
        }

    /** Who sends [form]: somebody it was shown to. */
    private fun roleOf(
        form: FormModel,
        action: ActionModel?,
        page: PageModel,
    ): Role? {
        val seen = campaignRoles(form.seenBy).firstOrNull { settings.team.count(it) > 0 }
        return seen ?: action?.let(::actorRole) ?: campaignRoles(page.reachableBy).firstOrNull { settings.team.count(it) > 0 }
    }

    /** One `list_checks` step per page with a list ([ListPages]), whatever the ideas: what must hold is said by the page itself. */
    private fun listChecks() {
        ListPages.of(model, area, recorded).forEach { page ->
            val role = campaignRoles(page.reachableBy).firstOrNull { settings.team.count(it) > 0 } ?: return@forEach
            val open = page.open.takeIf(::literal) ?: return@forEach
            val id = Slugs.firstFree("${Slugs.of(page.urlPattern).ifEmpty { "home" }}-list") { it !in stepIds }
            // A list of one row or none has nothing to sort, search or turn: one the draft fills is worked once it did.
            val place = if (ListPages.listedAs(page.urlPattern) in recorded) steps else listed
            val check = step(id, StepPhase.MAIN, single(role), StepAction.Run(settings.setup.listChecks, mapOf("page" to open)))
            place += check
            lists += check
        }
    }

    /**
     * Checks of records and lists by turns, the most telling first, as many as a run has time for beside its other steps: the
     * others keep their time whatever a site lists. What does not fit is named.
     */
    private fun fitLongChecks() {
        val records = steps.filter { minutesOf(it) > 0 && it !in lists }
        val byTurns = (0 until maxOf(records.size, lists.size)).flatMap { listOfNotNull(records.getOrNull(it), lists.getOrNull(it)) }
        var left = ScenarioSettings.longMinutesBeside(shortSteps)
        val dropped =
            byTurns.filter { step ->
                val fits = minutesOf(step) <= left
                if (fits) left -= minutesOf(step)
                !fits
            }
        steps.removeAll(dropped)
        listed.removeAll(dropped)
        dropped.forEach { leaveOut("a run takes at most ${ScenarioSettings.LONGEST_RUN} minutes", it.id) }
    }

    /** `valid` and `trial_1`, … as the run function reads them; a trial with braces is left out ([literal]). */
    private fun trialArgs(trials: FormTrials): Map<String, String> {
        fun values(values: Map<String, String>) = values.map { (selector, value) -> "$selector = ${TrialValue.write(value)}" }
        val valid = values(trials.valid).joinToString(TRIAL_PARTS)
        if (!literal(valid)) return emptyMap()
        val written =
            trials.trials
                .map { trial ->
                    val said =
                        trial.shows.map { "shows: $it" } + trial.hides.map { "hides: $it" } +
                            trial.changes.map { "changes: ${it.label} by ${it.by}" } + listOfNotNull(trial.rule?.let { "rule: $it" })
                    (listOf(trial.expectation.name.lowercase()) + values(trial.values) + said).joinToString(TRIAL_PARTS)
                }.filter(::literal)
        return mapOf("valid" to valid) + written.mapIndexed { index, trial -> "trial_${index + 1}" to trial }
    }

    private fun openAdminPage(page: PageModel): Boolean = MaySend.isOpenAdminPage(page.urlPattern, page.reachableBy)

    /** Whether the action's button, its form or the address it sends to says that something is gone for good. */
    private fun irreversible(
        action: ActionModel,
        page: PageModel,
    ): Boolean = LinkPolicy.looksIrreversible(action.name, action.selector, action.httpPath.orEmpty(), purposeOf(action, page))

    private fun purposeOf(
        action: ActionModel,
        page: PageModel,
    ): String =
        page.forms
            .firstOrNull { it.submitSelector == action.selector }
            ?.purpose
            .orEmpty()

    private fun cancels(
        action: ActionModel,
        page: PageModel,
    ): Boolean = MaySend.cancels(action.name, action.selector, action.httpPath.orEmpty(), purposeOf(action, page))

    private fun decides(
        action: ActionModel,
        page: PageModel,
    ): Boolean =
        MaySend.decides(action.kind, action.name, action.httpPath.orEmpty(), purposeOf(action, page)) ||
            MaySend.mayChangeTheThing(action.kind, page.urlPattern, action.name)

    /** Whether [page] is that of one object a step of this draft makes ([objectPage]). */
    private fun isOwnObject(page: PageModel): Boolean = UrlPatterns.ID in page.urlPattern && objectPage(page) != null

    /**
     * The site-wide checks (Faza 13, 19) of [ideas], done by code: `site_health` for what a visitor meets while a page
     * loads (console and failed requests, slow requests, the back button, the phone layout, an expired session, the
     * site's own links) and `page_checks` for what is on it (in-page links, images, alt texts, titles and headings,
     * links to other sites, language versions). Every tester of a group works at once on a job of its own (`share: work`): each page on a
     * phone, a tablet and a desktop, dealt out among them, and dealt round again as a second look when there are more
     * testers than jobs; the links of a page are asked about once.
     *
     * Where people sign in (a site with companies, or roles seen signed in), the pages a visitor may see are checked in
     * setup, before the testers sign in, and then each role checks the pages only it saw after the scenario; the expired
     * session is checked there. A site without sign-in has one group, checked by everyone in the main steps.
     *
     * Whatever the ideas, the visitor's pages also get a look on every screen (`site_health`'s `look`, compared between
     * releases by `petek compare`): one setup step of its own, `public-look` (or `site-look` on a site without
     * sign-in), first of all. The testers are fresh visitors then: nobody has signed in, the run has written nothing a
     * page could show, and no other step has visited links yet. On a site without sign-in the site's own group runs in
     * the main steps after the scenario's writes, so its looks would show them. Pages only a role sees get no look (they
     * show what the run wrote), and a draft names no masks and no `look_*` arguments: those are the owner's to add.
     *
     * A look loads each page twice and scrolls through it, so every later visit of the tester's browser finds its
     * scripts, styles, fonts and images cached. What times a page's load ([FIRST_VISIT_CHECKS]: slow requests, the
     * page's timing) is therefore checked in the look's own step, which reads it on the first visit before the look
     * loads the page again; the visitor's pages step checks the rest.
     */
    private fun siteChecks(ideas: List<TestIdea>): List<Pair<TestIdea, Outcome>> {
        if (ideas.isEmpty()) return emptyList()
        val patterns = ideas.map { it.pattern }.toSet()
        // Where requests are timed, the pages are too: `perf` records how fast each became usable, for comparing releases.
        val health =
            patterns
                .mapNotNull { SiteChecks.HEALTH_CHECKS[it] }
                .filter { it != SiteChecks.SESSION }
                .flatMap { if (it == SiteChecks.SLOW) listOf(it, SiteChecks.PERF) else listOf(it) }
                .sortedBy { SiteChecks.CHECK_ORDER.indexOf(it) }
        // Totals, leaked words and what the page says about its list are read with whatever else is read on the page; they need no idea of their own.
        val content =
            patterns
                .mapNotNull { SiteChecks.PAGE_CHECKS[it] }
                .let { if (it.isEmpty()) it else it + SiteChecks.READ_ALONG }
                .sortedBy { SiteChecks.CHECK_ORDER.indexOf(it) }
        val signIn = settings.tenant == Tenant.COMPANY || settings.team.roles.any { it != ScenarioSettings.VISITOR }
        val stepsOf = mutableMapOf<String, MutableList<String>>()

        // An object's own page is read too, reached through the list that shows it: its address is never known beforehand.
        val examples =
            pagesSeenBy { ScenarioSettings.VISITOR.key in it.reachableBy }
                .flatMap { page ->
                    model
                        .pageByPattern(page)
                        ?.lists
                        .orEmpty()
                        .keys
                        .sorted()
                        .map { it to page }
                }.filter { (objects, _) -> model.pageByPattern(objects) != null }
                .distinctBy { it.first }
                .take(MAX_EXAMPLES)
                .map { (objects, page) -> example(page, objects) }
                .filter(::literal)

        fun group(
            prefix: String,
            phase: StepPhase,
            actor: String,
            pages: List<String>,
            healthChecks: List<String>,
        ) {
            val all =
                if (ScenarioSettings.VISITOR.key in
                    model.pageByPattern(pages.first())?.reachableBy.orEmpty()
                ) {
                    pages + examples
                } else {
                    pages
                }
            if (healthChecks.isNotEmpty()) {
                val id = Slugs.firstFree("$prefix-pages") { it !in stepIds }
                val step = checkStep(id, phase, actor, settings.setup.siteHealth, healthChecks, all)
                if (phase == StepPhase.SETUP) beforeSignIn += step else steps += step
                healthChecks.forEach { stepsOf.getOrPut(it) { mutableListOf() } += id }
            }
            // A group checks lists only where its pages have some (the visitor's).
            val lists = listsOf(pages)
            val checks = if (lists.isEmpty()) content - SiteChecks.LISTS else content
            if (checks.isNotEmpty()) {
                val id = Slugs.firstFree("$prefix-content") { it !in stepIds }
                val step = checkStep(id, phase, actor, settings.setup.pageChecks, checks, all, lists)
                if (phase == StepPhase.SETUP) beforeSignIn += step else steps += step
                checks.forEach { stepsOf.getOrPut(it) { mutableListOf() } += id }
            }
        }

        val public = pagesSeenBy { ScenarioSettings.VISITOR.key in it.reachableBy }
        val firstVisit = health.filter { it in SiteChecks.FIRST_VISIT_CHECKS }
        val look = Slugs.firstFree(if (signIn) "public-look" else "site-look") { it !in stepIds }
        val lookChecks = (firstVisit + SiteChecks.LOOK).sortedBy { SiteChecks.CHECK_ORDER.indexOf(it) }
        beforeSignIn +=
            checkStep(look, StepPhase.SETUP, everybody(), settings.setup.siteHealth, lookChecks, public.ifEmpty { listOf("home") })
        firstVisit.forEach { stepsOf.getOrPut(it) { mutableListOf() } += look }
        val visitorHealth = health - firstVisit.toSet()
        if (!signIn) {
            group("site", StepPhase.MAIN, everybody(), public.ifEmpty { listOf("home") }, visitorHealth)
        } else {
            group("public", StepPhase.SETUP, everybody(), public.ifEmpty { listOf("home") }, visitorHealth)
            val session = if (TestPattern.SESSION_EXPIRY in patterns) listOf(SiteChecks.SESSION) else emptyList()
            settings.team.roles.filter { it != ScenarioSettings.VISITOR }.forEach { role ->
                val own = pagesSeenBy { role.key in it.reachableBy && ScenarioSettings.VISITOR.key !in it.reachableBy }
                if (own.isEmpty() && session.isEmpty()) return@forEach
                val checks = if (own.isEmpty()) session else health + session
                group(role.key, StepPhase.MAIN, everyone(role), own.ifEmpty { listOf("home") }, checks)
            }
        }
        return ideas.map { idea ->
            val check = SiteChecks.HEALTH_CHECKS[idea.pattern] ?: SiteChecks.PAGE_CHECKS[idea.pattern]
            val ids = check?.let { stepsOf[it] }.orEmpty()
            idea to if (ids.isEmpty()) Outcome.Skipped("no page to check for ${idea.pattern.name.lowercase()}") else Outcome.Covered(ids)
        }
    }

    private fun checkStep(
        id: String,
        phase: StepPhase,
        actor: String,
        function: String,
        checks: List<String>,
        pages: List<String>,
        lists: String = "",
    ): ScenarioStep =
        step(
            id = id,
            phase = phase,
            actor = actor,
            action =
                StepAction.Run(
                    function,
                    mapOf(
                        "checks" to checks.joinToString(","),
                        "pages" to pages.joinToString(",", transform = ::addressOf),
                        SiteChecks.SHARE to SiteChecks.SHARE_WORK,
                        SiteChecks.DEVICES to SiteChecks.ALL_DEVICES,
                    ) + (if (lists.isEmpty()) emptyMap() else mapOf(SiteChecks.LISTS to lists)),
                ),
        )

    /**
     * The `lists` argument of `page_checks` for [pages]: `page>objects>seen` per list the visitor saw, with the object
     * page's id segment written as an asterisk (braces would be read as a placeholder).
     */
    private fun listsOf(pages: List<String>): String =
        pages
            .flatMap { page ->
                model.pageByPattern(page)?.lists.orEmpty().toSortedMap().map { (objects, seen) ->
                    "${addressOf(page)}>${objects.replace(UrlPatterns.ID, "*")}>$seen"
                }
            }.filter { literal(it.substringBefore('>')) }
            .joinToString(",")

    /** The site's own pages (no object id) seen by whom [seen] accepts, at most [MAX_SITE_PAGES]. */
    private fun pagesSeenBy(seen: (PageModel) -> Boolean): List<String> =
        model.pages
            .filter(seen)
            .map { it.urlPattern }
            .filter { UrlPatterns.ID !in it && it.startsWith("/") && literal(it) }
            .distinct()
            .take(MAX_SITE_PAGES)

    /** Every tester of the campaign. */
    private fun everybody(): String = settings.team.roles.joinToString(" | ") { everyone(it) }

    /**
     * What [action] creates, opened by its address by a second tester who did not create it: the same role's second
     * tester when there is one, else another role's. Needs the object's own page (`/notes/{id}`) in the model or seen
     * after the trial touch. Not written for objects whose pages the visitor saw (an article, a public post: the site
     * shows them to everyone), except a draft, which must not open for anyone else ([Drafts], Faza 19).
     */
    private fun directUrl(
        action: ActionModel,
        page: PageModel,
    ): Outcome {
        val role = actorRole(action) ?: return noRole(action)
        val resource = Resources.created(action, page)
        val objectPattern =
            objectPageOf(resource)
                ?: action.trial?.urlPatternAfter?.takeIf { pattern -> pattern.split('/').count { it == UrlPatterns.ID } == 1 }
                ?: return Outcome.Skipped("no page of one ${site(resource)} object was seen, so there is no address to type")
        // What a visitor sees is the site's to show to everyone; a draft must not open for anyone else all the same.
        if (Drafts.public(model, objectPattern) && !Drafts.saves(action)) {
            return Outcome.Skipped("visitors see ${site(resource)} pages ($objectPattern): the site shows them to everyone")
        }
        val other =
            when {
                settings.team.count(role) >= 2 -> {
                    "${role.key}[n=2]"
                }

                else -> {
                    settings.team.roles
                        .firstOrNull { it != role }
                        ?.let(::single)
                        ?: return Outcome.Skipped("a second tester is needed to open someone else's ${site(resource)}")
                }
            }
        val creator = creator(action, page, role) ?: return noCreator(action, page)
        val id = stepId(action, "direct-url")
        steps +=
            step(
                id = id,
                phase = StepPhase.MAIN,
                actor = other,
                action =
                    StepAction.Run(
                        settings.setup.directUrl,
                        mapOf("path" to withObject(objectPattern, creator.event), "text" to creator.marker),
                    ),
            )
        return Outcome.Covered(creator.steps + id)
    }

    /** The page of one [resource] object (`/notes/{id}`) the explorer saw, or null. */
    private fun objectPageOf(resource: String): String? =
        model.pages.map { it.urlPattern }.firstOrNull { pattern ->
            pattern.split('/').count { it == UrlPatterns.ID } == 1 && Resources.objectOf(pattern) == resource
        }

    /**
     * Whether a change may be typed over a text of an object this draft did not create. That no text was seen in [form] proves
     * nothing: a page may fill its fields after it was read, and a button may save fields that belong to no form ([form] null).
     */
    private fun rewritesText(
        kind: ActionKind,
        form: FormModel?,
        page: PageModel,
    ): Boolean =
        kind == ActionKind.UPDATE &&
            (form == null || form.fields.any { it.type in WRITTEN }) &&
            !isOwnObject(page)

    /**
     * The one step for a form that [rewritesText]: only what the run itself wrote is changed there and put back, so it comes
     * after the steps that write.
     */
    private fun ownOnly(
        action: ActionModel,
        page: PageModel,
    ): Outcome {
        val role = actorRole(action) ?: return noRole(action)
        val (open, prerequisites) = objectPage(page) ?: return noCreator(action, page)
        if (!literal(action.selector)) return braces(action.selector)
        val id = stepId(action, "edit")
        val args = mapOf("page" to open, "submit" to action.selector, "fields" to "own")
        edits += step(id, StepPhase.MAIN, single(role), StepAction.Run(settings.setup.editForm, args))
        return Outcome.Covered(prerequisites + id)
    }

    private fun happyPath(
        action: ActionModel,
        page: PageModel,
    ): Outcome {
        if (action.kind == ActionKind.LOGIN || action.kind == ActionKind.REGISTER) {
            return Outcome.Skipped("sign-up and sign-in are done by the setup run functions of every generated campaign")
        }
        val role = actorRole(action) ?: return noRole(action)
        // Nothing typed into choices, numbers and dates can be looked for afterwards, so such a form is only used.
        if (action.kind == ActionKind.CREATE && writesText(action, page)) {
            val creator = creator(action, page, role) ?: return noCreator(action, page)
            return Outcome.Covered(creator.steps)
        }
        val (open, prerequisites) =
            (if (action.kind == ActionKind.CREATE) formPage(page) else objectPage(page)) ?: return noCreator(action, page)
        val id = stepId(action, "happy")
        steps +=
            step(
                id,
                StepPhase.MAIN,
                single(role),
                StepAction.Do("${opening(open)} və '${site(action.name)}' əməliyyatını icra et${which(action, page)}"),
            )
        if (action.kind != ActionKind.UPDATE || action.onlyShows || !literal(action.selector)) return Outcome.Covered(prerequisites + id)
        // Whether a change is kept is told by code: the AI sees the page say so, not what is left of it after a reload.
        val edit = stepId(action, "edit")
        val args = mapOf("page" to open, "submit" to action.selector)
        steps += step(edit, StepPhase.MAIN, single(role), StepAction.Run(settings.setup.editForm, args))
        return Outcome.Covered(prerequisites + listOf(id, edit))
    }

    /**
     * Live delivery is only visible on a page that is open when the object is created, and the runner checks
     * `visible_text` of a `wait_for` step against the creation time (t0 + within), running steps in order. So the
     * receivers open the creator's page in a step right before the creation, and the check follows right after it:
     * a check placed after other steps would find its window already over.
     */
    private fun realtime(
        action: ActionModel,
        page: PageModel,
    ): Outcome {
        val role = actorRole(action) ?: return noRole(action)
        val seenBy = campaignRoles(action.trial?.seenLiveBy.orEmpty()).filter { it != role }
        val receivers = seenBy.ifEmpty { PREFERENCE.filter { it != role && settings.team.count(it) > 0 } }
        if (receivers.isEmpty()) return Outcome.Skipped("the generated team has no other role to receive it")
        val creator = creator(action, page, role) ?: return noCreator(action, page)
        val actor = receivers.joinToString(" | ", transform = ::everyone)
        val watchId = stepId(action, "watch")
        val id = stepId(action, "realtime")
        val watch = step(watchId, StepPhase.MAIN, actor, StepAction.Do("${opening(creator.page)} və orada qal"))
        val check =
            step(
                id = id,
                phase = StepPhase.MAIN,
                actor = actor,
                action = StepAction.None,
                waitFor = WaitForSpec(creator.event, settings.waitTimeout),
                assertions =
                    listOf(
                        AssertionSpec.VisibleText(creator.marker, settings.visibleWithin),
                        AssertionSpec.LatencyMax(settings.maxLatency),
                    ),
            )
        val at = steps.indexOfFirst { it.id == creator.stepId }
        steps.add(at + 1, check)
        steps.add(at, watch)
        return Outcome.Covered(creator.prerequisites + listOf(watchId, creator.stepId, id))
    }

    private fun permission(
        action: ActionModel,
        page: PageModel,
    ): Outcome {
        val role =
            campaignRoles(action.forbiddenRoles).firstOrNull()
                ?: return Outcome.Skipped(
                    "no campaign role was seen without '${site(action.name)}'; tell Pətək which role must not use it",
                )
        if (!literal(action.selector)) return braces(action.selector)
        val (open, prerequisites) = objectPage(page) ?: return noCreator(action, page)
        val assertions = mutableListOf<AssertionSpec>(AssertionSpec.NotVisible(text = null, selector = action.selector))
        // A site that forgets to refuse would really do it, so with somebody's own object the page is only looked at.
        val onlyLook = endsWhatWasThere(action, page)
        if (!onlyLook || UrlPatterns.ID in action.httpPath.orEmpty()) httpCheck(action, page)?.let { assertions += it }
        val id = stepId(action, "permission")
        val attempt = if (onlyLook) "$open səhifəsini aç" else "$open səhifəsini aç və '${site(action.name)}' etməyə çalış"
        steps +=
            step(
                id = id,
                phase = StepPhase.MAIN,
                actor = single(role),
                action = StepAction.Do(attempt),
                assertions = assertions,
            )
        return Outcome.Covered(prerequisites + id)
    }

    /**
     * Whether [action] deletes, changes or decides about an object this draft did not create: the page is not that of an object
     * a step makes ([objectPage]), so it is a list or the page of something the site had before. A button nobody could tell the
     * purpose of counts too.
     */
    private fun endsWhatWasThere(
        action: ActionModel,
        page: PageModel,
    ): Boolean =
        UrlPatterns.ID !in page.urlPattern &&
            (action.kind in CHANGES || irreversible(action, page) || cancels(action, page) || decides(action, page))

    private fun race(
        action: ActionModel,
        page: PageModel,
    ): Outcome {
        val name = site(action.name)
        val seen = action.allowedRoles.sorted().joinToString()
        val role =
            campaignRoles(action.allowedRoles).firstOrNull {
                settings.team.count(it) >= 2 && (it != Role.ADMIN || settings.tenant == Tenant.NONE)
            }
                ?: return Outcome.Skipped("a race needs two testers of a role that was offered '$name' (seen: $seen)")
        val (open, prerequisites) = objectPage(page) ?: return noCreator(action, page)
        val request =
            requestOf(action)
                ?: return Outcome.Skipped("the request '$name' sends was not seen, so code could not decide who won a race")
        val id = stepId(action, "race")
        steps +=
            step(
                id = id,
                phase = StepPhase.MAIN,
                actor = actors.parseList(listOf("${role.key}[n=1]", "${role.key}[n=2]")),
                action = StepAction.Do("$open səhifəsini aç və '${site(action.name)}' et"),
                parallel = true,
                assertions = listOf(AssertionSpec.OnlyOneSucceeds(request)),
            )
        return Outcome.Covered(prerequisites + id)
    }

    private fun idempotency(
        action: ActionModel,
        page: PageModel,
    ): Outcome {
        if (action.kind == ActionKind.SUBMIT) {
            return actorRole(action)?.let { doubleClick(action, page, it) } ?: noRole(action)
        }
        if (action.kind != ActionKind.CREATE) {
            return Outcome.Skipped("deleting steps are never generated from an exploration; add them to the draft by hand if wanted")
        }
        val role = actorRole(action) ?: return noRole(action)
        // What the form creates, not what the page shows: a comment form on a post's page makes comments.
        val resource = Resources.created(action, page)
        val item =
            itemOf(page, resource)?.takeIf { writesText(action, page) } ?: return doubleClick(action, page, role)
        if (!literal(item)) return braces(Selectors.testId(item))
        val (open, prerequisites) = objectPage(page) ?: return noCreator(action, page)
        // `{pass}`: every wave and the account swap submit their own text, so each count sees only its own pass.
        val marker = "Pətək təkrar ${Slugs.of(action.id)} {pass}"
        val id = stepId(action, "idempotency")
        steps +=
            step(
                id = id,
                phase = StepPhase.MAIN,
                actor = single(role),
                action =
                    StepAction.Do(
                        "$open səhifəsini aç, mətn sahələrinə '$marker' yaz və '${site(action.name)}' düyməsini tez-tez iki dəfə sıx",
                    ),
                assertions = listOf(AssertionSpec.Count("${Selectors.testId(item)}:has-text(\"$marker\")", 1)),
            )
        return Outcome.Covered(prerequisites + id)
    }

    /** Without a test id to count by, code double-clicks the button itself and reads the list (`double_click`). */
    private fun doubleClick(
        action: ActionModel,
        page: PageModel,
        role: Role,
    ): Outcome {
        val form = page.forms.firstOrNull { it.submitSelector == action.selector }
        if (form == null || form.fields.none { it.type in TEXT_FIELDS || (it.type == "number" && MONEY.containsMatchIn(it.label)) }) {
            return Outcome.Skipped(
                "no form with a text field or an amount was seen for '${site(action.name)}', so a double click cannot be told in a list",
            )
        }
        if (!literal(action.selector)) return braces(action.selector)
        val (open, prerequisites) = formPage(page) ?: return noCreator(action, page)
        val id = stepId(action, "double-click")
        val args = mapOf("page" to open, "submit" to action.selector)
        steps += step(id, StepPhase.MAIN, single(role), StepAction.Run(settings.setup.doubleClick, args))
        return Outcome.Covered(prerequisites + id)
    }

    /**
     * The form of [action] sent with its text fields empty, then filled in, then with a wrong e-mail (`empty_form`, code
     * only); a search form is searched instead (`search_form`), since an empty search is a search for everything. How long an input
     * may be was never observed, so too long input stays the owner's to add.
     */
    private fun boundary(
        action: ActionModel,
        page: PageModel,
    ): Outcome {
        if (action.kind == ActionKind.LOGIN || action.kind == ActionKind.REGISTER) return gateForm(action, page)
        val role = actorRole(action) ?: return noRole(action)
        val form = page.forms.firstOrNull { it.submitSelector == action.selector }
        // A form of nothing but choices filters or sorts what the page lists.
        val chooses = form != null && page.lists.isNotEmpty() && form.fields.isNotEmpty() && form.fields.all { it.type == "select" }
        if (form == null || (!chooses && form.fields.none { it.type in TEXT_FIELDS || it.type == "number" })) {
            return Outcome.Skipped("no form with a text field was seen for '${site(action.name)}', so nothing can be left empty")
        }
        if (!literal(action.selector)) return braces(action.selector)
        val (open, prerequisites) = formPage(page) ?: return noCreator(action, page)
        val searches = chooses || form.purpose.startsWith(SEARCH_FORM)
        val id = stepId(action, if (searches) "search" else "empty-form")
        val function = if (searches) settings.setup.searchForm else settings.setup.emptyForm
        steps +=
            step(
                id = id,
                phase = StepPhase.MAIN,
                actor = single(role),
                action = StepAction.Run(function, mapOf("page" to open, "submit" to action.selector)),
            )
        return Outcome.Covered(prerequisites + id)
    }

    /**
     * The sign-in form sent empty and with a wrong password (`wrong_login`), and the sign-up form sent empty, with a wrong
     * address and with two different passwords (`empty_form`), by one tester before anyone signs in. Where testers
     * open their own accounts, a wrong password says more when the address is a known one: that sign-in is tried at the very
     * end, by a tester who has an account by then and signs in again after it.
     */
    private fun gateForm(
        action: ActionModel,
        page: PageModel,
    ): Outcome {
        if (readOnly) return Outcome.Skipped("the site's owner has not proved it is theirs, so its sign-in and sign-up forms are not sent")
        val form = page.forms.firstOrNull { it.submitSelector == action.selector }
        if (form == null || form.fields.none { it.type == "password" }) {
            return Outcome.Skipped("no form with a password was seen for '${site(action.name)}'")
        }
        if (!literal(action.selector)) return braces(action.selector)
        if (UrlPatterns.ID in page.urlPattern || !literal(page.urlPattern)) return noCreator(action, page)
        val signsIn = action.kind == ActionKind.LOGIN
        val id = stepId(action, if (signsIn) "wrong-login" else "empty-form")
        val function = if (signsIn) settings.setup.wrongLogin else settings.setup.emptyForm
        val run = StepAction.Run(function, mapOf("page" to page.address, "submit" to action.selector))
        val owner = settings.team.roles.firstOrNull { settings.tenant == Tenant.COMPANY || settings.gateOf(it) == RegistrationMode.SELF }
        if (signsIn && owner != null) {
            last += step(id, StepPhase.MAIN, single(owner), run)
        } else {
            gateChecks += step(id, StepPhase.SETUP, single(settings.team.roles.first()), run)
        }
        return Outcome.Covered(listOf(id))
    }

    /**
     * Whether [action] saves a text of the tester's own, so that it can be looked for afterwards: its form, or the one behind
     * its button, was seen with a field for one, or a trial of it was. A button nobody saw such a field for shows no text.
     */
    private fun writesText(
        action: ActionModel,
        page: PageModel,
    ): Boolean =
        action.trial?.outcome == TrialOutcome.ACCEPTED ||
            page.forms.any { (it.submitSelector == action.selector || it.opener == action.selector) && it.fields.any(::takesText) }

    /** Whether a text of the tester's own fits the field: no amount, date, phone number, code or address of one kind. */
    private fun takesText(field: FieldModel): Boolean =
        field.type in setOf("text", "textarea") && !FormClassifier.SHAPED.containsMatchIn("${field.label} ${field.name}")

    /**
     * The step that creates an object with [action] (made once per action; the first per resource is its creator),
     * after the steps that create the object its page shows, if any. Null when that object cannot be created.
     */
    private fun creator(
        action: ActionModel,
        page: PageModel,
        role: Role,
    ): Creator? {
        creators[action.id]?.let { return it }
        if (!composing.add(action.id)) return null
        try {
            if (!writesText(action, page)) return null
            val own = objectPage(page)
            val (open, prerequisites) = own ?: formPage(page) ?: return null
            val resource = Resources.created(action, page)
            val event = Slugs.firstFree(Slugs.identifier(resource, "item") + "_created", "_") { it !in idSources && it !in usedEvents() }
            // `{pass}`: a later wave or the account swap creates a new text, never one the pages show already.
            val marker = "Pətək yoxlaması ${Slugs.of(action.id)} {pass}"
            val assertions = mutableListOf<AssertionSpec>(AssertionSpec.VisibleText(marker, settings.visibleWithin))
            // What a form on someone else's object creates has no address of its own there: its row links to that object.
            val idSource =
                if (own == null) {
                    null
                } else if (testApi && servedByTestApi(action, resource)) {
                    idSources[event] = IdSource.OracleField("/test/$resource/latest?by={self.email}", "id")
                    assertions += AssertionSpec.Oracle("/test/$resource/{last_id}", field = null, equals = null, contains = marker)
                    null
                } else {
                    action.trial
                        ?.urlPatternAfter
                        ?.let(::urlRegexOf)
                        ?.let(IdSource::UrlRegex)
                        // Without a page of its own afterwards the object is still linked from its row in the list.
                        ?: objectPageOf(resource)?.let(::urlRegexOf)?.let { IdSource.RowLink(marker, it) }
                }
            // Last, since it loads the page again: saved twice, or only shown and lost, passes every check before it.
            assertions += AssertionSpec.SavedOnce(marker, settings.visibleWithin)
            val id = stepId(action, "happy")
            steps +=
                step(
                    id = id,
                    phase = StepPhase.MAIN,
                    actor = single(role),
                    action =
                        StepAction.Do(
                            "${opening(open)} və '${site(action.name)}' ilə yeni qeyd yarat; mətn sahələrinə '$marker' yaz" +
                                when {
                                    own == null -> LOOK_AGAIN
                                    listedOn(page, action, resource) -> ""
                                    else -> LOOK_FOR_IT
                                },
                        ),
                    // The form's request is the write the receivers' delivery latency is measured from (Faza 24.10).
                    emits = EmitSpec(event, idSource, requestOf(action)),
                    assertions = assertions,
                )
            return Creator(id, event, marker, prerequisites, open).also {
                creators[action.id] = it
                if (own != null) creatorsByResource.putIfAbsent(resource, it)
            }
        } finally {
            composing.remove(action.id)
        }
    }

    /** The test id of [resource]'s items in a list on [page] (`note-item`); null when none was observed. */
    private fun itemOf(
        page: PageModel,
        resource: String,
    ): String? =
        page.testIds.firstOrNull { testId ->
            testId.endsWith(ITEM_SUFFIX) &&
                Keywords.words(testId.removeSuffix(ITEM_SUFFIX)).any { word -> Keywords.matches(word, resource) }
        }

    /**
     * Whether what [action] creates is known to show where its form leaves the creator: a list of such objects on the
     * form's own [page], or a trial touch or live update that was watched there. Otherwise the site may list it on another
     * page (a cart's orders under "My orders"), and looking for it only here would fail a site that works.
     */
    private fun listedOn(
        page: PageModel,
        action: ActionModel,
        resource: String,
    ): Boolean = itemOf(page, resource) != null || action.trial != null || model.realtime.isNotEmpty()

    /**
     * Whether the site's test API serves [resource] (Faza 25.2): the trial touch of [action] saw it answer with the object
     * it created, or the frame names the resource ([ScenarioSettings.oracleResources]); never a list assumed of a site.
     */
    private fun servedByTestApi(
        action: ActionModel,
        resource: String,
    ): Boolean = action.trial?.testApi == true || resource in settings.oracleResources

    /**
     * Where a step about [page] opens it: the page itself, or, when the page shows one object (`/tickets/{id}`), that
     * object created earlier in the draft, e.g. `/tickets/{event.tickets_created.id}`, after the steps creating it.
     * Null when the page needs an object that no observed action creates, or more than one object (only one can be
     * referred to).
     */
    private fun objectPage(page: PageModel): Pair<String, List<String>>? =
        when (page.urlPattern.split('/').count { it == UrlPatterns.ID }) {
            0 -> page.address to emptyList()
            1 -> creatorFor(Resources.objectOf(page.urlPattern))?.let { withObject(page.urlPattern, it.event) to it.steps }
            else -> null
        }

    /**
     * [objectPage], or, for a form anyone finds on an object the visitor saw listed (signing up for an event), the first
     * object of that list: such objects are the site's own, and no step of the draft can create one.
     */
    private fun formPage(page: PageModel): Pair<String, List<String>>? =
        objectPage(page)
            ?: model.pages
                .firstOrNull { page.urlPattern in it.lists && UrlPatterns.ID !in it.urlPattern }
                ?.let { example(it.urlPattern, page.urlPattern) to emptyList() }

    /** The page of the first [objects] (`/events/{id}`) listed on [page], as run functions open it. */
    private fun example(
        page: String,
        objects: String,
    ): String = "${addressOf(page)}>${objects.replace(UrlPatterns.ID, "*")}"

    /** How the page known under [pattern] is opened ([PageModel.address]); anything else stays as it is. */
    private fun addressOf(pattern: String): String = model.pageByPattern(pattern)?.address ?: pattern

    /** How a step tells the tester to open [page], an address or an [example]. */
    private fun opening(page: String): String =
        if ('>' !in page) {
            "$page səhifəsini aç"
        } else {
            "${page.substringBefore('>')} səhifəsini aç, oradakı siyahıdan birincinin öz səhifəsinə keç (${page.substringAfter('>')})"
        }

    private fun creatorFor(resource: String): Creator? {
        creatorsByResource[resource]?.let { return it }
        for (candidate in model.actions) {
            if (candidate.kind != ActionKind.CREATE) continue
            val role = actorRole(candidate) ?: continue
            val page = model.page(candidate.pageId) ?: continue
            if (Resources.created(candidate, page) != resource) continue
            // A form on such an object's own page makes something else for it, never the object itself.
            if (UrlPatterns.ID in page.urlPattern && Resources.objectOf(page.urlPattern) == resource) continue
            creator(candidate, page, role)?.let { return it }
        }
        return null
    }

    /** `http_status` for a role that must be refused: the action's form path, with the created object when it needs one. */
    private fun httpCheck(
        action: ActionModel,
        page: PageModel,
    ): AssertionSpec.HttpStatus? {
        val path = action.httpPath ?: return null
        val method = action.httpMethod?.uppercase()?.takeIf { it in WRITE_METHODS } ?: return null
        val resolved =
            when (path.split('/').count { it == UrlPatterns.ID }) {
                0 -> path
                1 -> creatorFor(Resources.objectOf(path))?.let { withObject(path, it.event) } ?: return null
                else -> return null
            }
        return AssertionSpec.HttpStatus(resolved, method, settings.forbiddenStatus)
    }

    /**
     * The request an action sends, as its form showed it, any object id in its path (`POST /tickets/[^/]+/approve`): it
     * decides a race and marks when a created object reached the target. Null when the action submits no form the
     * explorer saw.
     */
    private fun requestOf(action: ActionModel): RequestPattern? {
        val path = action.httpPath ?: return null
        val method = action.httpMethod?.uppercase()?.takeIf { it in RequestPattern.MUTATING_METHODS } ?: return null
        return RequestPattern(method, path.split('/').joinToString("/") { if (it == UrlPatterns.ID) "[^/]+" else escapeRegex(it) })
    }

    private fun withObject(
        pattern: String,
        event: String,
    ): String = pattern.replaceFirst(UrlPatterns.ID, "{event.$event.id}")

    /** `/tickets/{id}` -> regex capturing the id from the address the browser shows after creating. */
    private fun urlRegexOf(pattern: String): String? {
        if (pattern.split('/').count { it == UrlPatterns.ID } != 1) return null
        val (before, after) = pattern.split(UrlPatterns.ID, limit = 2)
        return escapeRegex(before) + "([^/?#]+)" + escapeRegex(after)
    }

    private fun escapeRegex(text: String): String = text.map { if (it in REGEX_META) "\\$it" else "$it" }.joinToString("")

    /** Campaign templates read braces as placeholders: a selector with braces would make the whole draft invalid. */
    private fun literal(selector: String): Boolean = '{' !in selector && '}' !in selector

    /** Which one is meant when several buttons of [page] say the same ("Add" beside every dish). */
    private fun which(
        action: ActionModel,
        page: PageModel,
    ): String {
        val alike = model.actions.count { it.pageId == page.id && it.name == action.name }
        return if (alike > 1 && literal(action.selector)) " (düymə: ${action.selector})" else ""
    }

    private fun braces(selector: String): Outcome =
        Outcome.Skipped("its selector ${site(selector)} contains braces, which campaign templates would read as a placeholder")

    private fun actorRole(action: ActionModel): Role? = campaignRoles(action.allowedRoles).firstOrNull { settings.team.count(it) > 0 }

    private fun campaignRoles(names: Collection<String>): List<Role> {
        val roles = names.mapNotNull(Role::fromKey).toSet()
        if (settings.tenant == Tenant.NONE) return settings.team.roles.filter { it in roles }
        return PREFERENCE.filter { it in roles }
    }

    /** The company's admin is one person; any other role (every role of a site without companies) is picked by index. */
    private fun single(role: Role): String = if (role == Role.ADMIN && settings.tenant == Tenant.COMPANY) "admin" else "${role.key}[n=1]"

    private fun everyone(role: Role): String = if (role == Role.ADMIN && settings.tenant == Tenant.COMPANY) "admin" else "${role.key}[*]"

    private fun noRole(action: ActionModel): Outcome =
        Outcome.Skipped(
            "no campaign role (${settings.team.roles.joinToString { it.key }}) was seen using '${site(action.name)}' " +
                "(seen: ${action.allowedRoles.sorted().joinToString().ifEmpty { "nobody" }})",
        )

    private fun noCreator(
        action: ActionModel,
        page: PageModel,
    ): Outcome =
        if (page.urlPattern.split('/').count { it == UrlPatterns.ID } > 1) {
            Outcome.Skipped("'${site(action.name)}' works on nested objects of ${page.urlPattern}; a draft can refer to one object only")
        } else if (UrlPatterns.ID !in page.urlPattern) {
            Outcome.Skipped("'${site(action.name)}' was seen with no field for a text, so what it makes could not be found again")
        } else {
            Outcome.Skipped(
                "'${site(action.name)}' works on one object of ${page.urlPattern}, but no observed action creates such an object",
            )
        }

    private fun stepId(
        action: ActionModel,
        suffix: String,
    ): String {
        val base = "${Slugs.of(action.id).ifEmpty { "action" }}-$suffix"
        return Slugs.firstFree(base) { stepIds.add(it) }
    }

    private fun usedEvents(): Set<String> = creators.values.map { it.event }.toSet()

    /** Site text as step text: whitespace collapsed, cut, and never a template placeholder. */
    private fun site(text: String): String {
        val collapsed = text.replace(Regex("\\s+"), " ").trim().take(MAX_SITE_TEXT)
        return if (templates.placeholders(collapsed).isNotEmpty() || '{' in collapsed || '}' in collapsed) {
            collapsed.replace('{', '(').replace('}', ')')
        } else {
            collapsed
        }
    }

    private fun step(
        id: String,
        phase: StepPhase,
        actor: String,
        action: StepAction,
        emits: EmitSpec? = null,
        waitFor: WaitForSpec? = null,
        parallel: Boolean = false,
        assertions: List<AssertionSpec> = emptyList(),
    ): ScenarioStep = step(id, phase, actors.parse(actor), action, emits, waitFor, parallel, assertions)

    private fun step(
        id: String,
        phase: StepPhase,
        actor: ActorExpression,
        action: StepAction,
        emits: EmitSpec? = null,
        waitFor: WaitForSpec? = null,
        parallel: Boolean = false,
        assertions: List<AssertionSpec> = emptyList(),
    ): ScenarioStep {
        stepIds += id
        return ScenarioStep(
            id = id,
            phase = phase,
            actors = actor,
            action = action,
            emits = emits,
            waitFor = waitFor,
            parallel = parallel,
            assertions = assertions,
            onFail = null,
            line = 0,
        )
    }

    private companion object {
        /** Forms whose empty and wrong values are tried although no idea names them. */
        val CHANGES =
            setOf(ActionKind.ASSIGN, ActionKind.APPROVE, ActionKind.REJECT) + setOf(ActionKind.UPDATE, ActionKind.DELETE, ActionKind.OTHER)
        val WRITTEN = setOf("text", "textarea")
        val SENT_EMPTY = setOf(ActionKind.CREATE, ActionKind.UPDATE, ActionKind.SUBMIT)

        /** Whether a role is refused is asked of deleting buttons too: nothing happens on a site that refuses. */
        val REFUSED_PATTERNS = setOf(TestPattern.PERMISSION, TestPattern.RACE)

        /** Added to a create whose result the explorer did not see on the form's page: the check reads the page shown last. */
        const val LOOK_FOR_IT =
            "; sonra həmin mətnin saytda göründüyünü yoxla: bu səhifədə yoxdursa, yaradılan qeydlərin siyahısını aç və orada qal"

        /** The same for a form on an object the site lists: its message names what was typed whether it was saved or not. */
        const val LOOK_AGAIN =
            "; sonra səhifəni yenidən aç və həmin mətnin saxlandığını yoxla: orada yoxdursa, yaradılan qeydlərin siyahısını aç və orada qal"

        /** Which campaign role acts when several may: the least privileged first. */
        val PREFERENCE = listOf(Role.EMPLOYEE, Role.MANAGER, Role.ADMIN)
        val WRITE_METHODS = setOf("POST", "PUT", "PATCH", "DELETE")

        /** An amount that a double click may take twice from a balance. */
        val MONEY = Regex("amount|(?<!\\p{L})sum[aă]?(?!\\p{L})|məbləğ|сумма|tutar", RegexOption.IGNORE_CASE)
        val TEXT_FIELDS = setOf("text", "textarea", "email", "tel", "url")
        const val ITEM_SUFFIX = "-item"

        /** The most pages one group of site-wide checks visits. */
        const val MAX_SITE_PAGES = 20

        /** What stands between the parts of a trial, as `form_trials` reads them. */
        const val TRIAL_PARTS = " | "
        const val MAX_TRIED_FORMS = 8

        /** Following one record through the site takes a tester about a minute. */
        const val MAX_RECORDS = 5
        const val MAX_SHOPS = 2
        private const val LEFT_ALONE = "the instructions say to leave it alone"
        const val MAX_PARTED = 2
        const val MAX_MARKED = 5
        const val MAX_PRESSED = 10
        val FREE_TEXT = setOf("text", "textarea", "search")
        val GATES = setOf(ActionKind.LOGIN, ActionKind.REGISTER)
        val MAKING = Regex("/[_-]?(?:new|create|add)(?:/.*)?$", RegexOption.IGNORE_CASE)

        /** The most kinds of object a visitor sees listed whose own page is checked as well. */
        const val MAX_EXAMPLES = 3

        /** How the explorer names a form that searches ([FormClassifier]). */
        const val SEARCH_FORM = "search form"

        const val MAX_SITE_TEXT = 60
        const val REGEX_META = ".[]{}()*+?^$|\\"
    }
}
