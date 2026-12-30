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

import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.Campaign
import az.petek.campaign.domain.DefaultCampaignValidator
import az.petek.campaign.domain.DefaultTemplateRenderer
import az.petek.campaign.domain.Flow
import az.petek.campaign.domain.FlowNames
import az.petek.campaign.domain.FlowStep
import az.petek.campaign.domain.IdSource
import az.petek.campaign.domain.RequestPattern
import az.petek.campaign.domain.ScenarioStep
import az.petek.campaign.domain.StepAction
import az.petek.campaign.domain.TargetProfile
import az.petek.campaign.domain.Tenant
import az.petek.campaign.domain.VisitorRun
import az.petek.campaign.infrastructure.YamlCampaignSource
import az.petek.core.model.Role
import az.petek.core.testing.FakeHarnessClock
import az.petek.core.testing.SequentialIdGenerator
import az.petek.explorer.domain.ActionKind
import az.petek.explorer.domain.CardState
import az.petek.explorer.domain.ExpectedChange
import az.petek.explorer.domain.ExplorationBudget
import az.petek.explorer.domain.ExplorationEvent
import az.petek.explorer.domain.ExplorationId
import az.petek.explorer.domain.ExplorationPhase
import az.petek.explorer.domain.ExplorationRecord
import az.petek.explorer.domain.ExplorationRequest
import az.petek.explorer.domain.ExplorationStatus
import az.petek.explorer.domain.FieldModel
import az.petek.explorer.domain.FormModel
import az.petek.explorer.domain.FormTrial
import az.petek.explorer.domain.FormTrials
import az.petek.explorer.domain.GateMaps
import az.petek.explorer.domain.SiteKind
import az.petek.explorer.domain.SiteModel
import az.petek.explorer.domain.SmallBugCard
import az.petek.explorer.domain.SmallBugCatalog
import az.petek.explorer.domain.TestPattern
import az.petek.explorer.domain.TestPatternLibrary
import az.petek.explorer.domain.TrialExpectation
import az.petek.explorer.support.Models
import az.petek.explorer.testing.InMemoryExplorationRepository
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class GenerateScenarioUseCaseTest {
    @TempDir
    lateinit var dir: Path

    private val runFunctions =
        setOf(
            "login",
            "verify_identity",
            "read_email_code",
            "register_owner",
            "seed_company",
            "register_and_login",
            "logout",
            "site_health",
            "page_checks",
            "direct_url",
            "empty_form",
            "search_form",
            "list_checks",
            "basket_checks",
            "form_parts",
            "control_checks",
            "markup_form",
            "double_click",
            "edit_form",
            "wrong_login",
            "form_trials",
            "record_checks",
        )
    private val validator = DefaultCampaignValidator(DefaultTemplateRenderer())
    private val repository = InMemoryExplorationRepository()
    private val clock = FakeHarnessClock()

    /** Minutes one step of these may take. */
    private val longChecks = mapOf("list_checks" to 5, "record_checks" to 4, "control_checks" to 4)

    private fun useCase(knownRunFunctions: Set<String> = runFunctions) =
        GenerateScenarioUseCase(validator, DefaultTemplateRenderer(), knownRunFunctions, repository, clock, SequentialIdGenerator())

    private fun request(
        maxIdeas: Int = 8,
        testApi: Boolean = false,
        instructions: String? = null,
    ) = ScenarioRequest(ExplorationId("exp_1"), instructions, maxIdeas, testApi)

    private fun Campaign.step(id: String): ScenarioStep = steps.single { it.id == id }

    /** The YAML the owner gets, read back by the real campaign loader. */
    private fun reload(yaml: String): Campaign {
        val file = dir.resolve("draft-${System.nanoTime()}.yaml")
        Files.writeString(file, yaml)
        return YamlCampaignSource().load(file)
    }

    @Test
    fun `a draft for a site without companies signs its testers up, names the roles it saw and seeds nothing`() {
        val composed = useCase().compose(Models.portal(), request().copy(tenant = Tenant.NONE))

        val campaign = composed.campaign
        validator.validate(campaign, runFunctions).shouldBeEmpty()
        campaign.settings.tenant shouldBe Tenant.NONE
        campaign.settings.departments.shouldBeEmpty()
        // People sign in here: every tester looks at and checks the pages a visitor sees before the gates.
        campaign.setup.map { (it.action as StepAction.Run).function } shouldContainExactly
            listOf("site_health", "site_health", "page_checks", "wrong_login", "control_checks", "register_and_login")
        // The owner's accounts are known from the start, so the wrong password is tried before anyone signs in.
        campaign.setup
            .single { it.id == "login-submit-wrong-login" }
            .actors.raw shouldBe "admin[n=1]"
        campaign.allSteps.none { (it.action as? StepAction.Run)?.function in setOf("register_owner", "seed_company") } shouldBe true
        // The portal model shows a sign-in but no sign-up form: its testers take the owner's accounts.
        campaign.settings.registration.login shouldBe campaign.settings.testers
        composed.yaml shouldContain "gate blocker: no_sign_up"
        val reloaded = reload(composed.yaml)
        reloaded.settings.tenant shouldBe Tenant.NONE
        reloaded.settings.roles shouldBe campaign.settings.roles
        validator.validate(reloaded, runFunctions).shouldBeEmpty()
    }

    @Test
    fun `a site without sign-in gets the owner's count of visitors, and every one checks every page`() {
        val site = Models.model(listOf(Models.page("/"), Models.page("/about")), emptyList(), roles = listOf("anonymous"))

        val composed = useCase().compose(site, request().copy(tenant = Tenant.NONE, testers = 30))

        val campaign = composed.campaign
        validator.validate(campaign, runFunctions).shouldBeEmpty()
        campaign.settings.testers shouldBe 30
        campaign.settings.registration.guest shouldBe 30
        campaign.setup.map { it.id } shouldContainExactly listOf("site-look", "gates")
        campaign.steps.map { it.id } shouldContainExactly listOf("anonymous-controls", "site-pages", "site-content")
        campaign.steps.first().action shouldBe StepAction.Run("control_checks", mapOf("pages" to "/,/about"))
        campaign.steps.drop(1).forEach { step ->
            step.actors.raw shouldBe "anonymous[*]"
            val args = (step.action as StepAction.Run).args
            args["pages"] shouldBe "/,/about"
            args["share"] shouldBe "work"
            args["devices"] shouldBe "phone,tablet,desktop"
        }
        // The pages are timed on their first visit, in the setup look step, before the look leaves them cached.
        (campaign.setup.first().action as StepAction.Run).args["checks"] shouldBe "slow,perf,look"
        (campaign.step("site-pages").action as StepAction.Run).args["checks"] shouldBe "console,links,back,mobile"
        (campaign.step("site-content").action as StepAction.Run).args["checks"] shouldBe
            "anchors,images,alt,meta,leaks,totals,formats,access,privacy,plural,repeats,counts,order,objects,next,outbound,mirrors"
        composed.skipped.shouldBeEmpty()
    }

    @Test
    fun `where people sign in the visitor pages are checked before the gates and each role's own pages after the scenario`() {
        val campaign = useCase().compose(Models.portal(), request()).campaign

        campaign.setup.takeWhile { it.id != "gate-controls" }.forEach { step ->
            step.actors.raw shouldBe "admin | manager[*] | employee[*]"
            (step.action as StepAction.Run).args["share"] shouldBe "work"
        }
        val roleChecks = campaign.steps.filter { it.id.endsWith("-pages") || it.id.endsWith("-content") }
        roleChecks.map { it.id }.first() shouldBe "admin-pages"
        (roleChecks.first().action as StepAction.Run).args["checks"] shouldContain "session"
        // Last of all comes the wrong password, which signs its tester out on the way.
        campaign.steps.takeLast(roleChecks.size + 1) shouldBe roleChecks + campaign.step("login-submit-wrong-login")
    }

    @Test
    fun `public pages get a look step first in setup before anyone signs in`() {
        val composed = useCase().compose(Models.portal(), request())

        val look = composed.campaign.setup.first()
        look.id shouldBe "public-look"
        look.actors.raw shouldBe "admin | manager[*] | employee[*]"
        look.action shouldBe
            StepAction.Run(
                "site_health",
                mapOf(
                    "checks" to "slow,perf,look",
                    "pages" to "/login",
                    "share" to "work",
                    "devices" to "phone,tablet,desktop",
                ),
            )
        // A draft names no masks and no look arguments: those are the owner's to add.
        composed.campaign.target.visual.mask
            .shouldBeEmpty()
        composed.yaml shouldNotContain "look_"
        // The other checks stay as they were: a look is asked for by name only.
        (
            composed.campaign.setup
                .single { it.id == "public-pages" }
                .action as StepAction.Run
        ).args["checks"]!! shouldNotContain "look"
        reload(composed.yaml).setup.first() shouldBe look
    }

    @Test
    fun `a site without sign-in gets its looks in a setup step of their own`() {
        val site = Models.model(listOf(Models.page("/"), Models.page("/about")), emptyList(), roles = listOf("anonymous"))

        val campaign = useCase().compose(site, request().copy(tenant = Tenant.NONE, testers = 4)).campaign

        // The site's own checks run after the scenario's writes; its looks come before anything was written.
        val look = campaign.setup.first()
        look.id shouldBe "site-look"
        look.actors.raw shouldBe "anonymous[*]"
        (look.action as StepAction.Run).args shouldBe
            mapOf("checks" to "slow,perf,look", "pages" to "/,/about", "share" to "work", "devices" to "phone,tablet,desktop")
        campaign.steps.none { (it.action as StepAction.Run).args["checks"].orEmpty().contains("look") } shouldBe true
        validator.validate(campaign, runFunctions).shouldBeEmpty()
    }

    @Test
    fun `the visitor's pages are timed on their first visit, in the look step, since a look leaves them cached`() {
        fun checks(step: ScenarioStep) = (step.action as StepAction.Run).args["checks"].orEmpty().split(',')

        val composed = useCase().compose(Models.portal(), request(maxIdeas = 50))

        // A look loads each page twice and scrolls through it: timed afterwards, the pages would load from the cache.
        val setup = composed.campaign.setup
        setup.first().id shouldBe "public-look"
        checks(setup.first()) shouldContainExactly listOf("slow", "perf", "look")
        setup.drop(1).forEach { step ->
            checks(step) shouldNotContain "perf"
            checks(step) shouldNotContain "slow"
        }
        checks(setup.single { it.id == "public-pages" }) shouldContain "console"
        composed.covered
            .single { it.idea.pattern == TestPattern.SLOW_ENDPOINTS }
            .stepIds
            .first() shouldBe "public-look"
        // Pages only a role sees get no look, so they are still timed with the role's other checks.
        checks(composed.campaign.step("admin-pages")) shouldContain "perf"
    }

    @Test
    fun `pages only a role sees get no look`() {
        val campaign = useCase().compose(Models.portal(), request(maxIdeas = 50)).campaign

        val looks = campaign.allSteps.filter { ((it.action as? StepAction.Run)?.args?.get("checks") ?: "").split(',').contains("look") }
        looks.map { it.id } shouldContainExactly listOf("public-look")
        (looks.single().action as StepAction.Run).args["pages"] shouldBe "/login"
        campaign.steps.filter { it.id.endsWith("-pages") }.forEach { step ->
            (step.action as StepAction.Run).args["checks"]!! shouldNotContain "look"
        }
    }

    @Test
    fun `a draft from the portal model validates and covers the top ideas with code-checkable steps`() {
        val composed = useCase().compose(Models.portal(), request())

        val campaign = composed.campaign
        validator.validate(campaign, runFunctions).shouldBeEmpty()
        campaign.setup.map { it.id } shouldContainExactly
            listOf("public-look", "public-pages", "public-content", "gate-controls", "owner_signup", "seed", "join")
        campaign.setup.map { (it.action as StepAction.Run).function } shouldContainExactly
            listOf("site_health", "site_health", "page_checks", "control_checks", "register_owner", "seed_company", "register_and_login")
        campaign.steps.map { it.id }.filterNot { it.endsWith("-pages") || it.endsWith("-content") } shouldContainExactly
            listOf(
                "announcement-submit-watch",
                "announcement-submit-happy",
                "announcement-submit-realtime",
                "announcement-submit-permission",
                "ticket-submit-watch",
                "ticket-submit-happy",
                "ticket-submit-realtime",
                "ticket-approve-permission",
                // The places are dealt over the subjects and their patterns: the ticket's race comes before a second
                // permission check of the same page.
                "ticket-approve-race",
                // An idea that could not be written gave its place to the next one.
                "announcement-submit-idempotency",
                // Forms sent wrongly by code cost no AI and take none of the eight places.
                "announcement-submit-empty-form",
                "ticket-submit-empty-form",
                // One for each kind of record a tester may make, whatever the ideas.
                "ticket-submit-record",
                "announcement-submit-record",
                // The lists are worked once the record steps have put something into them.
                "tickets-list",
                "announcements-list",
                "ticket-submit-markup",
                "announcement-submit-markup",
                "employee-controls",
                "login-submit-wrong-login",
            )
        composed.covered.filterNot { it.idea.pattern.siteWide || it.idea.pattern == TestPattern.BOUNDARY } shouldHaveSize 8
        // What the limit of 8 cut is named too, apart from what could not be written.
        val (cut, skipped) = composed.skipped.filterNot { it.idea.pattern.siteWide }.partition { "most important ideas" in it.reason }
        val (gate, unwritable) = skipped.partition { it.idea.actionId == "login-submit" }
        gate.first().reason shouldContain "setup run functions"
        // The idea that could not be written is named with its reason, and is none of the eight.
        unwritable.shouldNotBeEmpty()
        unwritable.forEach { gap -> composed.covered.none { it.idea == gap.idea } shouldBe true }
        cut.shouldNotBeEmpty()
        cut.none { it.idea.actionId == "login-submit" } shouldBe true
        campaign.settings.roles.total shouldBe campaign.settings.testers
        // One name per site, so every exploration's draft becomes the next version of the same scenario.
        campaign.settings.name shouldBe "explorer-portal-test"
    }

    @Test
    fun `happy path of a create types a marker, checks it on screen and emits the created object with its id source`() {
        val campaign = useCase().compose(Models.portal(), request()).campaign

        val announce = campaign.step("announcement-submit-happy")
        announce.actors.raw shouldBe "admin"
        (announce.action as StepAction.Do).instruction shouldContain "/announcements"
        (announce.action as StepAction.Do).instruction shouldContain "'Dərc et'"
        announce.emits!!.event shouldBe "announcements_created"
        // The form's request is the write its readers' delivery is measured from (Faza 24.10).
        announce.emits!!.request shouldBe RequestPattern("POST", "/announcements")
        announce.assertions shouldContainExactly
            listOf(
                AssertionSpec.VisibleText("Pətək yoxlaması announcement-submit {pass}", 10.seconds),
                AssertionSpec.SavedOnce("Pətək yoxlaması announcement-submit {pass}", 10.seconds),
            )
        val ticket = campaign.step("ticket-submit-happy")
        ticket.actors.raw shouldBe "employee[n=1]"
        ticket.emits!!.idSource shouldBe IdSource.UrlRegex("/tickets/([^/?#]+)")
        ticket.emits!!.request shouldBe RequestPattern("POST", "/tickets")
    }

    @Test
    fun `realtime ideas wait for the creation and measure delivery to the roles that saw it live`() {
        val campaign = useCase().compose(Models.portal(), request()).campaign

        val realtime = campaign.step("announcement-submit-realtime")
        realtime.actors.raw shouldBe "employee[*] | manager[*]"
        realtime.action shouldBe StepAction.None
        realtime.waitFor!!.event shouldBe "announcements_created"
        realtime.assertions shouldContainExactly
            listOf(
                AssertionSpec.VisibleText("Pətək yoxlaması announcement-submit {pass}", 10.seconds),
                AssertionSpec.LatencyMax(5000.milliseconds),
            )
        campaign.step("ticket-submit-realtime").actors.raw shouldBe "manager[*]"
    }

    @Test
    fun `receivers open the page before the creation and are checked right after it, inside the visible_text window`() {
        // The runner runs steps in order and checks visible_text of a wait_for step against t0 + within: a check that
        // came after other steps would find its window over, and a receiver on another page could never see the item.
        val composed = useCase().compose(Models.portal(), request(maxIdeas = 50))
        val ids = composed.campaign.steps.map { it.id }

        listOf("announcement-submit", "ticket-submit").forEach { action ->
            val creator = ids.indexOf("$action-happy")
            ids[creator - 1] shouldBe "$action-watch"
            ids[creator + 1] shouldBe "$action-realtime"
            val watch = composed.campaign.step("$action-watch")
            watch.actors.raw shouldBe
                composed.campaign
                    .step("$action-realtime")
                    .actors.raw
            watch.waitFor shouldBe null
            watch.emits shouldBe null
        }
        (composed.campaign.step("announcement-submit-watch").action as StepAction.Do).instruction shouldContain "/announcements"
        composed.covered
            .single { it.idea.pattern == TestPattern.REALTIME && it.idea.actionId == "ticket-submit" }
            .stepIds shouldContainExactly listOf("ticket-submit-watch", "ticket-submit-happy", "ticket-submit-realtime")
        validator.validate(composed.campaign, runFunctions).shouldBeEmpty()
        reload(composed.yaml).steps shouldBe composed.campaign.steps
    }

    @Test
    fun `permission ideas check the element is hidden and the server refuses, on the created object when needed`() {
        val campaign = useCase().compose(Models.portal(), request(maxIdeas = 50)).campaign

        val announce = campaign.step("announcement-submit-permission")
        announce.actors.raw shouldBe "employee[n=1]"
        announce.assertions shouldContainExactly
            listOf(
                AssertionSpec.NotVisible(null, "[data-testid=\"announcement-submit\"]"),
                AssertionSpec.HttpStatus("/announcements", "POST", 403),
            )
        val approve = campaign.step("ticket-approve-permission")
        (approve.action as StepAction.Do).instruction shouldContain "/tickets/{event.tickets_created.id}"
        approve.assertions.last() shouldBe AssertionSpec.HttpStatus("/tickets/{event.tickets_created.id}/approve", "POST", 403)
        campaign.step("ticket-reject-permission").assertions shouldHaveSize 1
    }

    @Test
    fun `a form behind a button is sent empty through its button`() {
        val portal = Models.portal()
        val form = Models.form(ActionKind.SUBMIT, "confirm", null, Models.field("amount", "number")).copy(opener = "[data-testid=\"pay\"]")
        val pages = portal.pages.map { if (it.urlPattern == "/tickets") it.copy(forms = it.forms + form) else it }

        val steps = useCase().compose(portal.copy(pages = pages), request(maxIdeas = 50)).campaign.steps

        steps.mapNotNull { it.action as? StepAction.Run }.single { "press" in it.args["page"].orEmpty() }.let {
            it.function shouldBe "empty_form"
            it.args shouldBe mapOf("page" to "/tickets press [data-testid=\"pay\"]", "submit" to "[data-testid=\"confirm\"]")
        }
    }

    @Test
    fun `a form that would write over somebody's text is sent by no step, and the draft says why`() {
        val field = Models.field("name").copy(prefilled = true)
        val action = Models.action("save", ActionKind.UPDATE, "/docs/edit", allowed = setOf("manager"), httpPath = "/docs")
        val page = Models.page("/docs/edit", Models.form(ActionKind.UPDATE, "save", "/docs", field), reachableBy = setOf("manager"))

        val draft =
            useCase().compose(
                Models.model(pages = listOf(Models.page("/"), page), actions = listOf(action)),
                request(maxIdeas = 50),
            )

        draft.yaml shouldNotContain "data-testid=\"save"
        draft.skipped.any { "before the run" in it.reason } shouldBe true
    }

    @Test
    fun `a text field that looked empty while exploring is not typed into either, only what the run wrote is changed`() {
        val trials = FormTrials(emptyMap(), listOf(FormTrial(TrialExpectation.TYPED, mapOf("#name" to "Other"))))
        val form = Models.form(ActionKind.UPDATE, "save", "/brands", Models.field("name")).copy(trials = trials)
        val action = Models.action("save", ActionKind.UPDATE, "/brands/wood", allowed = setOf("manager"), httpPath = "/brands")
        val page = Models.page("/brands/wood", form, reachableBy = setOf("manager"))

        val steps =
            useCase()
                .compose(Models.model(pages = listOf(Models.page("/"), page), actions = listOf(action)), request(maxIdeas = 50))
                .campaign.steps

        steps.map { it.action }.filter { "save" in "$it" } shouldContainExactly
            listOf(
                StepAction.Run(
                    "edit_form",
                    mapOf("page" to "/brands/wood", "submit" to "[data-testid=\"save\"]", "fields" to "own"),
                ),
            )
    }

    @Test
    fun `whether a role may delete something that was there before the run is only looked at`() {
        val allowed = setOf("manager")
        val refused = setOf("employee")
        val actions =
            listOf(
                Models.action(
                    "drop",
                    ActionKind.DELETE,
                    "/kinds/default",
                    allowed = allowed,
                    forbidden = refused,
                    httpPath = "/kinds/default",
                ),
                Models.action(
                    "approve",
                    ActionKind.APPROVE,
                    "/kinds/default",
                    allowed = allowed,
                    forbidden = refused,
                    httpPath = "/kinds/ok",
                ),
            )
        val model =
            Models.model(
                pages = listOf(Models.page("/"), Models.page("/kinds/default", reachableBy = allowed + refused)),
                actions = actions,
            )

        val steps =
            useCase()
                .compose(model, request(maxIdeas = 50))
                .campaign.steps
                .filter { "/kinds" in "${it.action}" }

        listOf("drop-permission", "approve-permission").forEach { id ->
            val step = steps.single { it.id == id }
            (step.action as StepAction.Do).instruction shouldBe "/kinds/default səhifəsini aç"
            step.assertions.map { it::class } shouldBe listOf(AssertionSpec.NotVisible::class)
        }
        steps.map { it.id }.filter { it.startsWith("drop") || it.startsWith("approve") } shouldContainExactlyInAnyOrder
            listOf("drop-permission", "approve-permission")
    }

    @Test
    fun `a form with trials gets its step however many forms without any come before it`() {
        val portal = Models.portal()
        val plain = (1..12).map { Models.form(ActionKind.SUBMIT, "plain-$it", null, Models.field("note")) }
        val trials = FormTrials(emptyMap(), listOf(FormTrial(TrialExpectation.REFUSED, mapOf("#amount" to "0"))))
        val tried = Models.form(ActionKind.SUBMIT, "last", null, Models.field("amount", "number")).copy(trials = trials)
        val pages = portal.pages.map { if (it.urlPattern == "/tickets") it.copy(forms = it.forms + plain + tried) else it }

        val steps = useCase().compose(portal.copy(pages = pages), request(maxIdeas = 50)).campaign.steps

        steps.mapNotNull { it.action as? StepAction.Run }.single { it.function == "form_trials" }.args["submit"] shouldBe
            "[data-testid=\"last\"]"
    }

    @Test
    fun `the blanks of a trial's values stay in the draft and in the file the owner gets`() {
        val portal = Models.portal()
        val values = mapOf("#name" to "   ", "#age" to " 7")
        val trials =
            FormTrials(mapOf("#name" to "Bakı"), listOf(values, mapOf("#name" to "")).map { FormTrial(TrialExpectation.REFUSED, it) })
        val form = Models.form(ActionKind.SUBMIT, "last", null, Models.field("name")).copy(trials = trials)
        val pages = portal.pages.map { if (it.urlPattern == "/tickets") it.copy(forms = it.forms + form) else it }

        val composed = useCase().compose(portal.copy(pages = pages), request(maxIdeas = 50))

        // FormTrialsTraceTest reads the same words back.
        for (campaign in listOf(composed.campaign, reload(composed.yaml))) {
            val args =
                campaign.steps
                    .mapNotNull { it.action as? StepAction.Run }
                    .single { it.function == "form_trials" }
                    .args
            args["valid"] shouldBe "#name = Bakı"
            args["trial_1"] shouldBe "refused | #name = \"   \" | #age = \" 7\""
            args["trial_2"] shouldBe "refused | #name = "
        }
    }

    @Test
    fun `a button that only changes what the page shows is pressed by a tester, not taken for an edit of somebody's text`() {
        val portal = Models.portal()
        val note = Models.form(ActionKind.CREATE, "save-note", null, Models.field("note"))
        val refresh = Models.action("refresh-rates", ActionKind.UPDATE, "/rates")

        fun steps(onlyShows: Boolean) =
            useCase()
                .compose(
                    portal.copy(
                        pages = portal.pages + Models.page("/rates", note),
                        actions = portal.actions + refresh.copy(onlyShows = onlyShows),
                    ),
                    request(maxIdeas = 50),
                ).campaign.steps
                .map { it.id }
                .filter { "refresh-rates" in it }

        steps(onlyShows = true) shouldBe listOf("refresh-rates-happy")
        steps(onlyShows = false) shouldBe listOf("refresh-rates-edit")
    }

    @Test
    fun `the order comes before the repeated buttons beside every dish, and a step says which of them it means`() {
        val order = Models.form(ActionKind.SUBMIT, "place-order", null, Models.field("tip"))
        val adds = listOf("add-burger", "add-fries", "add-salad", "add-wings").map { Models.action(it, ActionKind.CREATE, "/menu", "Add") }
        val site =
            Models.model(
                listOf(Models.page("/menu", order, reachableBy = setOf("manager"))),
                adds + Models.action("place-order", ActionKind.SUBMIT, "/menu", "Place Order"),
            )

        TestPatternLibrary().ideas(site).filter { it.pattern == TestPattern.HAPPY_PATH }.map { it.actionId } shouldBe
            listOf("add-burger", "place-order", "add-fries", "add-salad", "add-wings")

        val said =
            useCase()
                .compose(site, request(maxIdeas = 50))
                .campaign.steps
                .mapNotNull { (it.action as? StepAction.Do)?.instruction }
        said.single { "add-fries" in it } shouldContain "'Add' əməliyyatını icra et (düymə: [data-testid=\"add-fries\"])"
        said.single { "Place Order" in it } shouldNotContain "düymə"
    }

    @Test
    fun `the time of a run grows with its steps, up to an hour, and a small draft keeps the usual time`() {
        val settings = ScenarioSettings()

        listOf(3, 15, 35).map { settings.forSteps(it).budget.maxMinutes } shouldBe listOf(20, 30, 60)
        val campaign = useCase().compose(Models.portal(), request(maxIdeas = 50)).campaign
        val long = campaign.steps.mapNotNull { (it.action as? StepAction.Run)?.function }.sumOf { longChecks[it] ?: 0 }
        val others = campaign.setup.size + campaign.steps.count { (it.action as? StepAction.Run)?.function !in longChecks }
        campaign.settings.budget.maxMinutes shouldBe minOf(others * 2, 60) + long
    }

    @Test
    fun `a search form is searched, not sent empty`() {
        val search = Models.form(ActionKind.SUBMIT, "ticket-find", "/tickets", Models.field("q"), method = "GET")
        val portal = Models.portal()
        val pages =
            portal.pages.map {
                if (it.urlPattern ==
                    "/tickets"
                ) {
                    it.copy(forms = it.forms + search.copy(purpose = "search form 'Tap'"))
                } else {
                    it
                }
            }
        val find = Models.action("ticket-find", ActionKind.SUBMIT, "/tickets", name = "Tap")

        val composed = useCase().compose(portal.copy(pages = pages, actions = portal.actions + find), request(maxIdeas = 50))

        composed.campaign.step("ticket-find-search").action shouldBe
            StepAction.Run("search_form", mapOf("page" to "/tickets", "submit" to "[data-testid=\"ticket-find\"]"))
        composed.campaign.steps.map { it.id } shouldNotContain "ticket-find-empty-form"
        validator.validate(composed.campaign, runFunctions).shouldBeEmpty()
    }

    @Test
    fun `with every idea the draft also has a race, idempotency counting and reasons for what it skipped`() {
        val composed = useCase().compose(Models.portal(), request(maxIdeas = 50))

        val race = composed.campaign.step("ticket-approve-race")
        race.parallel shouldBe true
        race.actors.raw shouldBe "manager[n=1] | manager[n=2]"
        race.actors.selectors.map { it.role } shouldContainExactly listOf(Role.MANAGER, Role.MANAGER)
        race.assertions shouldContainExactly listOf(AssertionSpec.OnlyOneSucceeds(RequestPattern("POST", "/tickets/[^/]+/approve")))
        composed.campaign
            .step("ticket-submit-idempotency")
            .assertions
            .single() shouldBe
            AssertionSpec.Count("[data-testid=\"ticket-item\"]:has-text(\"Pətək təkrar ticket-submit {pass}\")", 1)
        val skipped = composed.skipped.associate { (it.idea.actionId to it.idea.pattern) to it.reason }
        skipped.keys shouldNotContain ("ticket-submit" to TestPattern.BOUNDARY)
        composed.campaign.step("ticket-submit-empty-form").action shouldBe
            StepAction.Run("empty_form", mapOf("page" to "/tickets", "submit" to "[data-testid=\"ticket-submit\"]"))
        skipped.getValue("login-submit" to TestPattern.HAPPY_PATH) shouldContain "setup run functions"
        composed.campaign.step("login-submit-wrong-login").action shouldBe
            StepAction.Run("wrong_login", mapOf("page" to "/login", "submit" to "[data-testid=\"login-submit\"]"))
        // The list and record steps come from the page, not from an idea.
        (
            composed.covered.flatMap { it.stepIds } +
                listOf("tickets-list", "announcements-list", "ticket-submit-record", "announcement-submit-record") +
                listOf("ticket-submit-markup", "announcement-submit-markup", "employee-controls", "gate-controls")
        ).toSet() shouldBe
            (composed.campaign.steps.map { it.id } + listOf("public-look", "public-pages", "public-content", "gate-controls")).toSet()
        validator.validate(composed.campaign, runFunctions).shouldBeEmpty()
    }

    @Test
    fun `a race whose request the explorer never saw is not written, since code could not decide the winner`() {
        val portal = Models.portal()
        val unseen =
            portal.copy(actions = portal.actions.map { if (it.id == "ticket-approve") it.copy(httpMethod = null, httpPath = null) else it })

        val composed = useCase().compose(unseen, request(maxIdeas = 50))

        composed.campaign.steps.map { it.id } shouldNotContain "ticket-approve-race"
        composed.skipped.single { it.idea.actionId == "ticket-approve" && it.idea.pattern == TestPattern.RACE }.reason shouldContain
            "was not seen, so code could not decide who won a race"
        validator.validate(composed.campaign, runFunctions).shouldBeEmpty()
    }

    @Test
    fun `with a test API created ids come from the oracle and the backend is checked too`() {
        val campaign = useCase().compose(Models.portal(), request(testApi = true)).campaign

        campaign.target.idSources["announcements_created"] shouldBe IdSource.OracleField("/test/announcements/latest?by={self.email}", "id")
        campaign.step("announcement-submit-happy").assertions[1] shouldBe
            AssertionSpec.Oracle("/test/announcements/{last_id}", null, null, "Pətək yoxlaması announcement-submit {pass}")
        campaign.step("ticket-submit-happy").emits!!.idSource shouldBe null
        validator.validate(campaign, runFunctions).shouldBeEmpty()
    }

    @Test
    fun `a company draft takes the departments and roles the explorer saw, not the contract's`() {
        val portal = Models.portal()
        // The site's own departments, in its ticket form; no manager was ever seen signed in.
        val sales =
            portal.copy(
                pages =
                    portal.pages.map { page ->
                        page.copy(
                            forms =
                                page.forms.map { form ->
                                    form.copy(
                                        fields =
                                            form.fields.map { field ->
                                                if (field.name ==
                                                    "department"
                                                ) {
                                                    field.copy(options = listOf("Seçin", "Satış", "Anbar"))
                                                } else {
                                                    field
                                                }
                                            },
                                    )
                                },
                        )
                    },
                roles = portal.roles.filter { it.name != "manager" },
                actions =
                    portal.actions.map { action ->
                        action.copy(
                            allowedRoles = action.allowedRoles - "manager",
                            forbiddenRoles = action.forbiddenRoles - "manager",
                            trial = action.trial?.let { it.copy(seenLiveBy = it.seenLiveBy - "manager") },
                        )
                    },
            )

        val campaign = useCase().compose(sales, request(testApi = true)).campaign

        campaign.settings.departments shouldBe listOf("Satış", "Anbar")
        campaign.settings.roles.manager shouldBe 0
        campaign.settings.roles.employee shouldBe ScenarioSettings.FAN_OUT
        validator.validate(campaign, runFunctions).shouldBeEmpty()
    }

    @Test
    fun `a company draft whose explorer saw no department gets one of its own, and the owner's win`() {
        val portal = Models.portal()
        val noDepartments =
            portal.copy(
                pages =
                    portal.pages.map { page ->
                        page.copy(
                            forms =
                                page.forms.map { form ->
                                    form.copy(
                                        fields =
                                            form.fields.filter {
                                                it.name !=
                                                    "department"
                                            },
                                    )
                                },
                        )
                    },
            )

        useCase()
            .compose(noDepartments, request(testApi = true))
            .campaign.settings.departments shouldBe
            listOf(ScenarioSettings.OWN_DEPARTMENT)
        GenerateScenarioUseCase(
            validator,
            DefaultTemplateRenderer(),
            runFunctions,
            repository,
            clock,
            SequentialIdGenerator(),
            ScenarioSettings(departments = listOf("Maliyyə")),
        ).compose(noDepartments, request(testApi = true)).campaign.settings.departments shouldBe listOf("Maliyyə")
    }

    @Test
    fun `oracle checks follow what the test API served in the trial, whatever the resource is called`() {
        // A site whose test API serves notes, not the contract's announcements or tickets (Faza 25.2).
        val notes =
            Models.model(
                listOf(
                    Models.page("/login", Models.form(ActionKind.LOGIN, "login-submit", "/login", Models.field("email", "email"))),
                    Models.page("/notes", Models.form(ActionKind.CREATE, "note-submit", "/notes", Models.field("text", required = true))),
                    Models.page(
                        "/drafts",
                        Models.form(ActionKind.CREATE, "draft-submit", "/drafts", Models.field("text", required = true)),
                    ),
                ),
                listOf(
                    Models.action(
                        "note-submit",
                        ActionKind.CREATE,
                        "/notes",
                        httpPath = "/notes",
                        trial = Models.trial(emptySet(), testApi = true),
                    ),
                    Models.action(
                        "draft-submit",
                        ActionKind.CREATE,
                        "/drafts",
                        httpPath = "/drafts",
                        trial = Models.trial(emptySet(), testApi = false),
                    ),
                ),
            )

        val campaign = useCase().compose(notes, request(maxIdeas = 50, testApi = true)).campaign

        campaign.target.idSources shouldBe mapOf("notes_created" to IdSource.OracleField("/test/notes/latest?by={self.email}", "id"))
        campaign
            .step("note-submit-happy")
            .assertions
            .filterIsInstance<AssertionSpec.Oracle>()
            .single()
            .path shouldBe
            "/test/notes/{last_id}"
        // The test API did not answer with the draft the trial made: no oracle check is written for it.
        campaign.step("draft-submit-happy").assertions.none { it is AssertionSpec.Oracle } shouldBe true
    }

    /**
     * The universal success criterion (Faza 25.4): on a site unlike the contract the draft checks only what the explorer
     * saw there. Every main step belongs to an idea of an observed action or to the checks of observed pages, every
     * tester passes a way in the explorer found, and nothing of the contract (companies, invitations, codes, its
     * announcements and tickets) is assumed, not even with a test API there.
     */
    @Test
    fun `on a site unlike the contract every step of the draft traces back to what the explorer saw`() {
        val member = setOf("member")
        val recipes =
            Models.model(
                listOf(
                    Models.page("/"),
                    Models.page(
                        "/register",
                        Models.form(
                            ActionKind.REGISTER,
                            "register-submit",
                            "/register",
                            Models.field("email", "email"),
                            Models.field("password", "password"),
                        ),
                    ),
                    Models.page(
                        "/login",
                        Models.form(
                            ActionKind.LOGIN,
                            "login-submit",
                            "/login",
                            Models.field("email", "email"),
                            Models.field("password", "password"),
                        ),
                    ),
                    Models.page(
                        "/recipes",
                        Models.form(ActionKind.CREATE, "recipe-submit", "/recipes", Models.field("title", required = true)),
                        reachableBy = member,
                    ),
                ),
                listOf(
                    Models.action(
                        "register-submit",
                        ActionKind.REGISTER,
                        "/register",
                        allowed = setOf("anonymous"),
                        httpPath = "/register",
                    ),
                    Models.action("login-submit", ActionKind.LOGIN, "/login", allowed = setOf("anonymous"), httpPath = "/login"),
                    Models.action(
                        "recipe-submit",
                        ActionKind.CREATE,
                        "/recipes",
                        name = "Resept əlavə et",
                        allowed = member,
                        httpPath = "/recipes",
                        trial = Models.trial(emptySet(), role = "member", testApi = true),
                    ),
                ),
                roles = listOf("anonymous", "member"),
            )
        val tenant = GateMaps.tenantFor(recipes, owner = null, testApi = true)

        val composed = useCase().compose(recipes, request(maxIdeas = 50, testApi = true).copy(tenant = tenant, testers = 5))

        val campaign = composed.campaign
        validator.validate(campaign, runFunctions).shouldBeEmpty()
        campaign.settings.tenant shouldBe Tenant.NONE
        // Everyone signs up through the form the explorer found; nobody is invited or given a code.
        campaign.settings.registration.self shouldBe campaign.settings.testers
        campaign.settings.registration.invite shouldBe 0
        campaign.settings.registration.companyCode shouldBe 0
        composed.covered.map { it.idea.actionId } shouldContain "recipe-submit"
        val functions = campaign.allSteps.mapNotNull { (it.action as? StepAction.Run)?.function }
        functions shouldNotContain "register_owner"
        functions shouldNotContain "seed_company"
        // Each main step is an idea's but the ones that follow a new record and work its list, and each idea of an action is one of an action the explorer saw.
        val traced = composed.covered.flatMap { it.stepIds }.toSet()
        campaign.steps.map { it.id }.filterNot { it in traced } shouldContainExactly
            listOf("recipe-submit-record", "recipes-list", "recipe-submit-markup", "member-controls")
        val seen = recipes.actions.map { it.id }.toSet()
        composed.covered.filterNot { it.idea.pattern.siteWide }.forEach { seen shouldContain it.idea.actionId }
        // Setup is the visitor checks and the ways in the explorer found; the checks open only pages it visited.
        campaign.setup.map { (it.action as StepAction.Run).function }.toSet().forEach {
            val own = setOf("site_health", "page_checks", "empty_form", "register_and_login", "login")
            (own + setOf("control_checks", "markup_form")) shouldContain it
        }
        val pages = recipes.pages.map { it.urlPattern }.toSet()
        campaign.allSteps
            .mapNotNull { (it.action as? StepAction.Run)?.args?.get("pages") }
            .flatMap { it.split(',') }
            .forEach { pages shouldContain it }
        // Only what the trial saw the test API serve is checked there.
        campaign.allSteps
            .flatMap { it.assertions }
            .filterIsInstance<AssertionSpec.Oracle>()
            .forEach { it.path shouldStartWith "/test/recipes/" }
        composed.yaml shouldNotContain "announcement"
        composed.yaml shouldNotContain "ticket"

        // The owner's two accounts serve two testers, whatever sign-up the site has; the others are visitors.
        val given =
            useCase()
                .compose(recipes, request(maxIdeas = 50).copy(tenant = tenant, testers = 5, accounts = mapOf("member" to 2, "cook" to 1)))
                .campaign.settings.registration
        given.login shouldBe 2
        given.guest shouldBe 3
        given.self shouldBe 0
    }

    @Test
    fun `a list the visitor saw is checked on its page, with the id written so that no placeholder is read`() {
        val blog =
            Models.model(
                listOf(
                    Models.page("/").copy(lists = mapOf("/posts/{id}" to 12)),
                    Models.page("/about"),
                ),
                emptyList(),
                roles = listOf("anonymous"),
            )
        val tenant = GateMaps.tenantFor(blog, owner = null, testApi = false)

        val composed = useCase().compose(blog, request(maxIdeas = 50).copy(tenant = tenant, testers = 3))

        validator.validate(composed.campaign, runFunctions).shouldBeEmpty()
        val args = (composed.campaign.step("site-content").action as StepAction.Run).args
        args["checks"]!!.split(',') shouldContain "lists"
        args["lists"] shouldBe "/>/posts/*>12"
        composed.covered.single { it.idea.pattern == TestPattern.EMPTY_LISTS }.stepIds shouldBe listOf("site-content")
        reload(composed.yaml).steps.single { it.id == "site-content" }.action shouldBe composed.campaign.step("site-content").action
    }

    @Test
    fun `a showcase draft names every card of its kind, checked with its steps and tier, not called for, or not yet and why`() {
        val blog =
            Models.model(
                listOf(Models.page("/").copy(lists = mapOf("/posts/{id}" to 12)), Models.page("/about")),
                emptyList(),
                roles = listOf("anonymous"),
            )
        val tenant = GateMaps.tenantFor(blog, owner = null, testApi = false)

        val composed = useCase().compose(blog, request(maxIdeas = 50).copy(tenant = tenant, testers = 3))

        val cards = composed.cards.associateBy { it.card }
        cards.keys shouldBe SmallBugCatalog.cardsFor(SiteKind.SHOWCASE).toSet()
        listOf(SmallBugCard.DEAD_LINKS, SmallBugCard.LANGUAGE_MIRRORS, SmallBugCard.EMPTY_LIST).forEach {
            cards.getValue(it).state shouldBe CardState.CHECKED
        }
        cards.getValue(SmallBugCard.EMPTY_LIST).detail shouldBe "steps site-content"
        cards.getValue(SmallBugCard.DEAD_LINKS).detail shouldContain "partly: links are checked"
        cards.getValue(SmallBugCard.DOUBLE_SUBMIT).state shouldBe CardState.NOT_CALLED_FOR
        cards.getValue(SmallBugCard.CONFIRMATION_LINK).state shouldBe CardState.NOT_CALLED_FOR
        cards.getValue(SmallBugCard.AUTOFILL).state shouldBe CardState.NOT_YET
        cards.values.count { it.state == CardState.NOT_YET } shouldBe SmallBugCard.entries.count { it.kinds.isEmpty() && it.notYet != null }
        composed.yaml shouldContain "small-bug cards (docs/LINK_ONLY_SWARM.md section 6): 3 of ${cards.size} checked here"
        composed.yaml shouldContain "# card empty_list (ui_network), a list shows nothing: checked, steps site-content"
        composed.yaml shouldContain "# card autofill, a field the password manager fills does not enable the button: not yet,"
        composed.yaml shouldNotContain "stock_race"
    }

    @Test
    fun `a news draft checks its draft's address and a comment posted twice as the news cards`() {
        val member = setOf("member")
        val trial = Models.trial(emptySet(), urlPatternAfter = "/posts/{id}", role = "member")
        val news =
            Models.model(
                listOf(
                    Models.page("/", title = "Xəbərlər"),
                    Models.page(
                        "/login",
                        Models.form(
                            ActionKind.LOGIN,
                            "login-submit",
                            "/login",
                            Models.field("email", "email"),
                            Models.field("password", "password"),
                        ),
                    ),
                    Models.page(
                        "/admin/posts",
                        Models.form(ActionKind.CREATE, "post-publish", "/admin/posts", Models.field("title", required = true)),
                        reachableBy = member,
                    ),
                    Models.page(
                        "/posts/{id}",
                        Models.form(ActionKind.CREATE, "comment-submit", "/posts/{id}/comments", Models.field("body", required = true)),
                        reachableBy = setOf("anonymous", "member"),
                        title = "Məqalə və şərhlər",
                        testIds = listOf("comment-item"),
                    ),
                ),
                listOf(
                    Models.action("login-submit", ActionKind.LOGIN, "/login", allowed = setOf("anonymous"), httpPath = "/login"),
                    Models.action("post-publish", ActionKind.CREATE, "/admin/posts", name = "Dərc et", allowed = member, trial = trial),
                    Models.action(
                        "post-draft",
                        ActionKind.CREATE,
                        "/admin/posts",
                        name = "Qaralama kimi saxla",
                        allowed = member,
                        trial = trial,
                    ),
                    Models.action(
                        "comment-submit",
                        ActionKind.CREATE,
                        "/posts/{id}",
                        name = "Şərh yaz",
                        allowed = member,
                        httpPath = "/posts/{id}/comments",
                    ),
                ),
                roles = listOf("anonymous", "member"),
            )
        val tenant = GateMaps.tenantFor(news, owner = null, testApi = false)

        val composed = useCase().compose(news, request(maxIdeas = 50).copy(tenant = tenant, testers = 4))

        val cards = composed.cards.associateBy { it.card }
        cards.keys shouldBe SmallBugCatalog.cardsFor(SiteKind.NEWS).toSet()
        cards.getValue(SmallBugCard.DRAFT_LEAK).detail shouldBe "steps post-draft-happy, post-draft-direct-url"
        // The comment form on a post's page makes comments: their list items are counted, not the post's.
        cards.getValue(SmallBugCard.COMMENT_TWICE).state shouldBe CardState.CHECKED
        cards.getValue(SmallBugCard.DOUBLE_SUBMIT).state shouldBe CardState.CHECKED
        composed.campaign.allSteps
            .single { it.id == "comment-submit-idempotency" }
            .assertions
            .single()
            .shouldBeInstanceOf<AssertionSpec.Count>()
            .selector shouldStartWith "[data-testid=\"comment-item\"]"
        // Nothing reached the others live in the trial, and the site sends no confirmation link.
        cards.getValue(SmallBugCard.PUBLISHED_REACHES_ALL).state shouldBe CardState.NOT_CALLED_FOR
        cards.getValue(SmallBugCard.CONFIRMATION_LINK).detail shouldBe "the explorer saw no confirmation link (not_seen)"
    }

    @Test
    fun `ideas the limit cut are named with the draft and in its coverage, never dropped silently`() {
        val all = useCase().compose(Models.portal(), request(maxIdeas = 50))
        val few = useCase().compose(Models.portal(), request(maxIdeas = 2))

        val cut = few.skipped.filter { "most important ideas" in it.reason }
        cut.shouldNotBeEmpty()
        cut.forEach { it.reason shouldBe "the draft takes the 2 most important ideas" }
        few.covered.count { !it.idea.pattern.siteWide } + few.skipped.count { !it.idea.pattern.siteWide } shouldBe
            all.covered.count { !it.idea.pattern.siteWide } + all.skipped.count { !it.idea.pattern.siteWide }
        few.campaign.coverage.single { "were not written" in it } shouldContain "${cut.size} test idea(s) were not written"
        all.skipped.none { "most important ideas" in it.reason } shouldBe true
        all.campaign.coverage.none { "test idea(s) were not written" in it } shouldBe true
    }

    @Test
    fun `a draft writes ten ideas unless asked otherwise, so the ticket's approval race is among them`() {
        val request = ScenarioRequest(ExplorationId("exp_1"))

        request.maxIdeas shouldBe 10
        val steps =
            useCase()
                .compose(Models.portal(), request)
                .campaign.steps
                .map { it.id }
        steps shouldContain "ticket-approve-race"
        steps shouldContain "announcement-submit-realtime"
    }

    @Test
    fun `sign-up and sign-in ideas take no place among the ideas a draft writes`() {
        val few = useCase().compose(Models.portal(), request(maxIdeas = 2))

        few.covered.count { !it.idea.pattern.siteWide && it.idea.pattern != TestPattern.BOUNDARY } shouldBe 2
        few.covered.single { it.idea.actionId == "login-submit" }.stepIds shouldBe listOf("login-submit-wrong-login")
        few.skipped.filter { "most important ideas" in it.reason }.none { it.idea.actionId == "login-submit" } shouldBe true
        few.skipped.first { it.idea.actionId == "login-submit" }.reason shouldContain "setup run functions"
        reload(few.yaml).coverage shouldBe few.campaign.coverage
    }

    @Test
    fun `the draft names what it leaves unchecked, which the run's report shows, sign-up and sign-in aside`() {
        val member = setOf("member")
        val site =
            Models.model(
                listOf(
                    Models.page("/"),
                    Models.page(
                        "/login",
                        Models.form(
                            ActionKind.LOGIN,
                            "login-submit",
                            "/login",
                            Models.field("email", "email"),
                            Models.field("password", "password"),
                        ),
                    ),
                    Models.page(
                        "/notes",
                        Models.form(ActionKind.CREATE, "note-submit", "/notes", Models.field("title", required = true)),
                        reachableBy = member,
                    ),
                ),
                listOf(
                    Models.action("login-submit", ActionKind.LOGIN, "/login", allowed = setOf("anonymous"), httpPath = "/login"),
                    Models.action("note-submit", ActionKind.CREATE, "/notes", name = "Yadda saxla", allowed = member, httpPath = "/notes"),
                ),
                roles = listOf("anonymous", "member"),
            )
        val tenant = GateMaps.tenantFor(site, owner = null, testApi = false)

        val composed = useCase().compose(site, request(maxIdeas = 50).copy(tenant = tenant, testers = 3))

        val coverage = composed.campaign.coverage
        coverage.any { it.startsWith("DIRECT_URL of 'Yadda saxla' was not written: ") } shouldBe true
        // No item has a test id to count by: code double-clicks the button and reads the list.
        composed.campaign.step("note-submit-double-click").action shouldBe
            StepAction.Run("double_click", mapOf("page" to "/notes", "submit" to "[data-testid=\"note-submit\"]"))
        coverage.last() shouldContain "small-bug cards are not checked by code yet"
        coverage.none { "login-submit" in it || "Daxil ol" in it } shouldBe true
        // Written into the draft, read back by the loader as the same lines.
        reload(composed.yaml).coverage shouldBe coverage
    }

    @Test
    fun `a draft whose explorer saw the site only as a visitor says so`() {
        val site =
            Models.model(
                listOf(
                    Models.page("/"),
                    Models.page("/login", Models.form(ActionKind.LOGIN, "login-submit", "/login", Models.field("email", "email"))),
                ),
                listOf(Models.action("login-submit", ActionKind.LOGIN, "/login", allowed = setOf("anonymous"), httpPath = "/login")),
                roles = listOf("anonymous", "member"),
            )
        val tenant = GateMaps.tenantFor(site, owner = null, testApi = false)

        val composed = useCase().compose(site, request(maxIdeas = 50).copy(tenant = tenant, testers = 2))

        composed.campaign.coverage.first() shouldBe
            "The explorer saw the site only as a visitor: what signed-in users see was not explored."
    }

    @Test
    fun `objects visitors see are not checked as leaks, but a draft must not open for anyone else`() {
        val editor = setOf("member")
        val trial = Models.trial(emptySet(), urlPatternAfter = "/posts/{id}", role = "member")
        val news =
            Models.model(
                listOf(
                    Models.page("/"),
                    Models.page(
                        "/login",
                        Models.form(
                            ActionKind.LOGIN,
                            "login-submit",
                            "/login",
                            Models.field("email", "email"),
                            Models.field("password", "password"),
                        ),
                    ),
                    Models.page(
                        "/admin/posts",
                        Models.form(ActionKind.CREATE, "post-publish", "/admin/posts", Models.field("title", required = true)),
                        reachableBy = editor,
                    ),
                    Models.page("/posts/{id}", reachableBy = setOf("anonymous", "member")),
                ),
                listOf(
                    Models.action("login-submit", ActionKind.LOGIN, "/login", allowed = setOf("anonymous"), httpPath = "/login"),
                    Models.action("post-publish", ActionKind.CREATE, "/admin/posts", name = "Dərc et", allowed = editor, trial = trial),
                    Models.action(
                        "post-draft",
                        ActionKind.CREATE,
                        "/admin/posts",
                        name = "Qaralama kimi saxla",
                        allowed = editor,
                        trial = trial,
                    ),
                ),
                roles = listOf("anonymous", "member"),
            )
        val tenant = GateMaps.tenantFor(news, owner = null, testApi = false)

        val composed = useCase().compose(news, request(maxIdeas = 50).copy(tenant = tenant, testers = 4))

        validator.validate(composed.campaign, runFunctions).shouldBeEmpty()
        composed.skipped
            .single { it.idea.pattern == TestPattern.DIRECT_URL && it.idea.actionId == "post-publish" }
            .reason shouldContain "shows them to everyone"
        val draft = composed.covered.single { it.idea.pattern == TestPattern.DIRECT_URL && it.idea.actionId == "post-draft" }
        draft.idea.rationale shouldContain "a draft must not open"
        composed.campaign.allSteps
            .filter { it.id in draft.stepIds }
            .mapNotNull { (it.action as? StepAction.Run)?.function } shouldContain "direct_url"
    }

    @Test
    fun `the written YAML is read back by the campaign loader as the same campaign`() {
        listOf(request(), request(maxIdeas = 50), request(maxIdeas = 50, testApi = true)).forEach { scenario ->
            val composed = useCase().compose(Models.portal(), scenario)

            val reloaded = reload(composed.yaml)

            reloaded.settings shouldBe composed.campaign.settings
            reloaded.setup shouldBe composed.campaign.setup
            reloaded.steps shouldBe composed.campaign.steps
            reloaded.sourceHash shouldBe composed.campaign.sourceHash
            validator.validate(reloaded, runFunctions).shouldBeEmpty()
        }
    }

    @Test
    fun `the yaml explains itself in comments`() {
        val yaml = useCase().compose(Models.portal(), request()).yaml

        yaml shouldContain "# Draft generated by the Pətək explorer from site model v1 of https://portal.test (exp_1)."
        yaml shouldContain "# covers PERMISSION of ticket-approve: steps ticket-submit-happy, ticket-approve-permission"
        yaml shouldContain "# skipped HAPPY_PATH of login-submit:"
    }

    @Test
    fun `a button after which something is gone for good is pressed by no step`() {
        fun ids(
            name: String,
            path: String?,
        ): List<String> {
            val form = Models.form(ActionKind.SUBMIT, "go", path, Models.field("reason"))
            val site =
                Models.model(
                    listOf(Models.page("/settings", form)),
                    listOf(Models.action("go", ActionKind.SUBMIT, "/settings", name = name, allowed = setOf("anonymous"), httpPath = path)),
                )
            return useCase()
                .compose(
                    site,
                    request().copy(tenant = Tenant.NONE),
                ).campaign.steps
                .map { it.id }
                .filter { it.startsWith("go-") }
        }

        ids("Send", "/settings").isEmpty() shouldBe false
        ids("Confirm Deletion", "/settings").shouldBeEmpty()
        ids("Hesabı sil", null).shouldBeEmpty()
        ids("Go on", "/settings/delete").shouldBeEmpty()
        ids("Close my account", "/settings").shouldBeEmpty()
    }

    @Test
    fun `a form that takes no text of the tester's own is used, but nothing is looked for afterwards`() {
        fun happy(vararg fields: FieldModel): ScenarioStep {
            val site =
                Models.model(
                    listOf(Models.page("/pay", Models.form(ActionKind.CREATE, "pay", null, *fields))),
                    listOf(Models.action("pay", ActionKind.CREATE, "/pay", allowed = setOf("anonymous"))),
                )
            return useCase().compose(site, request().copy(tenant = Tenant.NONE)).campaign.step("pay-happy")
        }

        happy(Models.field("title")).assertions.isEmpty() shouldBe false
        happy(Models.field("amount"), Models.field("currency", "select")).let {
            it.assertions.shouldBeEmpty()
            it.emits shouldBe null
        }
    }

    @Test
    fun `a button that creates something without a text field seen is pressed, and no text is looked for`() {
        fun steps(vararg forms: FormModel): List<ScenarioStep> {
            val site =
                Models.model(
                    listOf(Models.page("/shop", *forms, testIds = listOf("cart-item"))),
                    listOf(Models.action("add-to-cart", ActionKind.CREATE, "/shop", name = "Add", allowed = setOf("anonymous"))),
                )
            return useCase()
                .compose(
                    site,
                    request(maxIdeas = 50).copy(tenant = Tenant.NONE),
                ).campaign.steps
                .filter { it.id.startsWith("add-") }
        }
        val behind = Models.form(ActionKind.CREATE, "save", null, Models.field("title")).copy(opener = "[data-testid=\"add-to-cart\"]")

        steps().single().assertions.shouldBeEmpty()
        steps(behind).single { it.id == "add-to-cart-happy" }.assertions.isEmpty() shouldBe false
    }

    @Test
    fun `a page that works only with its query is opened with it`() {
        val form = Models.form(ActionKind.CREATE, "review-submit", null, Models.field("title"))
        val page = Models.page("/prod.html", form).copy(example = "/prod.html?item=1", table = true, lists = mapOf("/posts/{id}" to 3))
        val login = Models.form(ActionKind.LOGIN, "login-submit", null, Models.field("password", "password"))
        val site =
            Models.model(
                listOf(Models.page("/"), page, Models.page("/in", login).copy(example = "/in?shop=2")),
                listOf(
                    Models.action("review-submit", ActionKind.CREATE, "/prod.html", allowed = setOf("anonymous")),
                    Models.action("login-submit", ActionKind.LOGIN, "/in", allowed = setOf("anonymous")),
                ),
            )

        val campaign = useCase().compose(site, request(maxIdeas = 50).copy(tenant = Tenant.NONE)).campaign

        val runs = (campaign.setup + campaign.steps).mapNotNull { it.action as? StepAction.Run }
        val opened = runs.flatMap { it.args["pages"]?.split(',') ?: listOfNotNull(it.args["page"]) }.filter { "prod" in it || "/in" in it }
        opened.toSet() shouldBe setOf("/prod.html?item=1", "/in?shop=2")
        runs.mapNotNull { it.args["lists"] }.first() shouldBe "/prod.html?item=1>/posts/*>3"
        (campaign.step("review-submit-happy").action as StepAction.Do).instruction shouldStartWith "/prod.html?item=1 "
        campaign.target.paths["login"] shouldBe "/in?shop=2"
    }

    @Test
    fun `the owner's own paths still lead where they did when the draft runs from the site's first page`() {
        val login =
            Flow(
                listOf(
                    FlowStep.Goto("/in"),
                    FlowStep.IfVisible("#old", listOf(FlowStep.Goto("/shop/old"))),
                    FlowStep.Goto("login"),
                    FlowStep.SaveSession,
                ),
            )
        val own =
            TargetProfile.DEFAULT.copy(
                paths = mapOf("login" to "/in", "help" to "/shop/help"),
                flows = mapOf(FlowNames.LOGIN to login),
            )
        val asked = request().copy(tenant = Tenant.NONE, profile = own)

        val moved = useCase().compose(Models.portal().copy(target = URI("https://portal.test/shop/boards")), asked).campaign.target

        moved.paths["login"] shouldBe "/shop/in"
        moved.paths["help"] shouldBe "/shop/help"
        moved.flow(FlowNames.LOGIN)!!.steps.take(3) shouldContainExactly
            listOf(
                FlowStep.Goto("/shop/in"),
                FlowStep.IfVisible("#old", listOf(FlowStep.Goto("/shop/old"))),
                FlowStep.Goto("login"),
            )
        useCase()
            .compose(Models.portal(), asked)
            .campaign.target.paths["login"] shouldBe "/in"
    }

    private val refusesZero =
        FormTrials(emptyMap(), listOf(FormTrial(TrialExpectation.REFUSED, mapOf("[data-testid=\"f-amount\"]" to "0"))))

    private fun withForms(vararg forms: FormModel): SiteModel {
        val portal = Models.portal()
        return portal.copy(pages = portal.pages.map { if (it.urlPattern == "/tickets") it.copy(forms = it.forms + forms) else it })
    }

    private fun tried(name: String) =
        Models.form(ActionKind.SUBMIT, name, null, Models.field("amount", "number")).copy(purpose = "form '$name'", trials = refusesZero)

    private fun Campaign.sent(): List<String> =
        steps.mapNotNull { it.action as? StepAction.Run }.filter { it.function in setOf("form_trials", "empty_form") }.mapNotNull {
            it.args["submit"]
        }

    @Test
    fun `a form whose words, button, address or opener close something for good gets no trials, and the draft names it`() {
        val forms =
            listOf(
                tried("one").copy(purpose = "form 'Delete account'"),
                tried("close-period"),
                tried("three").copy(actionPath = "/account/delete"),
                tried("four").copy(opener = "role=button[name=\"Close period\"]"),
            )

        forms.forEach { form ->
            val composed = useCase().compose(withForms(form), request(maxIdeas = 50))

            composed.campaign.sent() shouldNotContain form.submitSelector
            composed.campaign.coverage.single { form.purpose.replace("'", "") in it.replace("'", "") } shouldContain "for good"
        }
    }

    @Test
    fun `forms that are not tried are named with the reason`() {
        val many = (1..9).map { tried("plain-$it") }
        val twice = tried("twice").copy(fields = List(2) { Models.field("amount", "number") })
        val account =
            tried(
                "mail-change",
            ).copy(purpose = "profile form", opener = "[data-testid=\"edit-me\"]", fields = listOf(Models.field("email", "email")))

        val composed = useCase().compose(withForms(*(many + twice + account).toTypedArray()), request(maxIdeas = 50))

        val said = composed.campaign.coverage
        said.single { "plain-9" in it } shouldContain "at most 8"
        said.single { "twice" in it } shouldContain "told apart"
        said.single { "profile form" in it } shouldContain "sign-in data"
        composed.yaml shouldContain "plain-9"
    }

    @Test
    fun `a form one role finds behind a button is tried by that role, by the rules another role's page showed`() {
        val open = tried("limit-save").copy(seenBy = setOf("manager"))
        val behind = open.copy(trials = null, opener = "[data-testid=\"limits\"]", seenBy = setOf("employee"))

        val steps = useCase().compose(withForms(open, behind), request(maxIdeas = 50)).campaign.steps

        steps
            .mapNotNull { step -> (step.action as? StepAction.Run)?.let { Triple(it.function, step.actors.raw, it.args["page"]) } }
            .filter { it.first == "form_trials" } shouldContainExactlyInAnyOrder
            listOf(
                Triple("form_trials", "manager[n=1]", "/tickets"),
                Triple("form_trials", "employee[n=1]", "/tickets press [data-testid=\"limits\"]"),
            )
    }

    @Test
    fun `lists and records get time of their own, and what does not fit is left out by name`() {
        val portal = Models.portal()
        val lists = (1..12).map { Models.page("/list-$it", reachableBy = setOf("manager")).copy(table = true) }
        val makes =
            (1..6).map {
                Models.page(
                    "/make-$it",
                    Models.form(ActionKind.CREATE, "make-$it", "/make-$it", Models.field("title")),
                    reachableBy = setOf("manager"),
                )
            }

        // A list the draft fills itself is more telling than one it only finds.
        val filled =
            listOf(
                Models.page("/things", reachableBy = setOf("manager")).copy(table = true),
                Models.page(
                    "/things/new",
                    Models.form(ActionKind.CREATE, "make-thing", "/things/new", Models.field("title")),
                    reachableBy = setOf("manager"),
                ),
            )

        val composed = useCase().compose(portal.copy(pages = portal.pages + filled + lists + makes), request(maxIdeas = 50))

        val campaign = composed.campaign
        campaign.steps.map { it.id }.filter { "things" in it && "list" in it } shouldBe listOf("things-list")
        val runs = campaign.steps.mapNotNull { (it.action as? StepAction.Run)?.function }
        val listed = runs.count { it == "list_checks" }
        val followed = runs.count { it == "record_checks" }
        val others = campaign.setup.size + campaign.steps.size - listed - followed
        val minutes = campaign.settings.budget.maxMinutes
        (minutes <= 90) shouldBe true
        (minutes >= minOf(others * 2, 60) + listed * 5 + followed * 4) shouldBe true
        (listed > 0 && followed > 0) shouldBe true
        composed.covered.isEmpty() shouldBe false
        campaign.coverage.any { "takes at most 90 minutes" in it } shouldBe (listed + followed < 13)
    }

    @Test
    fun `the draft carries what the owner wrote about the site, and says when nobody knows how it shows the user`() {
        val login =
            Flow(
                listOf(
                    FlowStep.Goto("/in"),
                    FlowStep.Fill("#user", "{self.email}"),
                    FlowStep.Fill("#pass", "{self.password}"),
                    FlowStep.Click("#go: now"),
                    FlowStep.WaitFor(listOf("#menu", ".me"), null, 20.seconds),
                    FlowStep.SaveSession,
                ),
            )
        val own = TargetProfile.DEFAULT.copy(selectors = mapOf("session.user_name" to "#me"), flows = mapOf(FlowNames.LOGIN to login))
        val asked = request().copy(tenant = Tenant.NONE)

        val composed = useCase().compose(Models.portal(), asked.copy(profile = own))
        val reloaded = reload(composed.yaml)

        reloaded.target.flow(FlowNames.LOGIN) shouldBe login
        reloaded.target.resolveSelector("session.user_name") shouldBe "#me"
        reloaded.target.namesUser shouldBe true
        validator.validate(reloaded, runFunctions).shouldBeEmpty()

        reload(useCase().compose(Models.portal(), asked).yaml).target.namesUser shouldBe false
    }

    @Test
    fun `an exploration that began deep in a site drafts from the site's first page when it learned pages beside it`() {
        val deep = Models.portal().copy(target = URI("https://portal.test/shop/boards"))

        useCase()
            .compose(deep, request().copy(tenant = Tenant.NONE))
            .campaign.settings.target shouldBe URI("https://portal.test/")
        val inside = Models.model(listOf(Models.page("/shop/boards")), emptyList(), roles = listOf("anonymous"))
        useCase()
            .compose(inside.copy(target = URI("https://portal.test/shop/boards")), request().copy(tenant = Tenant.NONE))
            .campaign.settings.target shouldBe URI("https://portal.test/shop/boards")
    }

    @Test
    fun `a sign-up form is sent wrongly before anyone signs in, unless the site's owner has not proved it is theirs`() {
        val site =
            Models.model(
                listOf(
                    Models.page(
                        "/register",
                        Models.form(
                            ActionKind.REGISTER,
                            "register-submit",
                            null,
                            Models.field("email", "email"),
                            Models.field("password", "password"),
                        ),
                    ),
                    Models.page("/login", Models.form(ActionKind.LOGIN, "login-submit", null, Models.field("password", "password"))),
                ),
                listOf(
                    Models.action("register-submit", ActionKind.REGISTER, "/register", allowed = setOf("anonymous")),
                    Models.action("login-submit", ActionKind.LOGIN, "/login", allowed = setOf("anonymous")),
                ),
            )
        val asked = request().copy(tenant = Tenant.NONE)

        val visitors = useCase().compose(site, asked).campaign

        visitors.setup.map { it.id } shouldContainExactly
            listOf("site-look", "login-submit-wrong-login", "register-submit-empty-form", "gate-controls", "gates")
        val reads = useCase().compose(site, asked.copy(readOnly = true))
        VisitorRun.problems(reads.campaign).shouldBeEmpty()
        reads.skipped.single { it.idea.actionId == "login-submit" && it.idea.pattern == TestPattern.BOUNDARY }.reason shouldContain
            "has not proved"
    }

    @Test
    fun `a form that sends the user's own text is pressed twice whatever its button says, a search or an amount alone is not`() {
        fun site(form: FormModel) =
            Models.model(
                listOf(Models.page("/bills", form)),
                listOf(Models.action("pay", ActionKind.SUBMIT, "/bills", allowed = setOf("anonymous"))),
            )
        val asked = request().copy(tenant = Tenant.NONE)
        val payment = Models.form(ActionKind.SUBMIT, "pay", null, Models.field("payee"), Models.field("amount", "number"))
        val sent = mapOf("page" to "/bills", "submit" to "[data-testid=\"pay\"]")

        val paid = useCase().compose(site(payment), asked).campaign
        paid.step("pay-double-click").action shouldBe StepAction.Run("double_click", sent)
        paid.step("pay-empty-form").action shouldBe StepAction.Run("empty_form", sent)
        useCase()
            .compose(site(payment.copy(purpose = "search form 'Go'")), asked)
            .campaign.steps
            .map { it.id } shouldNotContain
            "pay-double-click"
        val limit = useCase().compose(site(payment.copy(fields = payment.fields.drop(1))), asked).campaign
        limit.steps.map { it.id } shouldNotContain "pay-double-click"
        limit.step("pay-empty-form").action shouldBe StepAction.Run("empty_form", sent)
        val setting =
            site(payment.copy(fields = payment.fields.drop(1))).let {
                it.copy(
                    actions =
                        it.actions.map { a ->
                            a.copy(kind = ActionKind.UPDATE)
                        },
                )
            }
        useCase()
            .compose(setting, asked)
            .campaign
            .step("pay-empty-form")
            .action shouldBe StepAction.Run("empty_form", sent)
    }

    @Test
    fun `what the page's rules ask of a form is one step of its own, in no run that only reads`() {
        val trials =
            FormTrials(
                mapOf("#amount" to "100"),
                listOf(
                    FormTrial(TrialExpectation.REFUSED, mapOf("#amount" to "9"), rule = "Minimum 10"),
                    FormTrial(
                        TrialExpectation.ACCEPTED,
                        mapOf("#amount" to "20"),
                        shows = listOf("20.40"),
                        changes = listOf(ExpectedChange("Balance", "-20.4")),
                    ),
                ),
            )

        fun site(page: String) =
            Models.model(
                listOf(
                    Models.page(page, Models.form(ActionKind.SUBMIT, "pay", null, Models.field("amount", "number")).copy(trials = trials)),
                ),
                listOf(Models.action("pay", ActionKind.SUBMIT, page, allowed = setOf("anonymous"))),
            )
        val asked = request().copy(tenant = Tenant.NONE)

        useCase()
            .compose(site("/bills"), asked)
            .campaign
            .step("pay-rules")
            .action shouldBe
            StepAction.Run(
                "form_trials",
                mapOf(
                    "page" to "/bills",
                    "submit" to "[data-testid=\"pay\"]",
                    "valid" to "#amount = 100",
                    "trial_1" to "refused | #amount = 9 | rule: Minimum 10",
                    "trial_2" to "accepted | #amount = 20 | shows: 20.40 | changes: Balance by -20.4",
                ),
            )
        useCase()
            .compose(site("/bills"), asked.copy(readOnly = true))
            .campaign.steps
            .map { it.id } shouldNotContain "pay-rules"
        useCase()
            .compose(site("/admin"), asked)
            .campaign.steps
            .map { it.id } shouldNotContain "pay-rules"
    }

    @Test
    fun `instructions choose which ideas make the draft`() {
        val composed = useCase().compose(Models.portal(), request(maxIdeas = 1, instructions = "müraciət göndər"))

        composed.covered
            .filterNot { it.idea.pattern.siteWide || it.idea.pattern == TestPattern.BOUNDARY }
            .single()
            .idea.actionId shouldBe "ticket-submit"
    }

    @Test
    fun `site texts never become template placeholders or break the YAML`() {
        val model = Models.portal()
        val tricky =
            model.copy(
                actions =
                    model.actions.map {
                        if (it.id == "announcement-submit") it.copy(name = "Dərc et {self.email} \"now\" # {last_id}") else it
                    },
            )

        val composed = useCase().compose(tricky, request())

        val instruction = (composed.campaign.step("announcement-submit-happy").action as StepAction.Do).instruction
        instruction shouldNotContain "{self.email}"
        instruction shouldContain "(self.email)"
        reload(composed.yaml).steps shouldBe composed.campaign.steps
    }

    @Test
    fun `ideas without a campaign role or without a creator are skipped with the reason`() {
        val model =
            Models.model(
                listOf(Models.page("/orders/{id}", reachableBy = setOf("buyer")), Models.page("/shop", reachableBy = setOf("buyer"))),
                listOf(
                    Models.action(
                        "order-approve",
                        ActionKind.APPROVE,
                        "/orders/{id}",
                        allowed = setOf("manager"),
                        forbidden = setOf("employee"),
                    ),
                    Models.action("cart-add", ActionKind.CREATE, "/shop", allowed = setOf("buyer")),
                ),
            )

        val composed = useCase().compose(model, request(maxIdeas = 50))

        val reasons = composed.skipped.map { it.reason }
        reasons.any { "no observed action creates such an object" in it } shouldBe true
        reasons.any { "no campaign role (admin, manager, employee) was seen using 'cart-add' (seen: buyer)" in it } shouldBe true
        // Only the blind site-wide checks remain, which need no role difference and no creator.
        composed.campaign.steps
            .map { (it.action as StepAction.Run).function }
            .toSet() shouldBe setOf("site_health", "page_checks")
        validator.validate(composed.campaign, runFunctions).shouldBeEmpty()
    }

    @Test
    fun `actions on nested object pages and selectors with braces are skipped, and the draft still validates`() {
        val portal = Models.portal()
        val braced =
            Models.action(
                "ticket-close",
                ActionKind.UPDATE,
                "/tickets/{id}",
                allowed = setOf("manager"),
                forbidden = setOf("employee"),
            )
        val model =
            portal.copy(
                pages = portal.pages + Models.page("/tickets/{id}/comments/{id}", reachableBy = setOf("manager")),
                actions =
                    portal.actions +
                        Models.action(
                            "comment-approve",
                            ActionKind.APPROVE,
                            "/tickets/{id}/comments/{id}",
                            allowed = setOf("manager"),
                            forbidden = setOf("employee"),
                        ) +
                        braced.copy(selector = "role=button[name=\"{{ close }}\"]"),
            )

        val composed = useCase().compose(model, request(maxIdeas = 50))

        val reasons = composed.skipped.associate { (it.idea.actionId to it.idea.pattern) to it.reason }
        reasons.getValue("comment-approve" to TestPattern.RACE) shouldContain "nested objects"
        reasons.getValue("comment-approve" to TestPattern.PERMISSION) shouldContain "nested objects"
        reasons.getValue("ticket-close" to TestPattern.PERMISSION) shouldContain "braces"
        composed.campaign.steps.none { "comment-approve" in it.id } shouldBe true
        composed.yaml
            .lines()
            .filterNot { it.startsWith("#") }
            .none { "{id}" in it } shouldBe true
        validator.validate(composed.campaign, runFunctions).shouldBeEmpty()
        reload(composed.yaml).steps shouldBe composed.campaign.steps
    }

    @Test
    fun `what a form creates is looked for on the page that lists it when the form's own page was not seen to`() {
        val order = Models.form(ActionKind.CREATE, "order-submit", null, Models.field("name"), method = "")
        val action = Models.action("order-submit", ActionKind.CREATE, "/cart", name = "Sifariş ver", allowed = setOf("employee"))
        val model =
            Models.portal().copy(
                pages = listOf(Models.page("/cart", order), Models.page("/orders")),
                actions = listOf(action),
                realtime = emptyList(),
            )

        val elsewhere = instructionOf(model, "order-submit-happy")
        val listed =
            instructionOf(
                model.copy(pages = listOf(Models.page("/cart", order, testIds = listOf("cart-item", "order-item")))),
                "order-submit-happy",
            )

        elsewhere shouldContain "yaradılan qeydlərin siyahısını aç"
        listed shouldNotContain "siyahısını aç"
    }

    private fun instructionOf(
        model: SiteModel,
        step: String,
    ): String {
        val composed = useCase().compose(model, request(maxIdeas = 50))
        return (composed.campaign.step(step).action as StepAction.Do).instruction
    }

    @Test
    fun `where the form goes back to its list the created object's id comes from its row's link`() {
        val portal = Models.portal()
        val model = portal.copy(actions = portal.actions.map { it.copy(trial = null) })

        val created = useCase().compose(model, request(maxIdeas = 50)).campaign.step("ticket-submit-happy")

        created.emits!!.idSource shouldBe IdSource.RowLink("Pətək yoxlaması ticket-submit {pass}", "/tickets/([^/?#]+)")
    }

    @Test
    fun `a create form on an object page first creates that object and opens its page`() {
        val portal = Models.portal()
        val model =
            portal.copy(
                pages =
                    portal.pages.map {
                        val form = Models.form(ActionKind.CREATE, "comment-add", "/tickets/{id}/comments", Models.field("body", "textarea"))
                        if (it.urlPattern == "/tickets/{id}") it.copy(forms = listOf(form)) else it
                    },
                actions =
                    portal.actions +
                        Models.action(
                            "comment-add",
                            ActionKind.CREATE,
                            "/tickets/{id}",
                            name = "Şərh yaz",
                            allowed = setOf("manager"),
                            httpPath = "/tickets/{id}/comments",
                        ),
            )

        val composed = useCase().compose(model, request(maxIdeas = 50, instructions = "şərh"))

        val comment = composed.campaign.step("comment-add-happy")
        (comment.action as StepAction.Do).instruction shouldContain "/tickets/{event.tickets_created.id} səhifəsini aç"
        comment.emits!!.event shouldBe "comments_created"
        val ids = composed.campaign.steps.map { it.id }
        (ids.indexOf("ticket-submit-happy") < ids.indexOf("comment-add-happy")) shouldBe true
        composed.covered
            .single { it.idea.actionId == "comment-add" && it.idea.pattern == TestPattern.HAPPY_PATH }
            .stepIds shouldContainExactly listOf("ticket-submit-happy", "comment-add-happy")
        validator.validate(composed.campaign, runFunctions).shouldBeEmpty()
    }

    @Test
    fun `with a test API only the resources the trial saw it serve get oracle ids and checks, others are named by their form`() {
        val portal = Models.portal()
        val model =
            portal.copy(
                pages =
                    portal.pages +
                        Models.page(
                            "/company",
                            Models.form(ActionKind.CREATE, "company-department-submit", "/company/departments", Models.field("name")),
                            reachableBy = setOf("admin"),
                        ),
                actions =
                    portal.actions +
                        Models.action(
                            "company-department-submit",
                            ActionKind.CREATE,
                            "/company",
                            name = "Əlavə et",
                            allowed = setOf("admin"),
                            httpPath = "/company/departments",
                        ),
            )

        val composed = useCase().compose(model, request(maxIdeas = 50, testApi = true, instructions = "departament"))

        val department = composed.campaign.step("company-department-submit-happy")
        department.emits!!.event shouldBe "departments_created"
        department.assertions.none { it is AssertionSpec.Oracle } shouldBe true
        composed.campaign.target.idSources.keys shouldBe setOf("announcements_created", "tickets_created")
        composed.campaign.target.idSources.values
            .map { (it as IdSource.OracleField).path }
            .none { "/test/company" in it || "/test/departments" in it } shouldBe true
        validator.validate(composed.campaign, runFunctions).shouldBeEmpty()
    }

    @Test
    fun `a draft that would not validate is refused instead of returned`() {
        val error =
            shouldThrow<ScenarioGenerationException> { useCase(knownRunFunctions = setOf("login")).compose(Models.portal(), request()) }

        error.issues.map { it.message }.any { "unknown run function 'register_owner'" in it } shouldBe true
    }

    @Test
    fun `execute stores the draft and announces it in the exploration's event log`() =
        runTest {
            val model: SiteModel = Models.portal()
            repository.create(
                ExplorationRecord(
                    ExplorationId("exp_1"),
                    ExplorationRequest(Models.TARGET, "müraciət göndər", ExplorationBudget(), setOf(ExplorationPhase.ANONYMOUS)),
                    ExplorationStatus.COMPLETED,
                    Models.AT,
                ),
            )
            repository.saveModel(model)
            val seen = CopyOnWriteArrayList<ExplorationEvent>()

            val draft = useCase().execute(ScenarioRequest(ExplorationId("exp_1"), maxIdeas = 1), { seen += it })

            draft.id shouldBe "drf_1"
            draft.modelVersion shouldBe 1
            draft.covered
                .filterNot { it.idea.pattern.siteWide || it.idea.pattern == TestPattern.BOUNDARY }
                .single()
                .idea.actionId shouldBe "ticket-submit"
            repository.drafts(ExplorationId("exp_1")) shouldContainExactly listOf(draft)
            val ready = seen.single().shouldBeInstanceOf<ExplorationEvent.DraftReady>()
            ready.header.seq shouldBe 1
            ready.draftId shouldBe draft.id
            repository.events(ExplorationId("exp_1")) shouldContain ready
            shouldThrow<IllegalArgumentException> { useCase().execute(ScenarioRequest(ExplorationId("exp_9"))) }
        }

    @Test
    fun `a form on an object every visitor sees listed is tried on the first one of the list`() {
        val signUp = Models.form(ActionKind.CREATE, "book", "/bookings", Models.field("name", required = true)).copy(actionPath = null)
        val choose = Models.form(ActionKind.SUBMIT, "show", "/", Models.field("kind", "select"), method = "GET")
        val visitor = setOf("anonymous")
        val club =
            Models.model(
                listOf(
                    Models.page("/", choose, reachableBy = visitor).copy(lists = mapOf("/events/{id}" to 5)),
                    Models.page("/events/{id}", signUp, reachableBy = visitor),
                    Models.page("/bookings", reachableBy = visitor).copy(lists = mapOf("/events/{id}" to 2)),
                ),
                listOf(
                    Models.action("book", ActionKind.CREATE, "/events/{id}", name = "Yazıl", allowed = visitor),
                    Models.action("show", ActionKind.SUBMIT, "/", name = "Göstər", allowed = visitor),
                    Models.action("save", ActionKind.UPDATE, "/bookings", name = "Yadda saxla", allowed = visitor),
                ),
                roles = listOf("anonymous"),
            )
        val tenant = GateMaps.tenantFor(club, owner = null, testApi = false)

        val campaign = useCase().compose(club, request(maxIdeas = 50).copy(tenant = tenant, testers = 1)).campaign

        val book = "[data-testid=\"book\"]"
        campaign.step("book-empty-form").action shouldBe StepAction.Run("empty_form", mapOf("page" to "/>/events/*", "submit" to book))
        campaign.step("book-double-click").action shouldBe StepAction.Run("double_click", mapOf("page" to "/>/events/*", "submit" to book))
        val happy = campaign.step("book-happy")
        (happy.action as StepAction.Do).instruction shouldContain
            "/ səhifəsini aç, oradakı siyahıdan birincinin öz səhifəsinə keç (/events/*) və 'Yazıl' ilə yeni qeyd yarat"
        happy.emits?.idSource shouldBe null
        campaign.step("show-search").action shouldBe
            StepAction.Run("search_form", mapOf("page" to "/", "submit" to "[data-testid=\"show\"]"))
        campaign.step("save-edit").action shouldBe
            StepAction.Run("edit_form", mapOf("page" to "/bookings", "submit" to "[data-testid=\"save\"]", "fields" to "own"))
        campaign.steps.none { it.id == "save-happy" } shouldBe true
        (campaign.step("site-content").action as StepAction.Run).args["pages"] shouldBe "/,/bookings,/>/events/*"
        validator.validate(campaign, runFunctions).shouldBeEmpty()
    }

    @Test
    fun `a room every visitor sees listed is reserved on the first one of the list, though its button stands in no form`() {
        val visitor = setOf("anonymous")
        val rooms =
            Models.model(
                listOf(
                    Models.page("/", reachableBy = visitor).copy(lists = mapOf("/rooms/{id}" to 3)),
                    Models.page("/rooms/{id}", reachableBy = visitor),
                ),
                listOf(Models.action("reserve", ActionKind.CREATE, "/rooms/{id}", name = "Reserve Now", allowed = visitor)),
                roles = visitor.toList(),
            )
        val tenant = GateMaps.tenantFor(rooms, owner = null, testApi = false)

        val campaign = useCase().compose(rooms, request(maxIdeas = 50).copy(tenant = tenant, testers = 1)).campaign

        (campaign.step("reserve-happy").action as StepAction.Do).instruction shouldContain
            "/ səhifəsini aç, oradakı siyahıdan birincinin öz səhifəsinə keç (/rooms/*) və 'Reserve Now' əməliyyatını icra et"
    }

    @Test
    fun `nothing is written for a page the instructions say to leave alone`() {
        val staff = setOf("employee")
        val site =
            Models.model(
                listOf("/notes", "/invoices").map { path ->
                    Models
                        .page(path, Models.form(ActionKind.CREATE, "note", path, Models.field("name")), reachableBy = staff)
                        .copy(lists = mapOf("$path/{id}" to 5))
                },
                listOf("/notes", "/invoices").map { path ->
                    Models.action("add${path.replace('/', '-')}", ActionKind.CREATE, path, name = "Add to basket", allowed = staff)
                },
            )

        fun steps(instructions: String?) =
            useCase()
                .compose(site, request(maxIdeas = 50).copy(instructions = instructions))
                .campaign.steps
                .map { it.action.toString() }

        steps(null).count { "/invoices" in it } shouldBeGreaterThan 0
        val left = steps("Test /notes. Do not touch /invoices.")
        left.filter { "/invoices" in it }.shouldBeEmpty()
        left.count { "/notes" in it } shouldBeGreaterThan 0
    }

    @Test
    fun `no way to what is left alone is drafted, neither a form that writes there nor a list, a next part or a basket`() {
        val staff = setOf("employee")
        val bill = Models.form(ActionKind.CREATE, "bill", "/invoices", Models.field("name"))
        val hidden = Models.form(ActionKind.CREATE, "draft", "/invoices", Models.field("title")).copy(opener = "[data-testid=\"new-bill\"]")
        val first = Models.form(ActionKind.SUBMIT, "next", null, Models.field("name")).copy(leadsOn = true)
        val site =
            Models.model(
                listOf(
                    Models.page("/desk", bill, hidden, reachableBy = staff).copy(lists = mapOf("/invoices/{id}" to 5)),
                    Models.page("/visit", first, reachableBy = staff),
                    Models.page("/shop", reachableBy = staff),
                ),
                listOf(
                    Models.action("bill", ActionKind.CREATE, "/desk", name = "Add bill", allowed = staff),
                    Models.action("new-bill", ActionKind.CREATE, "/desk", name = "New bill", allowed = staff),
                    Models.action("buy", ActionKind.OTHER, "/shop", name = "Add to basket", allowed = staff),
                ),
            )

        fun draft(instructions: String?) = useCase().compose(site, request(maxIdeas = 50).copy(instructions = instructions))

        fun runs(instructions: String?) =
            draft(instructions).campaign.steps.mapNotNull { (it.action as? StepAction.Run)?.let { run -> "${run.function} ${run.args}" } }

        val free = runs(null)
        listOf("form_parts", "basket_checks", "record_checks").forEach { name ->
            withClue("$name in $free") { free.any { it.startsWith(name) } shouldBe true }
        }
        val left = runs("Do not touch /invoices and /cart.")
        listOf("form_parts", "basket_checks", "record_checks", "empty_form").forEach { name ->
            withClue("$name in $left") { left.none { it.startsWith(name) } shouldBe true }
        }
        left.none { "/invoices" in it } shouldBe true

        fun does(instructions: String?) =
            draft(instructions)
                .campaign.steps
                .map { it.action.toString() }
                .filter { "New bill" in it }
        does(null).isEmpty() shouldBe false
        does("Do not touch /invoices.") shouldBe emptyList()
    }

    @Test
    fun `each page with a list is worked once, before the scenario writes or once it filled that list, by someone who sees it`() {
        val visitor = setOf("anonymous")
        val site =
            Models.model(
                listOf(
                    Models.page("/", reachableBy = visitor),
                    Models.page("/events", reachableBy = visitor).copy(lists = mapOf("/events/{id}" to 5)),
                    Models.page("/events/{id}", reachableBy = visitor).copy(table = true),
                    Models.page(
                        "/notes",
                        Models.form(ActionKind.CREATE, "note", "/notes", Models.field("name")),
                        reachableBy = visitor,
                    ),
                ),
                listOf(Models.action("note", ActionKind.CREATE, "/notes", name = "Add note", allowed = visitor)),
                roles = visitor.toList(),
            )
        val tenant = GateMaps.tenantFor(site, owner = null, testApi = false)

        val wanted = request(maxIdeas = 50).copy(tenant = tenant, testers = 1)
        val campaign = useCase().compose(site, wanted).campaign

        campaign.steps.take(2).map { it.id to it.action } shouldContainExactly
            listOf(
                "events-id-list" to StepAction.Run("list_checks", mapOf("page" to "/events>/events/*")),
                "events-list" to StepAction.Run("list_checks", mapOf("page" to "/events")),
            )
        // The list the draft makes records for is worked after them.
        val ids = campaign.steps.map { it.id }
        ids.filter { it.endsWith("-list") } shouldContainExactly listOf("events-id-list", "events-list", "notes-list")
        ids.indexOf("notes-list") shouldBe ids.indexOfFirst { it.endsWith("-record") } + 1
        validator.validate(campaign, runFunctions).shouldBeEmpty()
        // Without the owner's proof nothing is pressed.
        val looked = useCase().compose(site, wanted.copy(readOnly = true)).campaign
        looked.allSteps.none { (it.action as? StepAction.Run)?.function == "list_checks" } shouldBe true
    }

    @Test
    fun `a shop gets its basket tried and a form in several parts is gone through once, from its first part`() {
        val visitor = setOf("anonymous")

        fun part(
            pattern: String,
            submit: String,
            field: String,
        ) = Models.page(
            pattern,
            Models.form(ActionKind.SUBMIT, submit, null, Models.field(field)).copy(leadsOn = true),
            reachableBy = visitor,
        )
        val site =
            Models.model(
                listOf(
                    Models.page("/", reachableBy = visitor),
                    Models.page("/shop", reachableBy = visitor),
                    part("/join", "to-account", "name"),
                    part("/join/account", "to-review", "email"),
                    part("/checkout", "to-payment", "address"),
                ),
                listOf(Models.action("add", ActionKind.CREATE, "/shop", name = "Add to cart", allowed = visitor)),
                roles = visitor.toList(),
            )
        val wanted = request(maxIdeas = 50).copy(tenant = GateMaps.tenantFor(site, owner = null, testApi = false), testers = 1)

        fun drafted(readOnly: Boolean) =
            useCase()
                .compose(site, wanted.copy(readOnly = readOnly))
                .campaign.allSteps
                .map { it.action }
                .filterIsInstance<StepAction.Run>()
                .filter { it.function == "basket_checks" || it.function == "form_parts" }

        drafted(readOnly = false) shouldContainExactlyInAnyOrder
            listOf(
                StepAction.Run("basket_checks", mapOf("page" to "/shop")),
                StepAction.Run("form_parts", mapOf("page" to "/join", "submit" to "[data-testid=\"to-account\"]")),
            )
        drafted(readOnly = true).shouldBeEmpty()
    }

    @Test
    fun `a tag is typed only into forms that make something new or search, and buttons are pressed on pages of a role's own`() {
        val visitor = setOf("anonymous")

        fun form(
            kind: ActionKind,
            submit: String,
            type: String = "text",
        ) = Models.form(kind, submit, null, Models.field("field", type))
        val site =
            Models.model(
                listOf(
                    Models.page("/notes", form(ActionKind.CREATE, "note"), form(ActionKind.UPDATE, "rename"), reachableBy = visitor),
                    Models.page("/find", form(ActionKind.OTHER, "find").copy(purpose = "search form"), reachableBy = visitor),
                    Models.page("/pay", form(ActionKind.SUBMIT, "pay", "number"), reachableBy = visitor),
                    Models.page("/notes/{id}", form(ActionKind.CREATE, "comment"), reachableBy = visitor),
                    Models.page("/things/{id}", form(ActionKind.CREATE, "remark"), reachableBy = visitor),
                    Models.page("/admin/users", form(ActionKind.CREATE, "user"), reachableBy = visitor),
                    Models.page("/login", form(ActionKind.LOGIN, "enter", "password"), reachableBy = visitor),
                ),
                emptyList(),
                roles = visitor.toList(),
            )
        val wanted = request(maxIdeas = 50).copy(tenant = GateMaps.tenantFor(site, owner = null, testApi = false), testers = 1)

        fun runs(
            function: String,
            readOnly: Boolean = false,
            instructions: String? = null,
        ) = useCase()
            .compose(site, wanted.copy(readOnly = readOnly, instructions = instructions))
            .campaign.allSteps
            .mapNotNull { it.action as? StepAction.Run }
            .filter { it.function == function }
            .map { it.args }

        val typed = runs("markup_form")
        withClue(typed) {
            typed.map { it["submit"].orEmpty() }.filter { "note" in it } shouldHaveSize 1
            typed.map { it["submit"].orEmpty() }.filter { "find" in it } shouldHaveSize 1
            typed.none { args -> listOf("rename", "pay", "remark", "user", "enter").any { it in args["submit"].orEmpty() } } shouldBe true
        }
        runs("control_checks").map { it.getValue("pages") } shouldContainExactlyInAnyOrder listOf("/login", "/notes,/find,/pay")
        runs("control_checks", instructions = "Do not touch /pay.").none { "/pay" in it.getValue("pages") } shouldBe true
        (runs("markup_form", readOnly = true) + runs("control_checks", readOnly = true)).shouldBeEmpty()
    }

    @Test
    fun `the forms of an administration page anybody may open are sent by no step`() {
        fun model(seenBy: Set<String>) =
            Models.model(
                pages =
                    listOf(
                        Models.page("/"),
                        Models.page(
                            "/bank/admin.htm",
                            Models.form(ActionKind.CREATE, "settings-submit", "/bank/admin.htm", Models.field("title")),
                            reachableBy = seenBy,
                        ),
                    ),
                actions =
                    listOf(
                        Models.action(
                            "settings-submit",
                            ActionKind.CREATE,
                            "/bank/admin.htm",
                            allowed = setOf("manager"),
                            httpPath = "/bank/admin.htm",
                        ),
                    ),
            )

        val open = useCase().compose(model(setOf("anonymous", "manager")), request(maxIdeas = 50))
        val closed = useCase().compose(model(setOf("manager")), request(maxIdeas = 50))

        open.yaml shouldNotContain "data-testid=\"settings-submit"
        open.skipped.any { "administration page open to everybody" in it.reason } shouldBe true
        closed.yaml shouldContain "settings-submit"
        closed.skipped.none { "administration page" in it.reason } shouldBe true
    }

    private fun oneForm(
        path: String,
        kind: ActionKind,
        name: String,
        field: FieldModel = Models.field("reason"),
    ): SiteModel {
        val trials = FormTrials(emptyMap(), listOf(FormTrial(TrialExpectation.REFUSED, mapOf(field.selector to ""))))
        val form = Models.form(kind, "go", null, field).copy(trials = trials, seenBy = setOf("manager"))
        val pages = listOf(Models.page("/"), Models.page(path, form, reachableBy = setOf("manager")))
        return Models.model(pages, listOf(Models.action("go", kind, path, name = name)))
    }

    @Test
    fun `what somebody ordered or subscribed to is cancelled by no step, and the draft says why`() {
        val pressed =
            listOf(
                "Cancel subscription",
                "Cancel order",
                "Siparişi iptal et",
                "Abunəliyi dayandır",
                "Отменить заказ",
            ).map { "/plan" to it } +
                listOf("/subscription" to "Cancel", "/orders" to "Cancel", "/orders" to "Ləğv et", "/orders" to "Отменить") +
                listOf("Cancel plan", "End subscription", "Stop subscription", "Cancel renewal", "Refund").map { "/billing" to it } +
                listOf("appointment", "ticket", "trial", "registration", "event", "request").map { "/mine" to "Cancel $it" } +
                listOf("İptal et", "Randevuyu iptal et", "Отменить запись", "Bileti ləğv et").map { "/bookings" to it }
        pressed.forEach { (path, name) ->
            val composed = useCase().compose(oneForm(path, ActionKind.SUBMIT, name), request(maxIdeas = 50))

            withClue("$path $name") {
                composed.campaign.steps
                    .map { it.id }
                    .filter { it.startsWith("go-") }
                    .shouldBeEmpty()
                composed.campaign.coverage.any { "cancels an order" in it } shouldBe true
            }
        }
    }

    @Test
    fun `nothing that was there before is approved, rejected or closed, neither by an idea nor by trials`() {
        val cases =
            listOf("/requests", "/requests/{id}").flatMap { path ->
                listOf(ActionKind.REJECT to "Reject", ActionKind.APPROVE to "Təsdiqlə", ActionKind.ASSIGN to "Assign").map { path to it }
            } + ("/tickets" to (ActionKind.UPDATE to "Close ticket")) +
                // A comment field beside the button makes a form of another kind of it.
                listOf("/requests", "/requests/{id}").flatMap { path ->
                    listOf("Approve", "Təsdiqlə", "Одобрить", "Accept", "Onayla", "Rədd et").map { path to (ActionKind.CREATE to it) }
                } +
                listOf(
                    "Suspend",
                    "Ban",
                    "Block user",
                    "Mark as paid",
                    "Dondur",
                    "Заморозить",
                    "Check out",
                    "Check in",
                    "Add to blacklist",
                    "Add strike",
                    "Send invoice",
                    "Send to archive",
                    "Arxivə göndər",
                    "Отправить в архив",
                    "Отправить в корзину",
                    "Arşive gönder",
                    "Çöpe gönder",
                    "Add ban",
                    "Bloka əlavə et",
                    "Добавить в бан",
                    "Send password reset",
                    "Send to bin",
                    "Send to junk",
                    "Add to banned",
                    "Add suspension",
                    "Bloklananlara əlavə et",
                    "Qadağa əlavə et",
                    "Добавить блокировку",
                    "Добавить в заблокированные",
                    "Добавить в банлист",
                    "Отправить в мусор",
                    "Geri dönüşüm kutusuna gönder",
                    "Yasaklılara ekle",
                ).map {
                    "/requests/{id}" to (ActionKind.CREATE to it)
                }
        cases.forEach { (path, action) ->
            val site = oneForm(path, action.first, action.second, Models.field("days", "number"))
            // The list a visitor sees leads to objects no step makes.
            val list = Models.page("/requests", reachableBy = setOf("manager")).copy(lists = mapOf("/requests/{id}" to 3))
            val pages = if (path == "/requests/{id}") site.pages + list else site.pages

            val composed = useCase().compose(site.copy(pages = pages), request(maxIdeas = 50))

            withClue("$path ${action.second}") {
                composed.campaign.steps
                    .map { it.id }
                    .filter { it.startsWith("go-") && !it.endsWith("permission") }
                    .shouldBeEmpty()
                composed.campaign.coverage.any { "decides about something" in it } shouldBe true
            }
        }
    }
}
