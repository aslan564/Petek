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

import az.petek.browser.domain.TargetPaths
import az.petek.campaign.domain.ActorExpressionParser
import az.petek.campaign.domain.Campaign
import az.petek.campaign.domain.CampaignSettings
import az.petek.campaign.domain.CampaignValidator
import az.petek.campaign.domain.DefaultActorExpressionParser
import az.petek.campaign.domain.FlowNames
import az.petek.campaign.domain.FlowStep
import az.petek.campaign.domain.IdSource
import az.petek.campaign.domain.OnFail
import az.petek.campaign.domain.RegistrationQuota
import az.petek.campaign.domain.StepAction
import az.petek.campaign.domain.TargetProfile
import az.petek.campaign.domain.TemplateRenderer
import az.petek.campaign.domain.Tenant
import az.petek.campaign.domain.ValidationIssue
import az.petek.core.error.PetekException
import az.petek.core.ids.IdGenerator
import az.petek.core.model.RegistrationMode
import az.petek.core.time.HarnessClock
import az.petek.explorer.domain.ActionKind
import az.petek.explorer.domain.AskedArea
import az.petek.explorer.domain.CardCoverage
import az.petek.explorer.domain.CardState
import az.petek.explorer.domain.CoveredIdea
import az.petek.explorer.domain.Departments
import az.petek.explorer.domain.ExplorationEvent
import az.petek.explorer.domain.ExplorationObserver
import az.petek.explorer.domain.ExplorationRepository
import az.petek.explorer.domain.GateMaps
import az.petek.explorer.domain.IdeaSelection
import az.petek.explorer.domain.ScenarioDraft
import az.petek.explorer.domain.SiteKinds
import az.petek.explorer.domain.SiteModel
import az.petek.explorer.domain.SiteModelAccumulator
import az.petek.explorer.domain.SkippedIdea
import az.petek.explorer.domain.Slugs
import az.petek.explorer.domain.SmallBugCatalog
import az.petek.explorer.domain.TestIdea
import az.petek.explorer.domain.TestPattern
import az.petek.explorer.domain.TestPatternLibrary
import az.petek.explorer.domain.UrlPatterns
import java.net.URI
import java.security.MessageDigest

/** A generated campaign failed validation: a bug in the generator, never something the owner has to fix. */
class ScenarioGenerationException(
    val issues: List<ValidationIssue>,
) : PetekException("The generated campaign is invalid:\n" + issues.joinToString("\n") { "  - $it" })

/** A draft before it is stored: the validated campaign, its YAML and the explanation. */
data class ComposedScenario(
    val campaign: Campaign,
    val yaml: String,
    val covered: List<CoveredIdea>,
    val skipped: List<SkippedIdea>,
    /** Where the draft stands on the small-bug cards of its site's kind (Faza 19). */
    val cards: List<CardCoverage> = emptyList(),
)

/**
 * Generates a campaign draft from what the explorer learned (docs/PLAN.md Faza 6 "avtomatik ssenari"): the site
 * model's top [az.petek.explorer.domain.TestIdea]s (grounded by the owner's instructions) become steps assembled by
 * code (see [ScenarioComposer]) behind a setup of the deterministic run functions ([ScenarioSettings.setup]). The
 * campaign is validated with [campaignValidator] against [knownRunFunctions] before anything is returned or stored,
 * so every draft is runnable once the owner approves it; a failure is a [ScenarioGenerationException].
 */
