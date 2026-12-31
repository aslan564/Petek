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
import az.petek.browser.domain.ClosedPageException
import az.petek.browser.domain.FormField
import az.petek.browser.domain.PageSnapshot
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.time.Duration.Companion.seconds

/** `form_trials`: a transfer page that takes 10 to 500, asks 2 % and keeps a balance. */
class FormTrialsRunFunctionTest {
    private val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)
    private val browser = fixture.browser
    private var amount = ""
    private var balance = BigDecimal("1000")
    private var said = ""

    /** What the page does by itself while somebody looks at it. */
    private var late: () -> Unit = {}

    private val valid = "valid" to "[id=\"amount\"] = 100"

    init {
        browser.visibleSelectors += SEND
        browser.forms[SEND] = listOf(FormField("#amount", "text", "Amount", optional = false))
        browser.snapshotProvider = {
            late()
            PageSnapshot(browser.url, "", emptyList(), "Transfer\nMinimum 10 AZN\nBalance: ${balance.toPlainString()} AZN\n$said")
        }
    }

    /** The page takes what [takes] says and charges [rate]. */
    private fun site(
        rate: String = "0.02",
        takes: (BigDecimal) -> Boolean = { it >= BigDecimal.TEN && it <= BigDecimal(500) },
    ) {
        browser.onAction = { action ->
            when {
                action.startsWith("navigate") -> {
                    fixture.clock.advance(1.seconds)
                    said = ""
                }

                action.startsWith("fillSelector #amount=") -> {
                    amount = action.substringAfter('=')
                    said = "Fee: ${BigDecimal(amount).multiply(BigDecimal(rate)).toPlainString()}"
                }

                action == "clickSelector $SEND" -> {
                    if (takes(BigDecimal(amount))) {
                        browser.mutated("POST", "/transfers", 201)
                        balance -= BigDecimal(amount)
                        said = "Money sent"
                    } else {
                        said = "Error: wrong amount"
                    }
                }
            }
        }
    }

    private suspend fun run(vararg trials: String): ActionOutcome =
        fixture.run(
            "form_trials",
            mapOf("page" to "/transfer", "submit" to SEND, valid) + trials.mapIndexed { at, trial -> "trial_${at + 1}" to trial },
        )

    @Test
    fun `a site that keeps its own rules passes`() =
        runTest {
            site()

            val outcome =
                run(
                    "refused | [id=\"amount\"] = 9 | rule: Minimum 10 AZN",
                    "accepted | [id=\"amount\"] = 10 | changes: Balance by -10 | rule: Minimum 10 AZN",
                    "typed | [id=\"amount\"] = 300 | shows: 6.00",
                )

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "as 3 trials"
        }

    @Test
    fun `what the trials before found is told when a later one is led to a closed page`() =
        runTest {
            site(takes = { true })
            val pays = browser.onAction
            browser.onAction = { action ->
                if (action == "fillSelector #amount=8") throw ClosedPageException("closed")
                pays(action)
            }

            val outcome =
                run("refused | [id=\"amount\"] = 9 | rule: Minimum 10 AZN", "refused | [id=\"amount\"] = 8 | rule: Minimum 10 AZN")

            outcome.failureReason shouldBe FailureReason.RULE_BROKEN
        }

    @Test
    fun `an amount below the page's own minimum that is taken breaks its rule`() =
        runTest {
            site(takes = { true })

            val outcome = run("refused | [id=\"amount\"] = 9 | rule: Minimum 10 AZN")

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.RULE_BROKEN
            outcome.summary shouldContain "it took '9' in 'Amount' although the page says 'Minimum 10 AZN'"
        }

    @Test
    fun `an allowed amount that is turned down breaks its rule, a wrong number is for a person to look at`() =
        runTest {
            site(rate = "0.05", takes = { it > BigDecimal.TEN })

            val limit = run("accepted | [id=\"amount\"] = 10 | rule: Minimum 10 AZN")
            limit.failureReason shouldBe FailureReason.RULE_BROKEN
            limit.summary shouldContain "it turned down '10' in 'Amount'"

            val fee = run("typed | [id=\"amount\"] = 300 | shows: 6.00", "accepted | [id=\"amount\"] = 20 | changes: Balance by -20.4")
            fee.failureReason shouldBe FailureReason.UNEXPECTED_RESULT
            fee.summary shouldContain "2 problem(s)"
            fee.summary shouldContain "it does not show '6.00'"
            fee.summary shouldContain "instead of changing by -20.4"
        }

    @Test
    fun `a rule that was broken stays told when something covers the form later on`() =
        runTest {
            site(takes = { true })
            val answers = browser.onAction
            browser.onAction = { action ->
                if (action == "fillSelector #amount=300") throw BrowserActionException("failed: <ul> intercepts pointer events")
                answers(action)
            }

            val outcome = run("refused | [id=\"amount\"] = 9 | rule: Minimum 10 AZN", "typed | [id=\"amount\"] = 300 | shows: 6.00")

            outcome.failureReason shouldBe FailureReason.RULE_BROKEN
            outcome.summary shouldContain "Something lay over what is to be pressed 1 time(s)."
        }

    @Test
    fun `nothing is said about what is taken when the valid form is turned down too`() =
        runTest {
            site(takes = { false })

            val outcome = run("accepted | [id=\"amount\"] = 10 | rule: Minimum 10 AZN")

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "could not judge"
        }

    @Test
    fun `a message the page marks as a success is one, in a language nobody listed`() =
        runTest {
            browser.onAction = { action ->
                if (action.startsWith("navigate")) {
                    browser.visibleSelectors.removeIf { "success" in it }
                    said = ""
                }
                if (action == "clickSelector $SEND") {
                    fixture.clock.advance(1.seconds)
                    browser.visibleSelectors += PRAISED
                    said = "Avattu: tili 12"
                }
            }

            val outcome = run("refused | [id=\"amount\"] = 9 | rule: Minimum 10 AZN")

            outcome.failureReason shouldBe FailureReason.RULE_BROKEN
        }

    @Test
    fun `a filter whose usual values change nothing is still tried with others`() =
        runTest {
            var rows = "Rent\nSalary"
            browser.onAction = { action ->
                if (action.startsWith("fillSelector #amount=")) amount = action.substringAfter('=')
                if (action.startsWith("navigate")) said = rows
                if (action == "clickSelector $SEND") {
                    fixture.clock.advance(1.seconds)
                    said = if (amount == "7") "Rent" else rows
                }
            }
            run("accepted | [id=\"amount\"] = 7 | shows: Rent | hides: Salary").summary shouldContain "as 1 trials"

            val outcome = run("accepted | [id=\"amount\"] = 8 | hides: Salary")
            outcome.failureReason shouldBe FailureReason.UNEXPECTED_RESULT
            outcome.summary shouldContain "it still shows 'Salary'"
        }

    @Test
    fun `a form behind a button is opened with it for every trial, and is not judged once the button is gone`() =
        runTest {
            site(takes = { true })
            browser.visibleSelectors += "#pay"
            val args =
                mapOf(
                    "page" to "/transfer press #pay",
                    "submit" to SEND,
                    valid,
                    "trial_1" to "refused | [id=\"amount\"] = 9 | rule: Minimum 10 AZN",
                )

            val outcome = fixture.run("form_trials", args)
            outcome.failureReason shouldBe FailureReason.RULE_BROKEN
            outcome.summary shouldContain "the form on /transfer:"
            browser.actions.count { it == "clickSelector #pay" } shouldBe 3

            browser.visibleSelectors -= "#pay"
            fixture.run("form_trials", args).summary shouldContain "could not judge"
        }

    @Test
    fun `a box a trial leaves unchecked is not ticked, and a site that asks for it passes`() =
        runTest {
            browser.forms[SEND] =
                listOf(
                    FormField("#amount", "text", "Amount", optional = false),
                    FormField("#terms", "checkbox", "I agree", optional = false),
                )
            var ticked = false
            browser.onAction = { action ->
                if (action.startsWith("navigate")) {
                    ticked = false
                    said = ""
                }
                if (action == "clickSelector #terms") ticked = !ticked
                browser.attributes.remove("#terms" to "checked")
                if (ticked) browser.attributes["#terms" to "checked"] = ""
                if (action == "clickSelector $SEND") {
                    fixture.clock.advance(1.seconds)
                    if (ticked) browser.mutated("POST", "/transfers", 201)
                    said = if (ticked) "Money sent" else "Accept the terms first: required"
                }
            }
            val args = mapOf("page" to "/transfer", "submit" to SEND, "valid" to "#amount = 100 | #terms = checked")

            val outcome = fixture.run("form_trials", args + ("trial_1" to "refused | #terms = unchecked"))

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "as 1 trials"
        }

    @Test
    fun `the same words that it is done are an acceptance, whatever else changed on the page`() =
        runTest {
            browser.onAction = { action ->
                if (action.startsWith("fillSelector #amount=")) amount = action.substringAfter('=')
                if (action.startsWith("navigate")) said = "Rent due"
                if (action == "clickSelector $SEND") {
                    fixture.clock.advance(1.seconds)
                    browser.mutated("POST", "/transfers", 201)
                    said = if (amount == "900") "Rent paid\nPayment received" else "Rent partly paid\nPayment received"
                }
            }

            run("refused | [id=\"amount\"] = 900 | rule: Minimum 10 AZN").failureReason shouldBe FailureReason.RULE_BROKEN
        }

    @Test
    fun `one of many boxes of a name is told by its label, and a trial of a field that is not there is not judged`() =
        runTest {
            site()
            browser.forms[SEND] =
                listOf("Hammer", "Saw").mapIndexed {
                    at,
                    label,
                    ->
                    FormField("#box$at", "checkbox", label, optional = true, names = "kind")
                } +
                FormField("#amount", "text", "Amount", optional = false)

            run("typed | role=checkbox[name=\"Saw\"] = checked | hides: Hammer | rule: Minimum 10 AZN")
            browser.actions.filter { "#box" in it } shouldBe listOf("clickSelector #box1")

            // The only field of its kind needs no name.
            run("refused | input[type=\"text\"] = 9 | rule: Minimum 10 AZN").summary shouldContain "as 1 trials"

            val unclear = run("refused | input[name=\"kind\"] = checked | rule: Minimum 10 AZN")
            unclear.status shouldBe ActionStatus.SUCCEEDED
            unclear.summary shouldContain "1 of 1 trials said nothing"
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `an answer that comes late, with or without a word that it is coming, is waited for`() =
        runTest {
            for (meanwhile in listOf("", "Processing…")) {
                var sentAt: Long? = null
                browser.onAction = { action ->
                    if (action.startsWith("navigate")) sentAt = null
                    if (action.startsWith("fillSelector #amount=")) amount = action.substringAfter('=')
                    if (action == "clickSelector $SEND") {
                        fixture.clock.advance(1.seconds)
                        sentAt = currentTime
                    }
                    if (sentAt == null) said = ""
                }
                late = {
                    sentAt?.let { said = if (currentTime - it > 1_500) "Payment received" else meanwhile }
                }

                run("refused | [id=\"amount\"] = 900 | rule: Minimum 10 AZN").failureReason shouldBe FailureReason.RULE_BROKEN
            }
        }

    @Test
    fun `a trial that says nothing this function knows is refused before the site is opened`() =
        runTest {
            run("maybe | [id=\"amount\"] = 10").failureReason shouldBe FailureReason.MISSING_PREREQUISITE
            browser.actions.joinToString() shouldNotContain "navigate"
        }

    @Test
    fun `numbers are read however a site writes them`() {
        fun shows(
            text: String,
            wanted: String,
        ) = SiteNumbers.shows(text, setOf(BigDecimal(wanted)))

        shows("Total: 1.234,50 lei", "1234.50") shouldBe true
        shows("Total: $1,234.50", "1234.5") shouldBe true
        shows("Total: 1 234,5", "1234.50") shouldBe true
        shows("5.000 RON", "5000") shouldBe true
        shows("− 102,50", "102.5") shouldBe true
        shows("Total: 1.234,50 lei", "1234.60") shouldBe false
        SiteNumbers.apart(setOf(BigDecimal("1000")), setOf(BigDecimal("897.5")), BigDecimal("-102.5")) shouldBe true
    }

    @Test
    fun `a number after a name is read alone too`() {
        SiteNumbers.shows("Room 3 200", setOf(BigDecimal("200"))) shouldBe true
        SiteNumbers.shows("Room 3 200", setOf(BigDecimal("3200"))) shouldBe true
        SiteNumbers.shows("Total: 3 200", setOf(BigDecimal("200"))) shouldBe false
        SiteNumbers.of("Room 3 200").single().first() shouldBe BigDecimal("3200")
    }

    private companion object {
        const val SEND = "#send"
        const val PRAISED =
            ".success, .alert-success, .is-success, [class*=\"success-\"], [class*=\"-success\"], [class*=\"_success\"]"
    }
}
