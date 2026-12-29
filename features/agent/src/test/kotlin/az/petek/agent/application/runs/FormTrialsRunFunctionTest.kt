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
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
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

    private val valid = "valid" to "[id=\"amount\"] = 100"

    init {
        browser.visibleSelectors += SEND
        browser.forms[SEND] = listOf(FormField("#amount", "text", "Amount", optional = false))
        browser.snapshotProvider = {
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
    fun `nothing is said about what is taken when the valid form is turned down too`() =
        runTest {
            site(takes = { false })

            val outcome = run("accepted | [id=\"amount\"] = 10 | rule: Minimum 10 AZN")

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "could not judge"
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

    private companion object {
        const val SEND = "#send"
    }
}