class GenerateScenarioUseCase(
    private val campaignValidator: CampaignValidator,
    private val templates: TemplateRenderer,
    private val knownRunFunctions: Set<String>,
    private val repository: ExplorationRepository,
    private val clock: HarnessClock,
    private val ids: IdGenerator,
    private val settings: ScenarioSettings = ScenarioSettings(),
    private val patterns: TestPatternLibrary = TestPatternLibrary(),
    private val actorParser: ActorExpressionParser = DefaultActorExpressionParser(),
) {
    /**
     * Generates, stores and announces ([ExplorationEvent.DraftReady]) a draft from the model of
     * [ScenarioRequest.explorationId]; refused with [IllegalArgumentException] when that exploration saved no model.
     */
    suspend fun execute(
        request: ScenarioRequest,
        observer: ExplorationObserver = ExplorationObserver.NONE,
    ): ScenarioDraft {
        val model =
            requireNotNull(repository.model(request.explorationId)) { "Exploration ${request.explorationId} has no site model" }
        val instructions = request.instructions ?: repository.find(request.explorationId)?.request?.grounding
        val composed = compose(model, request.copy(instructions = instructions))
        val draft =
            ScenarioDraft(
                id = "drf_" + ids.correlationId().value.removePrefix("cor_"),
                explorationId = request.explorationId,
                modelVersion = model.version,
                target = model.target,
                name = composed.campaign.settings.name,
                yaml = composed.yaml,
                covered = composed.covered,
                skipped = composed.skipped,
                createdAt = clock.now().wall,
            )
        repository.saveDraft(draft)
        announce(draft, observer)
        return draft
    }

    /** Composes and validates a draft without storing it (previews, tests). */
    fun compose(
        model: SiteModel,
        request: ScenarioRequest,
    ): ComposedScenario {
        val all = patterns.ideas(model, request.instructions)
        // The site-wide checks are done together by every tester; they never take an action idea's place.
        // Sign-up and sign-in are done by the setup of every draft and their forms are checked by code, so their ideas take
        // no place among the ones written; they go on to the composer.
        val (gates, actionIdeas) = all.filterNot { it.pattern.siteWide }.partition { model.action(it.actionId)?.kind in SET_UP_KINDS }
        val settings = frameFor(model, request)
        val others = gates + all.filter { it.pattern.siteWide }
        // The places are dealt over what the site's pages are about, so one page's many ideas do not take them all. An
        // idea the composer cannot write gives its place to the next one: the draft is composed again without it.
        val unwritable = LinkedHashMap<TestIdea, SkippedIdea>()
        var attempt = compose(model, request, settings, actionIdeas, others)
        // Every round takes at least one idea out for good, so this ends after at most as many rounds as there are ideas.
        while (true) {
            val wasted = attempt.unwritten.filter { it.idea in attempt.chosen }
            if (wasted.isEmpty()) break
            wasted.forEach { unwritable[it.idea] = it }
            attempt = compose(model, request, settings, actionIdeas - unwritable.keys, others)
        }
        val composer = attempt.composer
        val covered = attempt.covered
        val unwritten = (unwritable.values + attempt.unwritten).distinctBy { it.idea }
        // Nothing is left out silently: what the limit cut is named with the draft and in its coverage.
        val cut =
            (actionIdeas - attempt.chosen.toSet() - unwritable.keys)
                .map { SkippedIdea(it, "the draft takes the ${request.maxIdeas} most important ideas") }
        val skipped = unwritten + cut
        val setup = composer.setupSteps()
        // One name per site: each exploration's draft is the next version of the same scenario, so versions compare.
        val name = request.name ?: "explorer-${Slugs.of(model.target.host.orEmpty()).ifEmpty { "site" }}"
        val signUpFunctions = setOf(settings.setup.registerOwner, settings.setup.join)
        val signUps = setup.filter { (it.action as? StepAction.Run)?.function in signUpFunctions }.map { it.id }
        val cards = SmallBugCatalog.coverage(model, SiteKinds.of(model).kind, covered, unwritten, signUps)
        val draft =
            Campaign(
                settings = campaignSettings(model, name, settings.forSteps(composer.shortSteps, composer.longMinutes)),
                target = targetProfile(model, settings, composer.idSources.toMap(), request.profile),
                setup = setup,
                steps = composer.mainSteps,
                sourceHash = "",
                coverage = coverage(model, settings, unwritten, cut, cards, composer.leftOut),
            )
        val written = CampaignYamlWriter.write(draft, header(model, covered, skipped, cards, composer.leftOut))
        val campaign =
            draft.copy(
                setup = draft.setup.map { it.copy(line = written.stepLines[it.id] ?: 0) },
                steps = draft.steps.map { it.copy(line = written.stepLines[it.id] ?: 0) },
                sourceHash = sha256(written.yaml),
            )
        val issues = campaignValidator.validate(campaign, knownRunFunctions)
        if (issues.isNotEmpty()) throw ScenarioGenerationException(issues)
        return ComposedScenario(campaign, written.yaml, covered, skipped, cards)
    }

    /** One composition of a draft: the ideas that got a place, the composer that wrote them and what came of it. */
    private class Attempt(
        val chosen: List<TestIdea>,
        val composer: ScenarioComposer,
        val covered: List<CoveredIdea>,
        val unwritten: List<SkippedIdea>,
    )

    private fun compose(
        model: SiteModel,
        request: ScenarioRequest,
        settings: ScenarioSettings,
        actionIdeas: List<TestIdea>,
        others: List<TestIdea>,
    ): Attempt {
        // The limit bounds the steps an AI does; a form sent wrongly by code costs no AI, so such ideas have places of their own.
        val (byCode, byAi) = actionIdeas.partition { it.byCode(model) }
        val taken =
            (
                IdeaSelection.pick(
                    byAi,
                    model,
                    request.maxIdeas,
                ) + IdeaSelection.pick(byCode, model, request.maxIdeas * CODE_SHARE)
            ).toSet()
        val chosen = actionIdeas.filter { it in taken }
        val area = AskedArea.of(request.instructions, model.target).within(model)
        val composer =
            ScenarioComposer(model, settings, request.testApi, templates, actorParser, request.readOnly, area)
        val (covered, unwritten) = composer.compose(chosen + others)
        return Attempt(chosen, composer, covered, unwritten)
    }

    private fun TestIdea.byCode(model: SiteModel): Boolean =
        pattern == TestPattern.BOUNDARY || (pattern == TestPattern.IDEMPOTENCY && model.action(actionId)?.kind == ActionKind.SUBMIT)

    /**
     * What the draft leaves unchecked, as the run's report will name it (the owner's decision of 2026-09-30): the team's
     * roles the explorer never saw the site as, the ideas it could not write and why (sign-up and sign-in excepted: the
     * setup does them), the ideas the draft's limit cut, and how many small-bug cards of the site's kind code does not check yet.
     */
    private fun coverage(
        model: SiteModel,
        settings: ScenarioSettings,
        skipped: List<SkippedIdea>,
        cut: List<SkippedIdea>,
        cards: List<CardCoverage>,
        leftOut: Map<String, List<String>>,
    ): List<String> {
        val walked = model.pages.flatMapTo(HashSet()) { it.reachableBy } - SiteModelAccumulator.ANONYMOUS
        val team =
            settings.team.roles
                .filter { it != ScenarioSettings.VISITOR }
                .map { it.key }
        val gate = GateMaps.of(model)
        val lines =
            buildList {
                if (walked.isEmpty()) {
                    // A site with a way in, or a team that signs in, had an inside the explorer never saw.
                    if (gate.login != null || gate.register != null || team.isNotEmpty()) {
                        add("The explorer saw the site only as a visitor: what signed-in users see was not explored.")
                    }
                } else {
                    team.filter { it !in walked }.forEach { role ->
                        add("The explorer never saw the site as $role: the pages only $role sees were not explored.")
                    }
                }
                skipped
                    .filterNot { model.action(it.idea.actionId)?.kind in SET_UP_KINDS }
                    .forEach { gap ->
                        val subject = model.action(gap.idea.actionId)?.name?.let { "'$it'" } ?: "the site's pages"
                        add("${gap.idea.pattern} of $subject was not written: ${gap.reason}")
                    }
                if (cut.isNotEmpty()) {
                    val named =
                        cut.take(MAX_CUT_NAMED).joinToString { gap ->
                            "${gap.idea.pattern} of " + (model.action(gap.idea.actionId)?.name?.let { "'$it'" } ?: gap.idea.actionId)
                        }
                    val more = if (cut.size > MAX_CUT_NAMED) " and ${cut.size - MAX_CUT_NAMED} more" else ""
                    add("${cut.size} test idea(s) were not written, ${cut.first().reason}: $named$more.")
                }
                leftOut.forEach { (reason, names) ->
                    val more = if (names.size > MAX_CUT_NAMED) " and ${names.size - MAX_CUT_NAMED} more" else ""
                    add("Left out, $reason: ${names.take(MAX_CUT_NAMED).joinToString()}$more.")
                }
                val notYet = cards.filter { it.state == CardState.NOT_YET }
                if (notYet.isNotEmpty()) {
                    add("${notYet.size} small-bug cards are not checked by code yet: ${notYet.joinToString { it.card.name.lowercase() }}.")
                }
            }.map { plain(it).take(Campaign.MAX_COVERAGE_CHARS) }
        return lines.take(Campaign.MAX_COVERAGE_LINES)
    }

    /**
     * A coverage line as the draft keeps it: one line, and no braces, so no text of the site or a pattern such as
     * `/notes/{id}` could ever be read as a template placeholder (`{id}` is written `:id`).
     */
    private fun plain(line: String): String =
        line
            .replace('\n', ' ')
            .replace(UrlPatterns.ID, ":id")
            .replace('{', '(')
            .replace('}', ')')

    /** The configured frame, or for a site without companies one made of the roles the explorer saw. */
    private fun frameFor(
        model: SiteModel,
        request: ScenarioRequest,
    ): ScenarioSettings =
        if (request.tenant == Tenant.NONE && settings.tenant == Tenant.COMPANY) {
            val gate = GateMaps.of(model)
            settings.forSiteWithoutCompanies(
                model.actions.flatMap { it.allowedRoles },
                signUp = gate.register != null || gate.login == null,
                testers = request.testers,
                accounts = request.accounts,
            )
        } else {
            // A company draft (Faza 25.2): the owner's team and departments, else the roles and departments the explorer saw.
            val seen = model.roles.map { it.name } + model.actions.flatMap { it.allowedRoles + it.trial?.seenLiveBy.orEmpty() }
            val team = settings.withSeenRoles(seen)
            val departments = team.departments.ifEmpty { Departments.seen(model).ifEmpty { listOf(ScenarioSettings.OWN_DEPARTMENT) } }
            val framed = team.copy(departments = departments)
            request.testers?.let(framed::withTesters) ?: framed
        }

    /**
     * The draft's target profile: its id sources, and for a site without companies the gate the explorer learned
     * (Faza 17-18): the sign-up and sign-in pages and their fields mapped onto the profile's keys, so testers pass the
     * gate by code with the default `sign_up` and `login` flows. What the owner wrote about the site ([own]) counts more
     * than what the explorer guessed. Unless the owner or the pages say where the site shows the signed-in user's name,
     * the draft says that nobody knows ([TargetProfile.namesUser]).
     */
    private fun targetProfile(
        model: SiteModel,
        settings: ScenarioSettings,
        idSources: Map<String, IdSource>,
        own: TargetProfile?,
    ): TargetProfile {
        val base = own?.let { boundTo(model, it) } ?: TargetProfile.DEFAULT
        val sources = base.idSources + idSources
        if (settings.tenant != Tenant.NONE) return base.copy(idSources = sources)
        val gate = GateMaps.of(model)
        val flowsOwn = GATE_FLOWS.any { base.flow(it) != TargetProfile.DEFAULT_FLOWS[it] }
        return base.copy(
            paths = gate.profilePaths + base.paths,
            selectors = gate.profileSelectors + base.selectors,
            idSources = sources,
            namesUser = base.namesUser && (flowsOwn || USER_NAME in base.selectors || model.pages.any { NAME_TEST_ID in it.testIds }),
        )
    }

    /**
     * The site the draft runs on. An exploration may start deep in a site (`/shop/boards`) and find its other pages
     * beside that place (`/user/login`); a step's path stays under the target's own, so such a draft runs from the
     * site's first page, where every learned path means what it says.
     */
    private fun draftTarget(model: SiteModel): URI {
        val target = model.target
        val beside = model.pages.any { TargetPaths.bind(target, it.urlPattern) != it.urlPattern }
        return if (beside) target.resolve("/") else target
    }

    /** What the owner wrote in [own] for the model's target, for a draft that runs from the site's first page ([draftTarget]). */
    private fun boundTo(
        model: SiteModel,
        own: TargetProfile,
    ): TargetProfile {
        if (draftTarget(model) == model.target) return own

        fun bound(path: String) = TargetPaths.bind(model.target, path)

        fun bound(step: FlowStep): FlowStep =
            when (step) {
                is FlowStep.Goto -> step.copy(path = bound(step.path))
                is FlowStep.IfVisible -> step.copy(then = step.then.map(::bound))
                is FlowStep.Journey -> step.copy(pages = step.pages.map { page -> page.copy(steps = page.steps.map(::bound)) })
                else -> step
            }
        return own.copy(
            paths = own.paths.mapValues { bound(it.value) },
            flows =
                own.flows.mapValues { (name, flow) ->
                    // The default flows go by the names of the paths, which are bound above.
                    if (flow == TargetProfile.DEFAULT_FLOWS[name]) flow else flow.copy(steps = flow.steps.map(::bound))
                },
        )
    }

    private fun campaignSettings(
        model: SiteModel,
        name: String,
        settings: ScenarioSettings,
    ): CampaignSettings {
        val team = settings.team
        if (settings.tenant == Tenant.NONE) {
            val perGate =
                team.counts.entries
                    .groupBy({ settings.gateOf(it.key) }, { it.value })
                    .mapValues { it.value.sum() }
            return CampaignSettings(
                target = draftTarget(model),
                testers = team.total,
                seed = settings.seed,
                names = emptyList(),
                roles = team,
                departments = emptyList(),
                registration =
                    RegistrationQuota(
                        invite = 0,
                        companyCode = 0,
                        self = perGate[RegistrationMode.SELF] ?: 0,
                        login = perGate[RegistrationMode.LOGIN] ?: 0,
                        guest = perGate[RegistrationMode.GUEST] ?: 0,
                    ),
                budget = settings.budget,
                onFail = OnFail.CONTINUE,
                name = name,
                tenant = Tenant.NONE,
            )
        }
        // Half of those who join by invitation (the odd one too), the other half by the company code; managers always invited.
        val joining = team.manager + team.employee
        val invite = minOf(joining, maxOf(team.manager, (joining + 1) / 2))
        return CampaignSettings(
            target = draftTarget(model),
            testers = team.total,
            seed = settings.seed,
            names = emptyList(),
            roles = team,
            departments = settings.departments,
            registration = RegistrationQuota(invite = invite, companyCode = team.manager + team.employee - invite),
            budget = settings.budget,
            onFail = OnFail.CONTINUE,
            name = name,
        )
    }

    private fun header(
        model: SiteModel,
        covered: List<CoveredIdea>,
        skipped: List<SkippedIdea>,
        cards: List<CardCoverage>,
        leftOut: Map<String, List<String>>,
    ): List<String> =
        buildList {
            add("Draft generated by the Pətək explorer from site model v${model.version} of ${model.target} (${model.explorationId}).")
            add("Review it before running: `do` texts are made from the site's own labels, assertions are checked by code.")
            val kind = SiteKinds.of(model)
            add("site kind: ${kind.kind.name.lowercase()} (${kind.reason})")
            val gate = GateMaps.of(model)
            add(
                "gate: sign-up ${gate.register?.path ?: "none"}, sign-in ${gate.login?.path ?: "none"}, " +
                    "visitors ${if (gate.guest) "see pages" else "see nothing"}, verification ${gate.otp.name.lowercase()}, " +
                    "password reset ${if (gate.forgotPassword) "yes" else "no"}",
            )
            gate.blockers.forEach { add("gate blocker: ${it.name.lowercase()}") }
            gate.register
                ?.unmapped
                ?.takeIf { it.isNotEmpty() }
                ?.let { add("sign-up fields Pətək cannot fill yet: ${it.joinToString()}") }
            covered.forEach { add("covers ${it.idea.pattern} of ${it.idea.actionId}: steps ${it.stepIds.joinToString()}") }
            skipped.forEach { add("skipped ${it.idea.pattern} of ${it.idea.actionId}: ${it.reason}") }
            leftOut.forEach { (reason, names) -> add("left out, $reason: ${names.joinToString()}") }
            val count = cards.groupingBy { it.state }.eachCount()
            add(
                "small-bug cards (docs/LINK_ONLY_SWARM.md section 6): ${count[CardState.CHECKED] ?: 0} of ${cards.size} checked here, " +
                    "${count[CardState.NOT_CALLED_FOR] ?: 0} not called for by this site, ${count[CardState.NOT_YET] ?: 0} not checked by code yet",
            )
            cards.forEach { coverage ->
                val tier =
                    coverage.card.evidence
                        ?.let { " (${it.name.lowercase()})" }
                        .orEmpty()
                val state =
                    coverage.state.name
                        .lowercase()
                        .replace('_', ' ')
                add("card ${coverage.card.name.lowercase()}$tier, ${coverage.card.title}: $state, ${coverage.detail}")
            }
        }.map { it.replace('\n', ' ') }

    private suspend fun announce(
        draft: ScenarioDraft,
        observer: ExplorationObserver,
    ) {
        var attempt = 0
        while (true) {
            val emitter = ExplorationEmitter(draft.explorationId, repository, observer, clock, repository.lastSeq(draft.explorationId))
            try {
                emitter.emit { ExplorationEvent.DraftReady(it, draft.id, draft.name, draft.covered.size, draft.skipped.size) }
                return
            } catch (e: IllegalArgumentException) {
                // Another event of the same exploration took this sequence number meanwhile; number again.
                if (++attempt >= ANNOUNCE_ATTEMPTS) throw e
            }
        }
    }

    private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).toHexString()

    private companion object {
        const val ANNOUNCE_ATTEMPTS = 3

        /** An idea that code carries out alone takes seconds and no AI, so a draft takes so many times more of them. */
        const val CODE_SHARE = 3

        /** How many of the ideas the limit cut the coverage line names; the rest are counted. */
        const val MAX_CUT_NAMED = 5

        const val USER_NAME = "session.user_name"

        /** The contract's own mark of the signed-in user's name (docs/TARGET_CONTRACT.md). */
        const val NAME_TEST_ID = "current-user-name"
        val GATE_FLOWS = listOf(FlowNames.LOGIN, FlowNames.SIGN_UP, FlowNames.VERIFY_IDENTITY)

        /** Actions the setup does for every tester (sign-up and sign-in): not a gap of the draft. */
        val SET_UP_KINDS = setOf(ActionKind.LOGIN, ActionKind.REGISTER)
    }
}
