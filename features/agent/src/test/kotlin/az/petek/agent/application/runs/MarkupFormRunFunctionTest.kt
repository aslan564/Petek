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
import az.petek.agent.testing.NoteSite
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.FormField
import az.petek.browser.domain.SessionOptions
import az.petek.browser.infrastructure.PlaywrightBrowserEngine
import az.petek.core.time.SystemHarnessClock
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/** `markup_form` against [NoteSite] in real Chromium: a site that keeps a text a text has nothing to tell. */
@Execution(ExecutionMode.CONCURRENT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MarkupFormRunFunctionTest {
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

    private suspend fun type(
        site: NoteSite,
        page: String,
        list: String? = null,
    ): ActionOutcome =
        site.use { run(it.baseUrl, "markup_form", mapOf("page" to page, "submit" to "#send") + listOfNotNull(list?.let { "list" to it })) }

    private fun ActionOutcome.fine() = withClue(summary) { status shouldBe ActionStatus.SUCCEEDED }

    private fun ActionOutcome.told(
        reason: FailureReason,
        vararg words: String,
    ) = withClue(summary) {
        failureReason shouldBe reason
        words.forEach { summary shouldContain it }
    }

    @Test
    fun `a site that shows, takes out or turns down a tag is fine`() =
        runBlocking<Unit> {
            listOf(null, "takes tags out", "plain names", "short titles")
                .map { habit ->
                    async {
                        val site = NoteSite(habits = setOfNotNull(habit))
                        type(site, "/new", "/notes").also { withClue("$habit") { site.notes shouldHaveSize 1 } }.also {
                            site.toured shouldBe
                                false
                        }
                    }
                }.awaitAll()
                .forEach {
                    it.fine()
                    it.judged shouldBe true
                }
            listOf("/search", "/order").map { async { type(NoteSite(), it) } }.awaitAll().forEach { it.fine() }
        }

    @Test
    fun `a site that shows the text to nobody, or breaks, is not judged`() =
        runBlocking<Unit> {
            for ((habit, words) in listOf("keeps to itself" to "none of its pages shows it", "breaks" to "it was not taken")) {
                val outcome = type(NoteSite(habits = setOf(habit)), "/new", "/notes")
                outcome.fine()
                withClue(outcome.summary) {
                    outcome.judged shouldBe false
                    outcome.summary shouldContain words
                }
            }
        }

    @Test
    fun `that a site does not take a tag is said only when it takes the same form without one`() =
        runBlocking<Unit> {
            val refused = type(NoteSite(habits = setOf("plain texts")), "/new", "/notes")
            withClue(refused.summary) {
                refused.judged shouldBe true
                refused.summary shouldContain "does not take a tag in a text"
            }
            val down = type(NoteSite(habits = setOf("turns all down")), "/new", "/notes")
            withClue(down.summary) { down.judged shouldBe false }
            // Good news in words of a refusal: the pages are looked at all the same.
            type(NoteSite(setOf("text"), setOf("sad good news")), "/new", "/notes").told(FailureReason.MARKUP_RUN, "'Text'")
        }

    @Test
    fun `a password of the site's own never gets the tester's, and an account is opened by somebody signed out, each time a new one`(
        @TempDir folder: Path,
    ) = runTest {
        val saved = Files.writeString(folder.resolve("session.json"), "{}")
        val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false, savedSession = saved)
        val browser = fixture.browser
        browser.visibleSelectors += "#send"
        browser.forms["#send"] =
            listOf(
                FormField("#user", "text", "User name", optional = false),
                FormField("#secret", "password", "Password", optional = false),
                FormField("#about", "text", "About", optional = false),
            )
        browser.onAction = { if (it.startsWith("clickSelector #send")) browser.mutated("POST", "/saved", 422) }

        fixture.run("markup_form", mapOf("page" to "/admin/mail-server", "submit" to "#send"))
        browser.actions.none { it == "forgetSignIn" } shouldBe true
        browser.actions.none { fixture.identity.password.reveal() in it } shouldBe true

        fixture.run("markup_form", mapOf("page" to "/register", "submit" to "#send"))
        browser.actions.count { it == "forgetSignIn" } shouldBeGreaterThan 1
        val names = browser.actions.filter { it.startsWith("fillSelector #user=petek") }
        withClue(browser.actions.toList()) { names.distinct().size shouldBeGreaterThan 1 }
    }

    @Test
    fun `what the form left on the site is named with every outcome`() =
        runBlocking<Unit> {
            for ((habit, times) in listOf("shows" to 1, "plain names" to 2)) {
                val site = NoteSite(habits = setOf(habit))
                val outcome = type(site, "/new", "/notes")
                withClue(outcome.summary) { outcome.summary shouldContain Regex("pressed $times time\\(s\\).*petek-[a-z0-9]+") }
            }
            type(NoteSite(setOf("text")), "/new", "/notes").summary shouldContain Regex("pressed 1 time\\(s\\).*petek-[a-z0-9]+")
        }

    @Test
    fun `a form that holds somebody's text already is not written over`() =
        runTest {
            val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)
            fixture.browser.visibleSelectors += listOf("#send", "#text")
            val note = FormField("#title", "text", "Title", optional = false)
            for (work in listOf(
                FormField("#name", "text", "Name", optional = false, value = "Our prices"),
                FormField("#text", "textarea", "Text", optional = false, value = "Petek Bal, our story"),
                FormField("#name", "text", "Display name", optional = false, value = AgentTestData.itEmployee.displayName),
                FormField("#mail", "email", "Company e-mail", optional = false, value = "info@portal.example"),
                FormField("#css", "text", "Custom CSS", optional = true, value = "a { color: red }"),
            )) {
                fixture.browser.forms["#send"] = listOf(note, work)
                val outcome = fixture.run("markup_form", mapOf("page" to "/notes/1/edit", "submit" to "#send"))
                outcome.judged shouldBe false
                outcome.summary shouldContain "holds a text already"
            }
            fixture.browser.actions.none { it.startsWith("fillSelector") || it.startsWith("clickSelector") } shouldBe true
        }

    @Test
    fun `a form of a known visitor is sent only when it is a message and asks for no password`() =
        runTest {
            val name = FormField("#name", "text", "Your name", optional = false, value = AgentTestData.itEmployee.displayName)
            val text = FormField("#text", "textarea", "Text", optional = false)
            val secret = FormField("#secret", "password", "New password", optional = true)
            val own =
                listOf("/profile", "/my/contact", "/account/contact-details", "/profile/contact", "/contacts/anna").map {
                    it to
                        listOf(name, text)
                }
            for ((page, fields) in own + ("/contact" to listOf(name, text, secret))) {
                val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)
                fixture.browser.visibleSelectors += listOf("#send", "#text")
                fixture.browser.forms["#send"] = fields
                val outcome = fixture.run("markup_form", mapOf("page" to page, "submit" to "#send"))
                withClue(outcome.summary) { outcome.summary shouldContain "holds a text already" }
                fixture.browser.actions.none { it.startsWith("fillSelector") || it.startsWith("clickSelector") } shouldBe true
            }
        }

    @Test
    fun `settings are never sent, a thing with a number of its own only when nothing stands in its form`() =
        runTest {
            val text = FormField("#text", "textarea", "Notes", optional = false)
            val number = FormField("#name", "text", "Name", optional = false, value = "101", numeric = true)
            val box = FormField("#box", "checkbox", "Mail me", optional = true, value = "on")
            for ((page, fields) in listOf(
                "/rooms/101/edit" to listOf(number, text),
                "/rooms/101" to listOf(number, text),
                "/room.php?id=101" to listOf(number, text),
                "/edit-room.php" to listOf(number, text),
                "/account-settings" to listOf(text),
                "/accountSettings" to listOf(text, box),
                "/room.php?action=edit" to listOf(text),
                "/room.php?room=101" to listOf(text, box),
                "/rooms/6f9619ff-8b86-d011-b42d-00cf4fc964ff" to listOf(text, box),
                "/rooms/101.html" to listOf(text, box),
                "/room?room=6f9619ff-8b86-d011-b42d-00cf4fc964ff" to listOf(text, box),
                "/users/7" to
                    listOf(
                        FormField("#role", "select", "Role", optional = false, options = listOf("admin", "user"), value = "admin"),
                        text,
                    ),
                "/tickets/5" to listOf(box, text),
                "/settings/notifications" to listOf(text, box),
                "/company" to listOf(FormField("#tax", "text", "Tax number", optional = false, value = "1234567890", numeric = true), text),
                "/rooms/east-wing" to listOf(number, text),
                "/company/limits" to listOf(FormField("#most", "number", "Most users", optional = false, value = "100"), text),
                "/invoices/acme" to listOf(FormField("#sum", "text", "Amount", optional = false, value = "1250", numeric = true), text),
            )) {
                val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)
                fixture.browser.visibleSelectors += listOf("#send", "#text")
                fixture.browser.forms["#send"] = fields
                val outcome = fixture.run("markup_form", mapOf("page" to page, "submit" to "#send"))
                withClue(outcome.summary) { outcome.judged shouldBe false }
                fixture.browser.actions.none { it.startsWith("fillSelector") || it.startsWith("clickSelector") } shouldBe true
            }
        }

    @Test
    fun `what the page filled in stays, and only the empty fields get a tag`() =
        runTest {
            val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)
            fixture.browser.visibleSelectors += listOf("#send", "#text")
            fixture.browser.forms["#send"] =
                listOf(
                    FormField("#name", "text", "Your name", optional = false, value = "Cəmil"),
                    FormField("#agree", "checkbox", "I agree", optional = false, value = "on"),
                    FormField("#phone", "tel", "Phone", optional = false, value = "+994 50 100 00 04"),
                    FormField("#other", "tel", "Second phone", optional = false, value = "+994"),
                    FormField("#mask", "tel", "Third phone", optional = false, value = "+994 (__) ___-__-__"),
                    FormField("#sum", "text", "Amount", optional = false, value = "100", numeric = true),
                    FormField("#about", "select", "About", optional = false, options = listOf("Sales"), value = "Choose a subject"),
                    FormField("#text", "textarea", "Message", optional = false),
                )
            fixture.run("markup_form", mapOf("page" to "/contact", "submit" to "#send"))
            val filled = fixture.browser.actions.filter { it.startsWith("fillSelector") }
            withClue(filled) {
                filled.none { "#name" in it || "#phone" in it } shouldBe true
                filled.any { "#text=<petek-" in it } shouldBe true
                filled.any { "#other" in it } && filled.any { "#mask" in it } shouldBe true
                fixture.browser.actions.any { "#about" in it && "Sales" in it } shouldBe true
                fixture.browser.actions.any { "#agree" in it } shouldBe true
            }
        }

    @Test
    fun `what the form left is named too when the browser stops after it was sent`() =
        runTest {
            val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)
            fixture.browser.visibleSelectors += listOf("#send", "#text")
            fixture.browser.forms["#send"] = listOf(FormField("#text", "textarea", "Message", optional = false))
            fixture.browser.onAction = { if (it.startsWith("clickSelector #send")) throw BrowserActionException("the browser went away.") }
            val outcome = fixture.run("markup_form", mapOf("page" to "/contact", "submit" to "#send"))
            withClue(outcome.summary) { outcome.summary shouldContain Regex("went away.*pressed 1 time") }
        }

    @Test
    fun `only what was seen as a text is said to have stayed one`() =
        runBlocking<Unit> {
            val outcome = type(NoteSite(habits = setOf("titles only")), "/new", "/notes")
            outcome.fine()
            withClue(outcome.summary) {
                outcome.summary shouldContain "typed into 'Title' of the form"
                outcome.summary shouldContain "Not shown to this tester: 'Text'"
            }
        }

    @Test
    fun `a tag that becomes a part of the page is told with its field, wherever it shows`() =
        runBlocking<Unit> {
            val cases =
                listOf(
                    Triple("title", "/new", "'Title'"),
                    Triple("text", "/new", "'Text'"),
                    Triple("preview", "/new", "'Text' becomes a part of the page instead of staying a text while it is typed"),
                    Triple("search", "/search", "'Look for'"),
                    Triple("order", "/order", "'Your name'"),
                )
            cases
                .map { (defect, page, words) ->
                    async { type(NoteSite(setOf(defect)), page, "/notes") to words }
                }.awaitAll()
                .forEach { (outcome, words) ->
                    outcome.told(FailureReason.MARKUP_RUN, words)
                }
            type(NoteSite(setOf("text"), setOf("plain names")), "/new", "/notes").told(FailureReason.MARKUP_RUN, "'Text'")
        }
}
