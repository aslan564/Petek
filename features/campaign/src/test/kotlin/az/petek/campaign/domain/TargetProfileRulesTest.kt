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

package az.petek.campaign.domain

import az.petek.campaign.testing.KNOWN_RUN_FUNCTIONS
import az.petek.campaign.testing.campaign
import az.petek.campaign.testing.settings
import az.petek.campaign.testing.step
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import java.net.URI
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The flow, overlay, API prefix and pacing rules of the campaign validator ([TargetProfileRules]). */
class TargetProfileRulesTest {
    private val validator = DefaultCampaignValidator()

    private fun issues(
        target: TargetProfile,
        pacing: Pacing = Pacing.NONE,
        sourceLines: SourceLines = SourceLines.NONE,
    ): List<ValidationIssue> =
        validator.validate(
            campaign(step("s1"), settings = settings().copy(pacing = pacing), target = target, sourceLines = sourceLines),
            KNOWN_RUN_FUNCTIONS,
        )

    private fun messages(target: TargetProfile): List<String> = issues(target).map { it.message }

    private fun withFlow(
        name: String,
        vararg steps: FlowStep,
        selectors: Map<String, String> = emptyMap(),
    ): TargetProfile =
        TargetProfile.DEFAULT.copy(
            selectors = selectors,
            flows =
                TargetProfile.DEFAULT_FLOWS + (name to Flow(steps.toList())),
        )

    private fun single(
        target: TargetProfile,
        fragment: String,
    ): String {
        val all = messages(target)
        val matching = all.filter { fragment in it }
        check(matching.size == 1) { "expected one issue containing '$fragment', got:\n${all.joinToString("\n")}" }
        return matching.single()
    }

    @Test
    fun `the contract flows and a plain profile are valid`() {
        messages(TargetProfile.DEFAULT).shouldBeEmpty()
    }

    @Test
    fun `a realistic custom login flow is valid`() {
        val target =
            withFlow(
                FlowNames.LOGIN,
                FlowStep.Goto("login"),
                FlowStep.Fill("login.email", "{self.email}"),
                FlowStep.Fill("login.password", "{self.password}"),
                FlowStep.Fill("login.company_code", "{shared.company_code}"),
                FlowStep.Click("role=button[name=\"Daxil ol\"]"),
                FlowStep.WaitFor(
                    listOf("session.user_name"),
                    null,
                    30.seconds,
                    FlowFailure(FlowFailureReason.LOGIN_FAILED, "Login as {self.email} failed on {url}", "role=alert"),
                ),
                FlowStep.EmailLink(LinkPurpose.VERIFY, "registration/verify\\?token=", into = ValueTarget.vars("verify")),
                FlowStep.Goto("{vars.verify}"),
                FlowStep.Read("#code", ValueTarget.shared("company_code"), "([A-Z0-9]{8})"),
                FlowStep.SetShared("greeting", "{self.first_name} {self.last_name} @ {campaign.company}"),
                FlowStep.SaveSession,
                selectors = mapOf("login.company_code" to "input[autocomplete=organization]"),
            )

        messages(target).shouldBeEmpty()
    }

    @Test
    fun `flows have steps, and a misspelt built-in flow is not taken for a brick`() {
        single(withFlow("logn", FlowStep.SaveSession), "flow 'logn' looks like the built-in flow 'login' misspelt") shouldContain
            FlowNames.ALL.joinToString(", ")
        single(withFlow("sing_up", FlowStep.SaveSession), "looks like the built-in flow 'sign_up'")
        single(withFlow(FlowNames.LOGIN), "flow 'login' has no steps")
    }

    @Test
    fun `any other plain name is a brick, with params its steps read as args`() {
        val brick = Flow(listOf(FlowStep.Fill("#title", "{args.title} {self.email}"), FlowStep.Pause(2.seconds)), listOf("title"))
        messages(TargetProfile.DEFAULT.copy(flows = TargetProfile.DEFAULT_FLOWS + ("create_ticket" to brick))).shouldBeEmpty()
    }

