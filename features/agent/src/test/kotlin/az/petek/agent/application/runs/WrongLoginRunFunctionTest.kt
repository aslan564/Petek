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
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.FormField
import az.petek.browser.domain.PageSnapshot
import az.petek.core.model.RegistrationMode
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/** `wrong_login`: a sign-in that lets anybody in (2026-12-29). */
class WrongLoginRunFunctionTest {
    private val mail = FormField("#mail", "email", "E-mail", optional = false)
    private val password = FormField("#password", "password", "Password", optional = false)
    private val typed = HashMap<String, String>()
    private var shown = "Sign in"
    private lateinit var fixture: RunFunctionFixture

    /** A sign-in page whose site answers a sent form with [answer]: the page's text then, or null when nothing changes. */
    private suspend fun run(
        gate: RegistrationMode = RegistrationMode.GUEST,
        fields: List<FormField> = listOf(mail, password),
        heldBack: Boolean = false,
        answer: (address: String, password: String) -> String?,
    ): ActionOutcome {
        fixture = RunFunctionFixture(AgentTestData.itEmployee.copy(registration = gate), contractSite = false)
        val browser = fixture.browser
        var inside = false

        fun form(open: Boolean) =
            listOf(SEND, "#password").forEach {
                if (open) {
                    browser.visibleSelectors += it
                } else {
                    browser.visibleSelectors -=
                        it
                }
            }
        browser.forms[SEND] = fields
        if (heldBack) browser.attributes[SEND to "disabled"] = ""
        browser.snapshotProvider = { PageSnapshot(browser.url, "", emptyList(), shown) }
        browser.onAction = { action ->
            when {
                action == "forgetSignIn" -> {
                    inside = false
                }

                action.startsWith("navigate") -> {
                    fixture.clock.advance(1.seconds)
                    typed.clear()
                    shown = "Sign in"
                    form(open = !inside)
                }

                action.startsWith("fillSelector ") -> {
                    typed[action.substringAfter('#').substringBefore('=')] = action.substringAfter('=')
                }

                action == "clickSelector $SEND" -> {
                    answer(typed["mail"].orEmpty(), typed["password"].orEmpty())?.let {
                        shown = it
                        inside = "Sign out" in it
                        form(open = false)
                    }
                }
            }
        }
        return fixture.run("wrong_login", mapOf("page" to "/login", "submit" to SEND))
    }

    @Test
    fun `a site that lets in somebody who typed nothing or a wrong password is told for both`() =
        runTest {
            val outcome = run { _, _ -> "My accounts\nSign out" }

            outcome.failureReason shouldBe FailureReason.WRONG_LOGIN_ACCEPTED
            outcome.summary shouldContain "/login signed the tester in with nothing typed"
            outcome.summary shouldContain "Also: /login signed the tester in with a wrong password for 'petek-nobody@example.com'"
        }

    @Test
    fun `a tester with an account types its own address, so a site that checks only the address is told`() =
        runTest {
            val known = AgentTestData.itEmployee.email

            val outcome = run(RegistrationMode.LOGIN) { address, _ -> if (address == known) "Welcome\nSign out" else null }

            outcome.failureReason shouldBe FailureReason.WRONG_LOGIN_ACCEPTED
            outcome.summary shouldContain "with a wrong password for '$known'"
        }

    @Test
    fun `a sign-in page that stays or says what was wrong let nobody in`() =
        runTest {
            run { _, _ -> null }.let {
                it.status shouldBe ActionStatus.SUCCEEDED
                it.summary shouldContain "let nobody in with nothing typed or a wrong password"
            }
            run { _, _ -> "E-mail or password is incorrect" }.status shouldBe ActionStatus.SUCCEEDED
        }

    @Test
    fun `a button the page holds back is not waited for, and lets nobody in`() =
        runTest {
            val outcome = run(heldBack = true) { _, _ -> "Welcome\nSign out" }

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "let nobody in"
            fixture.browser.actions.none { it == "clickSelector $SEND" } shouldBe true
        }

    @Test
    fun `a form that goes away without a word, or without a password, is not judged`() =
        runTest {
            run { _, _ -> "Hello" }.summary shouldContain "could not judge the sign-in: with nothing typed the form went away"
            run(fields = listOf(mail)) { _, _ -> null }.summary shouldContain "asks for no password"
        }

    @Test
    fun `a button that stays disabled for empty and wrong data is the site refusing it, told at once`() =
        runTest {
            fixture = RunFunctionFixture(AgentTestData.itEmployee.copy(registration = RegistrationMode.GUEST), contractSite = false)
            fixture.browser.forms[SEND] = listOf(mail, password)
            fixture.browser.visibleSelectors += listOf(SEND, "#password")
            fixture.browser.attributes[SEND to "disabled"] = ""
            // A browser waits its whole time for a disabled button and gives up.
            fixture.browser.failOn = { it == "clickSelector $SEND" }

            val outcome = fixture.run("wrong_login", mapOf("page" to "/login", "submit" to SEND))

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.judged shouldBe true
            outcome.summary shouldContain "let nobody in with nothing typed or a wrong password"
        }

    @Test
    fun `a tester whose check broke is signed in again all the same, and the broken check is no verdict`() =
        runTest {
            fixture = RunFunctionFixture(AgentTestData.itEmployee)
            fixture.site.existingAccount(AgentTestData.itEmployee)
            fixture.run("login")
            val send = AgentTestData.sel("login.submit")
            fixture.browser.forms[send] = listOf(mail, password)
            var clicks = 0
            fixture.browser.failOn = { it == "clickSelector $send" && ++clicks == 1 }

            val outcome = fixture.run("wrong_login", mapOf("page" to "/login", "submit" to send))

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.judged shouldBe false
            fixture.site.signedIn?.email shouldBe AgentTestData.itEmployee.email.lowercase()
        }

    private companion object {
        const val SEND = "#send"
    }
}
