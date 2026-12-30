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
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.FormField
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.PageSnapshot
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/** `form_trials` on sites that send no request and never say "done": what the valid form left is what a bad one must not leave. */
class FormTrialsTraceTest {
    private val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)
    private val browser = fixture.browser
    private val typed = mutableMapOf<String, String>()
    private var rules = "Quote\nAge must be 18 to 99"
    private var said = ""
    private var fields = listOf("Age", "City")
    private var opened = 0

    init {
        browser.visibleSelectors += SEND
        browser.forms[SEND] =
            listOf(FormField("#age", "text", "Age", optional = false), FormField("#city", "text", "City", optional = false))
        browser.snapshotProvider = {
            val shown = fields.mapIndexed { at, name -> PageElement(at, "textbox", name, "input", null, null, true) }
            PageSnapshot(browser.url, "", shown, "$rules\n$said")
        }
    }

    /** The page answers a sent form with [answer], by the age that stands in it. */
    private fun site(answer: (String) -> Unit) {
        browser.onAction = { action ->
            when {
                action.startsWith("navigate") -> {
                    fixture.clock.advance(1.seconds)
                    opened++
                    said = ""
                    typed.clear()
                    fields = listOf("Age", "City")
                }

                action.startsWith("fillSelector #") -> {
                    typed[action.substringAfter(' ').substringBefore('=')] = action.substringAfter('=')
                }

                action == "clickSelector $SEND" -> {
                    answer(typed["#age"].orEmpty())
                }
            }
        }
    }

    private suspend fun run(
        vararg trials: String,
        valid: String = "#age = 40 | #city = Bakı",
    ): ActionOutcome =
        fixture.run(
            "form_trials",
            mapOf("page" to "/quote", "submit" to SEND, "valid" to valid) + trials.mapIndexed { at, trial -> "trial_${at + 1}" to trial },
        )

    private val young = "refused | #age = 17 | rule: Age must be 18 to 99"

    @Test
    fun `a bad value that gets the same result as the valid one was taken`() =
        runTest {
            site { age -> said = if (age.isEmpty()) "Enter an age: required" else "Premium for a $age-year-old" }

            val outcome = run(young, "refused | #age = -5")

            outcome.failureReason shouldBe FailureReason.RULE_BROKEN
            outcome.summary shouldContain "2 problem(s)"
            outcome.summary shouldContain "it took '17' in 'Age' although the page says"
        }

    @Test
    fun `a bad value that gets no result, or a refusal, was refused`() =
        runTest {
            site { age ->
                val years = age.toIntOrNull() ?: 0
                said =
                    if (years >= 18) {
                        "Premium for a $age-year-old"
                    } else if (years > 0) {
                        ""
                    } else {
                        "Error: wrong age"
                    }
            }

            val outcome = run(young, "refused | #age = -5", "accepted | #age = 18 | rule: Age must be 18 to 99")

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "as 3 trials"
        }

    @Test
    fun `what was wrong stays told when the empty form that tells answers apart is covered`() =
        runTest {
            site { age ->
                if (age.isEmpty()) throw BrowserActionException("failed: <div> intercepts pointer events")
                said = "Premium for a $age-year-old"
            }

            val outcome = run("typed | #age = 41 | shows: 77.00", young)

            outcome.failureReason shouldBe FailureReason.UNEXPECTED_RESULT
            outcome.summary shouldContain "it does not show '77.00'"
            outcome.summary shouldContain "Something lay over"
        }

    @Test
    fun `an allowed value that gets no result was turned down`() =
        runTest {
            site { age -> said = if ((age.toIntOrNull() ?: 0) > 18) "Premium for a $age-year-old" else "" }

            val outcome = run("accepted | #age = 18 | rule: Age must be 18 to 99")

            outcome.failureReason shouldBe FailureReason.RULE_BROKEN
            outcome.summary shouldContain "it turned down '18' in 'Age'"
        }

    @Test
    fun `a page that says the same to every form is not judged`() =
        runTest {
            for (words in listOf("Vielen Dank", "Please check the form", "Vi tittar", "")) {
                site { said = words }

                val outcome = run(young)

                outcome.status shouldBe ActionStatus.SUCCEEDED
                outcome.summary shouldContain "could not judge"
            }
        }

    @Test
    fun `a request to check the form is no result, even when an empty form gets another answer`() =
        runTest {
            site { age -> said = if (age.isEmpty()) "Error: empty" else "Please check the form" }

            run(young).summary shouldContain "could not judge"
        }

    @Test
    fun `a message for a form the browser itself keeps back empty proves nothing when it names no value`() =
        runTest {
            val wrong = "input:invalid, select:invalid, textarea:invalid"
            site { age ->
                browser.visibleSelectors -= wrong
                if (age.isEmpty()) browser.visibleSelectors += wrong else said = "Vi tittar"
            }
            browser.forms[SEND] = browser.forms.getValue(SEND).map { it.copy(value = "") }

            run(young).summary shouldContain "could not judge"
        }

    @Test
    fun `what a page changes by itself is no answer to the form`() =
        runTest {
            var looks = 0
            val plain = browser.snapshotProvider
            browser.snapshotProvider = {
                looks++
                val news = if (looks % 2 == 0) "Gold rises" else "Silver falls"
                plain().let { it.copy(visibleText = "${it.visibleText}\n$news\nPrice $looks.5") }
            }
            site { }

            val outcome = run(young)

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "could not judge"
        }

    @Test
    fun `the next step is an answer, whatever its own fields require`() =
        runTest {
            fun next() {
                browser.url = "https://site.test/quote/account"
                fields = listOf("Password")
                said = "Password: required, 8 characters"
            }
            site { next() }
            val taken = run(young)
            taken.failureReason shouldBe FailureReason.RULE_BROKEN
            taken.summary shouldContain "it took '17'"

            site { age -> if ((age.toIntOrNull() ?: 0) >= 18) next() else said = "För ung" }
            run(young).summary shouldContain "as 1 trials"
        }

    @Test
    fun `a page that only turns the visitor away, or shows the form again elsewhere, is no next step`() =
        runTest {
            site {
                browser.url = "https://site.test/login"
                fields = listOf("Password")
                said = "Sign in: required"
            }
            run(young).summary shouldContain "could not judge"

            site {
                browser.url = "https://site.test/quote/check"
                said = "Something is missing"
            }
            run(young).summary shouldContain "could not judge"
        }

    @Test
    fun `a new row counts although the page showed one like it before`() =
        runTest {
            rules = "Age must be 18 to 99\nDriver 30"
            site { age -> said = if (age.isEmpty()) "" else "Driver $age" }

            run(young).failureReason shouldBe FailureReason.RULE_BROKEN
        }

    @Test
    fun `a text that always stood on the page says nothing about the result`() =
        runTest {
            rules = "Age must be 18 to 99\nBase for drivers under 25: $1,100"
            site { said = "Vi tittar" }

            val outcome = run("accepted | #age = 20 | shows: 1100 | rule: Base for drivers under 25")

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "could not judge"
        }

    @Test
    fun `another number where the results come up is told, one the trial expects too is not`() =
        runTest {
            rules = "Age must be 18 to 99\nBase for drivers under 25: $1,100"
            site { said = "Annual premium\n$700.00" }
            val adult = "accepted | #age = 40 | shows: 700 | rule: Age must be 18 to 99"

            val outcome = run(adult, "accepted | #age = 20 | shows: 1100 | rule: Base for drivers under 25")

            outcome.failureReason shouldBe FailureReason.UNEXPECTED_RESULT
            outcome.summary shouldContain "1 problem(s)"
            outcome.summary shouldContain "it shows '700.00' in '$700.00' instead of '1100'"

            run(adult, "accepted | #age = 20 | shows: 1100 | shows: 700 | rule: Base for drivers under 25").status shouldBe
                ActionStatus.SUCCEEDED
        }

    @Test
    fun `a number that must be gone is read however the site writes it, and never found inside another one`() =
        runTest {
            site { said = "Total: 1.250,00 lei\nRow 15" }

            val left = run("accepted | #age = 40 | hides: 1250")
            left.failureReason shouldBe FailureReason.UNEXPECTED_RESULT
            left.summary shouldContain "it still shows '1250'"

            run("accepted | #age = 40 | hides: 5 | hides: Row 1500").status shouldBe ActionStatus.SUCCEEDED
        }

    @Test
    fun `blank values are typed as the draft wrote them`() =
        runTest {
            site { said = "Message received" }

            run("refused | #city = \"   \" | #age = \" 7\"", "refused | #city = ", "refused | #city = \"Bakı")

            browser.actions.filter { it.startsWith("fillSelector #city=") } shouldBe
                listOf("Bakı", "   ", "", "\"Bakı").map { "fillSelector #city=$it" }
            browser.actions.contains("fillSelector #age= 7") shouldBe true
        }

    @Test
    fun `an address kept free for examples reaches nobody, so its trial is made`() =
        runTest {
            browser.forms[SEND] = listOf(FormField("#mail", "email", "Confirm e-mail", optional = false))
            site { said = "Welcome in" }

            val outcome =
                run(
                    "refused | #mail = other.name@example.com",
                    "accepted | #mail = mary@example.com.evil.net",
                    valid = "#mail = {self.email}",
                )

            browser.actions.contains("fillSelector #mail=other.name@example.com") shouldBe true
            browser.actions.none { "evil.net" in it } shouldBe true
            outcome.summary shouldContain "1 trials were left out"
        }

    @Test
    fun `nobody outside the test team is written to, a malformed address is still tried`() =
        runTest {
            browser.forms[SEND] =
                listOf(FormField("#mail", "email", "E-mail", optional = false), FormField("#age", "text", "Age", optional = false))
            site { said = if ("@" in typed["#mail"].orEmpty()) "Welcome in" else "Error" }

            val outcome =
                run(
                    "refused | #mail = abc@",
                    "refused | #mail = a@b",
                    "accepted | #mail = mary@people.net",
                    "accepted | #age = +994 50 123 45 67",
                    valid = "#mail = john@people.net | #age = 40",
                )

            browser.actions
                .filter { "fillSelector #mail=" in it }
                .map { it.substringAfter('=') }
                .toSet() shouldBe
                setOf(AgentTestData.itEmployee.email, "abc@", "a@b", "")
            browser.actions.none { "+994 50 123 45 67" in it } shouldBe true
            outcome.summary shouldContain "2 trials were left out"
            outcome.summary shouldContain "'mary@people.net'"
        }

    @Test
    fun `a signed-in tester is not signed out by a form that adds an account`() =
        runTest {
            browser.forms[SEND] =
                listOf(
                    FormField("#mail", "email", "E-mail", optional = false),
                    FormField("#pass", "password", "Password", optional = false),
                )
            site { said = "" }
            run("refused | #pass = 1", valid = "#pass = 12345678")
            browser.actions.contains("forgetSignIn") shouldBe true

            browser.actions.clear()
            rules = "Users\nLog out"
            run("refused | #pass = 1", valid = "#pass = 12345678")
            browser.actions.contains("forgetSignIn") shouldBe false
        }

    @Test
    fun `a clear answer of the valid form is no wider than before`() =
        runTest {
            site { age ->
                browser.mutated("POST", "/quotes", if (age == "40") 201 else 422)
                said = "Vi tittar"
            }

            run(young).summary shouldNotContain "problem"
        }

    private companion object {
        const val SEND = "#send"
    }
}