    @Test
    fun `brick names, params and args are checked`() {
        fun with(
            name: String,
            flow: Flow,
        ) = TargetProfile.DEFAULT.copy(flows = TargetProfile.DEFAULT_FLOWS + (name to flow))
        val click = listOf(FlowStep.Click("#save"))

        single(with("Create-Ticket", Flow(click)), "flow name 'Create-Ticket' must use only lower-case letters")
        single(with(FlowNames.LOGIN, Flow(click + FlowStep.SaveSession, listOf("x"))), "only bricks take params")
        single(with("save", Flow(click, listOf("Title"))), "parameter 'Title' must use only")
        single(with("save", Flow(click, listOf("a", "a"))), "names parameter 'a' more than once")
        single(
            with("save", Flow(listOf(FlowStep.Fill("#t", "{args.titel}")), listOf("title"))),
            "unknown argument {args.titel}",
        ) shouldContain
            "params: title"
        single(with("save", Flow(listOf(FlowStep.Fill("#t", "{args.title}")))), "only a brick with params has arguments")
    }

    @Test
    fun `an upload names a file of the test files folder, never a path of the machine`() {
        messages(withFlow("attach", FlowStep.Upload("#file", "tickets/photo.png"))).shouldBeEmpty()
        single(withFlow("attach", FlowStep.Upload("#file", "/etc/passwd")), "not a path of the machine")
        single(withFlow("attach", FlowStep.Upload("#file", "C:\\keys\\id.pem")), "not a path of the machine")
        single(withFlow("attach", FlowStep.Upload("#file", "../secret.key")), "must not leave the test files folder")
        single(withFlow("attach", FlowStep.Upload("#file", " ")), "must name a test file")
    }

    @Test
    fun `a pause is more than nothing and at most a minute`() {
        single(withFlow("wait_a_bit", FlowStep.Pause(Duration.ZERO)), "must be more than 0 and at most 60 seconds")
        single(withFlow("wait_a_bit", FlowStep.Pause(61.seconds)), "must be more than 0 and at most 60 seconds")
        messages(withFlow("wait_a_bit", FlowStep.Pause(60.seconds))).shouldBeEmpty()
    }

    @Test
    fun `verify_identity must assert the identity somewhere`() {
        single(withFlow(FlowNames.VERIFY_IDENTITY, FlowStep.SaveSession), "must contain an assert_identity step")
        messages(
            withFlow(
                FlowNames.VERIFY_IDENTITY,
                FlowStep.IfVisible("#menu", listOf(FlowStep.AssertIdentity("session.user_name"))),
            ),
        ).shouldBeEmpty()
    }

    @Test
    fun `the password may only be typed into a field`() {
        messages(withFlow(FlowNames.LOGIN, FlowStep.Fill("login.password", "{self.password}"))).shouldBeEmpty()

        val target =
            withFlow(
                FlowNames.LOGIN,
                FlowStep.Goto("/login?p={self.password}"),
                FlowStep.Select("#x", "{self.password}"),
                FlowStep.SetShared("leak", "{self.password}"),
                FlowStep.WaitFor(emptyList(), "{self.password}"),
                FlowStep.WaitFor(listOf("#a"), null, failure = FlowFailure(message = "wrong {self.password}")),
                FlowStep.Click("text={self.password}"),
            )

        messages(target).count { "{self.password} may only be typed into a field" in it } shouldBe 6
    }

    @Test
    fun `only flow placeholders are allowed, and url only in failure messages`() {
        val target =
            withFlow(
                FlowNames.LOGIN,
                FlowStep.Fill("login.email", "{self.nickname}"),
                FlowStep.Fill("login.email", "{last_id}"),
                FlowStep.Fill("login.email", "{shared.Bad-Key}"),
                FlowStep.Fill("login.email", "{url}"),
                FlowStep.Fill("login.email", "{Self.Email}"),
            )

        val all = messages(target)

        all.single { "{self.nickname}" in it } shouldContain "self fields: email, name"
        all.single { "{last_id}" in it } shouldContain "flows may use {self.<field>}"
        all.single { "'{shared.Bad-Key}' looks like a placeholder" in it }
        all.single { "{url} is only available in failure messages" in it }
        all.single { "'{Self.Email}' looks like a placeholder" in it }
    }

    @Test
    fun `braces to be typed as they are are written twice`() {
        messages(
            withFlow(FlowNames.LOGIN, FlowStep.Fill("login.email", "{{url}}"), FlowStep.Fill("login.email", "{{User.Name}} {{ x }}")),
        ).filter { "{" in it } shouldBe emptyList()
    }

