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

package az.petek.agent.application.runs

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.FailureReason
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.ButtonSite
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.PageControl
import az.petek.browser.domain.PageControls
import az.petek.browser.domain.PressAnswer
import az.petek.browser.domain.SessionOptions
import az.petek.browser.infrastructure.PlaywrightBrowserEngine
import az.petek.browser.testing.FakeBrowserSession
import az.petek.core.time.SystemHarnessClock
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.net.URI
import kotlin.time.Duration.Companion.seconds

/** `control_checks` against [ButtonSite] in real Chromium: a healthy page has nothing to tell. */
@Execution(ExecutionMode.CONCURRENT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ControlChecksRunFunctionTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory

    @BeforeAll
    fun startEngine() = runBlocking<Unit> { sessions = engine.start(BrowserEngineConfig()) }

    @AfterAll
    fun stopEngine() {
        runBlocking { engine.stop() }
    }

    private suspend fun run(
        site: URI,
        function: String,
        args: Map<String, String>,
    ): ActionOutcome {
        val session = sessions.open(SessionOptions("tester", site, defaultTimeout = 5.seconds))
        return try {
            RunFunctionFixture(AgentTestData.itEmployee, contractSite = false, session = { session }, harness = SystemHarnessClock())
                .run(function, args)
        } finally {
            session.close()
        }
    }

    private suspend fun press(
        site: ButtonSite,
        pages: String = "/",
    ): ActionOutcome = site.use { run(it.baseUrl, "control_checks", mapOf("pages" to pages)) }

    private fun ActionOutcome.fine() = withClue(summary) { status shouldBe ActionStatus.SUCCEEDED }

    private fun ActionOutcome.told(
        reason: FailureReason,
        vararg words: String,
    ) = withClue(summary) {
        failureReason shouldBe reason
        words.forEach { summary shouldContain it }
    }

    @Test
    fun `buttons that each do something in their own way are fine, and nothing they send reaches the site`() =
        runBlocking<Unit> {
            val site = ButtonSite()
            val outcome = press(site)
            outcome.fine()
            withClue(outcome.summary) { outcome.summary shouldContain "each did something" }
            site.writes.shouldBeEmpty()
        }

    @Test
    fun `a page that moves by itself or answers late has no silent button`() =
        runBlocking<Unit> {
            listOf(
                "moves by itself",
                "answers late",
            ).map { async { press(ButtonSite(habits = setOf(it, "short"))) } }.awaitAll().forEach { it.fine() }
        }

    @Test
    fun `a button, a link and cards that do nothing are told, a clock beside them is no answer`() =
        runBlocking<Unit> {
            val outcome = press(ButtonSite(defects = setOf("button", "link", "cards"), habits = setOf("moves by itself", "short")))
            outcome.told(
                FailureReason.CONTROL_DEAD,
                "3 problem(s)",
                "/: 'Shop now' does nothing when it is pressed",
                "/: 'Forgot your password?' does nothing",
                "'Blue mug', 'Red mug' (and 1 more like it) looks like something to press",
            )
        }

    @Test
    fun `a silent link of the menu is told once however many pages carry it`() =
        runBlocking<Unit> {
            val outcome = press(ButtonSite(defects = setOf("menu"), habits = setOf("short")), pages = "/,/help")
            outcome.told(FailureReason.CONTROL_DEAD, "1 problem(s): / and /help: 'Our story' of the menu does nothing")
            // The place one is at leads nowhere, and nothing says that it is not this one.
            press(ButtonSite(defects = setOf("menu"), habits = setOf("short")), pages = "/help").run {
                fine()
                withClue(summary) { summary shouldContain "which may be its own page" }
            }
        }

    @Test
    fun `what answers in a way hard to see, or stands for what is chosen already, is not told`() =
        runBlocking<Unit> {
            val site = ButtonSite(habits = setOf("short", "honest"))
            press(site).fine()
            site.writes.shouldBeEmpty()
        }

    @Test
    fun `what rightly does nothing now is not told, only counted`() =
        runBlocking<Unit> {
            press(ButtonSite(habits = setOf("short", "rests"))).run {
                fine()
                withClue(summary) { summary shouldContain "may rightly do nothing now ('" }
            }
            press(ButtonSite(defects = setOf("button"), habits = setOf("short", "rests")))
                .told(FailureReason.CONTROL_DEAD, "1 problem(s): /: 'Shop now' does nothing")
        }

    @Test
    fun `nothing a press or a page being left sends gets out, and the tester stays signed in`() =
        runBlocking<Unit> {
            val site = ButtonSite(habits = setOf("short", "says goodbye"))
            press(site, pages = "/,/help").fine()
            // What the tester's own page sends as the tester goes on is the site's usual work.
            withClue(site.asked.toList()) { site.asked.count { it == "/gone" } shouldBe 0 }
            withClue(site.writes.toList()) { site.writes.size shouldBeLessThanOrEqual TESTERS_OWN }
            withClue(site.cookies.toList()) { site.cookies.first() shouldContain "who=me" }
        }

    @Test
    fun `a click that is only counted and a ring around the pointer are no answer`() =
        runBlocking<Unit> {
            press(ButtonSite(defects = setOf("button"), habits = setOf("short", "counts clicks")))
                .told(FailureReason.CONTROL_DEAD, "1 problem(s): /: 'Shop now' does nothing")
        }

    @Test
    fun `what a finding calls a part of a page holds no whole number of a card`() =
        runBlocking<Unit> {
            val outcome = press(ButtonSite(defects = setOf("numbers"), habits = setOf("short")))
            outcome.told(FailureReason.CONTROL_DEAD, "Leyla …4824")
            withClue(outcome.summary) { outcome.summary shouldNotContain "4539" }
        }

    private suspend fun fake(
        pages: String = "/",
        setUp: FakeBrowserSession.() -> Unit,
    ): Pair<ActionOutcome, FakeBrowserSession> {
        val session = FakeBrowserSession("tester").apply(setUp)
        val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false, session = { session })
        return fixture.run("control_checks", mapOf("pages" to pages)) to session
    }

    @Test
    fun `what was silent before the browser stopped is told, a browser that stops at once tells nothing`() =
        runBlocking<Unit> {
            val two = PageControls(listOf(PageControl("#one", "Shop now", beside = 1), PageControl("#two", "Call us", beside = 2)))
            val (told, half) =
                fake {
                    controls = two
                    trialBreaksAt = 4
                }
            told.told(FailureReason.CONTROL_DEAD, "'Shop now' does nothing", "the browser stopped there")
            half.actions.last { "trial" in it } shouldBe "throw the trial away"
            val (nothing, _) =
                fake {
                    controls = two
                    trialBreaksAt = 1
                }
            nothing.fine()
            nothing.judged shouldBe false
        }

    @Test
    fun `a button that answers once another was pressed stood chosen, one that never does is dead`() =
        runBlocking<Unit> {
            val row = PageControls(listOf(PageControl("#day", "Day view", beside = 1), PageControl("#week", "Week view", beside = 1)))
            val (chosen, _) =
                fake {
                    controls = row
                    pressAnswers["#day"] = listOf(null, null, PressAnswer("the page changed"))
                    pressAnswers["#week"] = listOf(PressAnswer("the page changed"))
                }
            chosen.fine()
            val (dead, _) =
                fake {
                    controls = row
                    pressAnswers["#week"] = listOf(PressAnswer("the page changed"))
                }
            dead.told(FailureReason.CONTROL_DEAD, "'Day view' does nothing")
        }

    @Test
    fun `a button whose page may have answered by itself is neither fine nor dead, by chance it is asked again`() =
        runBlocking<Unit> {
            val maybe = PressAnswer("a change", sure = false)
            val row =
                PageControls(listOf(PageControl("#two", "Second slide", beside = 1), PageControl("#three", "Third slide", beside = 1)))
            val (always, _) =
                fake {
                    controls = row
                    pressAnswers["#two"] = listOf(maybe)
                    // Silent itself, but what stands beside it cannot be told.
                    pressAnswers["#three"] = listOf(null)
                }
            always.fine()
            always.judged shouldBe false
            withClue(always.summary) { always.summary shouldContain "2 could not be judged" }
            val (once, _) =
                fake {
                    controls = PageControls(listOf(PageControl("#one", "Shop now", beside = 1)))
                    pressAnswers["#one"] = listOf(null, maybe, null)
                }
            once.told(FailureReason.CONTROL_DEAD, "'Shop now' does nothing")
        }

    @Test
    fun `when only buttons of the menu were pressed and none did anything, nothing was judged`() =
        runBlocking<Unit> {
            val (outcome, _) = fake { controls = PageControls(listOf(PageControl("#one", "Our story", inMenu = true))) }
            outcome.fine()
            withClue(outcome.summary) {
                outcome.judged shouldBe false
                outcome.summary shouldContain "'Our story' of the menu does nothing"
                outcome.summary shouldNotContain "did something"
            }
        }

    @Test
    fun `where silence can never prove anything a button is pressed once`() =
        runBlocking<Unit> {
            val (outcome, session) =
                fake {
                    controls = PageControls(listOf(PageControl("#one", "Shop now")))
                    pressAnswers["#one"] = listOf(PressAnswer("a socket", sure = false, lasting = true))
                }
            outcome.judged shouldBe false
            withClue(outcome.summary) { outcome.summary shouldContain "none could be judged" }
            session.actions.count { "press #one" in it } shouldBe 1
        }

    @Test
    fun `a button that works on one page does not speak for its silent namesake in another row`() =
        runBlocking<Unit> {
            val session =
                FakeBrowserSession("tester").apply {
                    controlsByUrl["/"] = PageControls(listOf(PageControl("#dead", "Export", inMenu = true)))
                    controlsByUrl["/help"] =
                        PageControls(
                            listOf(
                                PageControl("#works", "Export", beside = 1, inMenu = true),
                                PageControl("#more", "Our story", beside = 1),
                            ),
                        )
                    pressAnswers["#works"] = listOf(PressAnswer("the page changed"))
                    pressAnswers["#more"] = listOf(PressAnswer("the page changed"))
                }
            val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false, session = { session })
            val outcome = fixture.run("control_checks", mapOf("pages" to "/,/help"))
            withClue(outcome.summary) { outcome.summary shouldContain "'Export' of the menu does nothing on /" }
        }

    @Test
    fun `two silent buttons of one name in different menus are not the same button`() =
        runBlocking<Unit> {
            val (outcome) =
                fake("/,/settings") {
                    controlsByUrl["/"] =
                        PageControls(listOf(PageControl("#one", "Overview", inMenu = true), PageControl("#new", "New", inMenu = true)))
                    controlsByUrl["/settings"] =
                        PageControls(listOf(PageControl("#two", "Overview", inMenu = true), PageControl("#team", "Team", inMenu = true)))
                    pressAnswers["#new"] = listOf(PressAnswer("the page changed"))
                    pressAnswers["#team"] = listOf(PressAnswer("the page changed"))
                }
            outcome.fine()
        }

    @Test
    fun `a page that leads to another site is not pressed on`() =
        runBlocking<Unit> {
            val (outcome, session) =
                fake {
                    redirects["/"] = "https://sign-in.example/"
                    controls = PageControls(listOf(PageControl("#one", "Shop now")))
                }
            outcome.fine()
            withClue(outcome.summary) { outcome.summary shouldContain "it leads to another site" }
            session.actions.none { "open a trial" in it } shouldBe true
        }

    @Test
    fun `a page whose script did not come a second time is not judged`() =
        runBlocking<Unit> {
            val (outcome, _) =
                fake { controls = PageControls(listOf(PageControl("#one", "Shop now")), missing = listOf("https://portal.example/app.js")) }
            outcome.fine()
            outcome.judged shouldBe false
        }

    @Test
    fun `only the words themselves keep a button from being pressed, not a longer name that holds one`() =
        runBlocking<Unit> {
            val (outcome, _) =
                fake {
                    controls =
                        PageControls(
                            listOf("Learn more", "More", "Top offers", "EN").mapIndexed {
                                at,
                                it,
                                ->
                                PageControl("#b$at", it, beside = at)
                            },
                        )
                }
            outcome.told(FailureReason.CONTROL_DEAD, "2 problem(s)", "'Learn more'", "'Top offers'", "2 were not pressed", "'More', 'EN'")
        }

    @Test
    fun `a page that opens elsewhere the second time judges no button`() =
        runBlocking<Unit> {
            for (there in listOf("https://portal.example/login", "https://sign-in.example/")) {
                val (outcome, session) =
                    fake {
                        controls = PageControls(listOf(PageControl("#one", "Shop now", beside = 1)))
                        trialLands[3] = there
                    }
                outcome.fine()
                withClue(outcome.summary) { outcome.summary shouldContain "1 could not be judged" }
                // Pressed once, and not on the page it came to.
                session.actions.count { "press #one" in it } shouldBe 1
            }
        }

    @Test
    fun `what may rightly do nothing now is not pressed but counted, and may still stand beside the choice that is made`() =
        runBlocking<Unit> {
            val names = listOf("Today", "Collapse", "Bu gün", "Сегодня", "Astăzi", "All", "Hide details", "Shop now")
            val (outcome, _) =
                fake {
                    controls = PageControls(names.mapIndexed { at, name -> PageControl("#b$at", name, beside = 1) })
                    pressAnswers["#b0"] = listOf(PressAnswer("the page changed"))
                    pressAnswers["#b7"] = listOf(null, null, PressAnswer("the page changed"))
                }
            outcome.fine()
            withClue(outcome.summary) { outcome.summary shouldContain "7 were not pressed, as they may rightly do nothing now" }
        }

    @Test
    fun `a page that cannot live without writing is not judged`() =
        runBlocking<Unit> {
            val outcome = press(ButtonSite(habits = setOf("writes at once", "short"), defects = setOf("button")))
            outcome.fine()
            withClue(outcome.summary) { outcome.summary shouldNotContain "each did something" }
            outcome.judged shouldBe false
        }

    private companion object {
        /** The two pages the tester opens say goodbye twice each. */
        const val TESTERS_OWN = 4
    }
}