    @Test
    fun `selector references must exist when they are shaped like a key of a known group`() {
        single(withFlow(FlowNames.LOGIN, FlowStep.Click("login.emial")), "'login.emial' looks like a selector key") shouldContain
            "login.email, login.error, login.password, login.submit"
        messages(withFlow(FlowNames.LOGIN, FlowStep.Click("button.primary"), FlowStep.Click("p.font-medium"))).shouldBeEmpty()
        single(withFlow(FlowNames.LOGIN, FlowStep.Click(" ")), "selector must not be blank")
    }

    @Test
    fun `a campaign's own selector keys count as keys`() {
        val target = withFlow(FlowNames.LOGIN, FlowStep.Click("login.sso"), selectors = mapOf("login.sso" to "#sso"))

        messages(target).shouldBeEmpty()
    }

    @Test
    fun `goto takes path keys, target paths and templates but never another host`() {
        messages(withFlow(FlowNames.LOGIN, FlowStep.Goto("login"), FlowStep.Goto("/x"), FlowStep.Goto("{vars.link}"))).shouldBeEmpty()

        val target =
            withFlow(
                FlowNames.LOGIN,
                FlowStep.Goto("https://evil.example/login"),
                FlowStep.Goto("//evil.example"),
                FlowStep.Goto("relative/path"),
                FlowStep.Goto(" "),
            )

        val all = messages(target)
        all.count { "must be a path key, a path on the target" in it } shouldBe 3
        all.count { "must not be blank" in it } shouldBe 1
    }

    @Test
    fun `regular expressions must compile`() {
        val target =
            withFlow(
                FlowNames.LOGIN,
                FlowStep.ExpectUrl("(unclosed"),
                FlowStep.EmailLink(LinkPurpose.ANY, "[bad"),
                FlowStep.Read("#a", ValueTarget.vars("x"), "*nothing"),
            )

        messages(target).count { "is not a valid regular expression" in it } shouldBe 3
    }

    @Test
    fun `timeouts must be positive and finite`() {
        val target =
            withFlow(
                FlowNames.LOGIN,
                FlowStep.WaitFor(listOf("#a"), null, Duration.ZERO),
                FlowStep.ExpectUrl("/x", (-1).seconds),
                FlowStep.IfVisible("#a", listOf(FlowStep.Click("#b")), Duration.INFINITE),
            )

        messages(target).count { "timeout_s must be positive and finite" in it } shouldBe 3
    }

    @Test
    fun `wait_for needs exactly one thing to wait for and if_visible needs steps`() {
        single(withFlow(FlowNames.LOGIN, FlowStep.WaitFor(listOf("#a"), "text")), "needs exactly one of selector, any or text")
        single(withFlow(FlowNames.LOGIN, FlowStep.WaitFor(emptyList(), null)), "needs exactly one of selector, any or text")
        single(withFlow(FlowNames.LOGIN, FlowStep.WaitFor(emptyList(), " ")), "text must not be blank")
        single(withFlow(FlowNames.LOGIN, FlowStep.IfVisible("#a", emptyList())), "needs at least one step under then")
    }

    @Test
    fun `journeys need labelled pages, a known start and at least one visit`() {
        val page = JourneyPage("the form", "#form", listOf(FlowStep.Click("#go")))
        val target =
            withFlow(
                FlowNames.LOGIN,
                FlowStep.Journey(
                    " ",
                    "#done",
                    listOf(page, page, page.copy(steps = emptyList(), label = "x")),
                    start = "nowhere",
                    maxVisits = 0,
                ),
                FlowStep.Journey("empty", "#done", emptyList()),
            )

        val all = messages(target)

        all.single { "label must not be blank" in it }
        all.single { "label 'the form' is used twice" in it }
        all.single { "pages[2] needs at least one step" in it }
        all.single { "start 'nowhere' is not the label of one of its pages" in it }
        all.single { "max_visits must be at least 1, was 0" in it }
        all.single { "needs at least one page" in it }
    }

    @Test
    fun `steps nested in journeys and conditions are checked too`() {
        val target =
            withFlow(
                FlowNames.LOGIN,
                FlowStep.Journey(
                    "signing in",
                    "session.user_name",
                    listOf(
                        JourneyPage(
                            "the login page",
                            "login.email",
                            listOf(FlowStep.IfVisible("#x", listOf(FlowStep.Goto("https://elsewhere")))),
                            stuck = FlowFailure(message = "{nope}"),
                        ),
                    ),
                ),
            )

        val all = issues(target)

        all.map { it.message }.single { "target_profile.flows.login[0].journey.pages[0].steps[0].if_visible.then[0].goto" in it }
        all.map { it.message }.single { "unknown placeholder {nope}" in it } shouldContain "pages[0].stuck"
    }

    @Test
    fun `the shared invitation link cannot be overwritten`() {
        val target =
            withFlow(
                FlowNames.LOGIN,
                FlowStep.SetShared("invite_link", "x"),
                FlowStep.Read("#a", ValueTarget.shared("invite_link")),
                FlowStep.EmailLink(LinkPurpose.ANY, into = ValueTarget.shared("invite_link")),
            )

        messages(target).count { "cannot store into shared.invite_link" in it } shouldBe 3
    }

    @Test
    fun `shared keys use the value key alphabet`() {
        single(withFlow(FlowNames.LOGIN, FlowStep.SetShared("Company-Code", "x")), "must use only lower-case letters")
    }

    @Test
    fun `the API prefix is empty, a clean path or the full address of an API on its own host`() {
        listOf("", "/api", "/api/v1", "/rest/v2.1", "https://api.example.com/v1", "http://127.0.0.1:18081", "https://API.example.com")
            .forEach { prefix -> messages(TargetProfile.DEFAULT.copy(apiPrefix = prefix)).shouldBeEmpty() }
        listOf(
            "api",
            "/api/",
            "//api",
            "/api?x=1",
            "/a pi",
            "https://api.example.com/v1/",
            "https://user:pass@api.example.com/v1",
            "https://api.example.com/v1?key=1",
            "ftp://api.example.com/v1",
            "https:///v1",
        ).forEach { prefix -> single(TargetProfile.DEFAULT.copy(apiPrefix = prefix), "api_prefix must be empty, a path like /api/v1") }
        TargetProfile.DEFAULT.copy(apiPrefix = "https://API.example.com:8443/v1").apiOrigin shouldBe URI("https://api.example.com:8443")
        TargetProfile.DEFAULT.copy(apiPrefix = "/api/v1").apiOrigin shouldBe null
    }

    @Test
    fun `local storage keys and dismiss selectors must not be blank`() {
        val target = TargetProfile.DEFAULT.copy(localStorage = mapOf(" " to "1"), dismiss = listOf("#ok", ""))

        val all = messages(target)

        all.single { "local_storage has a blank key" in it }
        all.single { "target_profile.dismiss[1]: selector must not be blank" in it }
    }

    @Test
    fun `dismiss selectors are used as written, so a placeholder in one is reported`() {
        val target = TargetProfile.DEFAULT.copy(dismiss = listOf("role=button[name=\"Qəbul edirəm\"]", "#hi-{self.agent_id}"))

        single(target, "target_profile.dismiss[1]: overlay selectors are checked before every flow step as written")
        messages(TargetProfile.DEFAULT.copy(dismiss = listOf("role=button[name=\"Qəbul edirəm\"]", "session.logout"))).shouldBeEmpty()
    }

    @Test
    fun `visual masks of plain CSS and of selector keys that stand for plain CSS are valid`() {
        val target =
            TargetProfile.DEFAULT.copy(
                selectors = mapOf("visual.clock" to "[data-testid=\"server-clock\"]"),
                visual = VisualProfile(listOf("visual.clock", ".news-ticker", "session.user_name", "header time")),
            )

        messages(target).shouldBeEmpty()
    }

    @Test
    fun `a visual mask named like a visual key that the profile does not define is refused`() {
        // No other visual.* key exists, so the group alone does not tell it apart from CSS; as CSS it would match nothing.
        val forgotten = TargetProfile.DEFAULT.copy(visual = VisualProfile(listOf("visual.clock", ".ticker")))

        single(
            forgotten,
            "target_profile.visual.mask[0]: 'visual.clock' names a selector key, but target_profile.selectors has no such key " +
                "(it has no visual.* keys)",
        )
        val misspelt =
            TargetProfile.DEFAULT.copy(
                selectors = mapOf("visual.clock" to "[data-testid=\"server-clock\"]"),
                visual = VisualProfile(listOf("visual.clok", "visual.clock-face")),
            )
        messages(misspelt) shouldBe
            listOf(0, 1).map { i ->
                val ref = misspelt.visual.mask[i]
                "target_profile.visual.mask[$i]: '$ref' names a selector key, but target_profile.selectors has no such key " +
                    "(its visual.* keys: visual.clock); as CSS it would match nothing, so nothing would be masked"
            }
    }

    @Test
    fun `a visual mask with a placeholder is refused`() {
        val target = TargetProfile.DEFAULT.copy(visual = VisualProfile(listOf(".ticker", "#hi-{self.agent_id}")))

        single(target, "target_profile.visual.mask[1]: masks are looked for on the page as written; they cannot use placeholders")
    }

    @Test
    fun `a blank visual mask is refused`() {
        val target = TargetProfile.DEFAULT.copy(visual = VisualProfile(listOf(" ", ".ticker")))

        messages(target) shouldBe listOf("target_profile.visual.mask[0]: selector must not be blank")
    }

    @Test
    fun `a Playwright-only visual mask is refused with its path`() {
        val target =
            TargetProfile.DEFAULT.copy(
                selectors = mapOf("visual.banner" to "div.banner >> nth=0"),
                visual = VisualProfile(listOf("role=button[name=\"Qəbul edirəm\"]", ".ok", "visual.banner", "li:has-text(\"Bu gün\")")),
            )

        val all = issues(target, sourceLines = SourceLines(mapOf("target_profile.visual.mask[2]" to 41)))

        all.map { it.message.substringBefore(':') } shouldBe
            listOf("target_profile.visual.mask[0]", "target_profile.visual.mask[2]", "target_profile.visual.mask[3]")
        all[0].message shouldContain "uses 'role=', which only Playwright understands"
        all[1].message shouldContain "'visual.banner' (div.banner >> nth=0) uses '>>'"
        all[1].line shouldBe 41
        all[2].message shouldContain "uses ':has-text('"
    }

    @Test
    fun `more than 50 visual masks are refused`() {
        val fifty = (1..VisualProfile.MAX_MASKS).map { ".part-$it" }

        messages(TargetProfile.DEFAULT.copy(visual = VisualProfile(fifty))).shouldBeEmpty()
        single(TargetProfile.DEFAULT.copy(visual = VisualProfile(fifty + ".one-more")), "names 51 selectors; at most 50")
    }

    @Test
    fun `pacing needs a non-negative stagger and at least one parallel actor`() {
        issues(TargetProfile.DEFAULT, Pacing(1500.milliseconds, 3)).shouldBeEmpty()
        issues(TargetProfile.DEFAULT, Pacing((-1).milliseconds, 0)) shouldHaveSize 2
        issues(TargetProfile.DEFAULT, Pacing(Duration.INFINITE)).single().message shouldContain "start_stagger_ms"
        issues(TargetProfile.DEFAULT, Pacing(actionGap = (-1).milliseconds)).single().message shouldContain "action_gap_ms"
        issues(TargetProfile.DEFAULT, Pacing(actionGap = 61.seconds)).single().message shouldContain "at most 60 s"
    }

    @Test
    fun `issues point at the flow step's line`() {
        val lines = SourceLines(mapOf("target_profile.flows.login" to 30, "target_profile.flows.login[1]" to 32))
        val target = withFlow(FlowNames.LOGIN, FlowStep.SaveSession, FlowStep.Goto("https://x"))

        issues(target, sourceLines = lines).single().line shouldBe 32
    }

    @Test
    fun `a leftover api placeholder in a campaign built in code is explained`() {
        val campaign =
            campaign(
                step(
                    "s1",
                    assertions = listOf(AssertionSpec.HttpStatus("{api}/x", "GET", 200)),
                ),
            )

        val all = validator.validate(campaign, KNOWN_RUN_FUNCTIONS).map { it.message }

        all.any { "{api} stands for target_profile.api_prefix" in it } shouldBe true
    }
}
