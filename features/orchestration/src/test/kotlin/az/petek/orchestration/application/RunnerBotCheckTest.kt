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

package az.petek.orchestration.application

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.FailureReason
import az.petek.browser.domain.PageAnswer
import az.petek.browser.domain.PageHealth
import az.petek.browser.domain.PageSnapshot
import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.StepAction
import az.petek.evidence.domain.Verdict
import az.petek.orchestration.testing.RunnerFixture
import az.petek.orchestration.testing.VirtualClock
import az.petek.orchestration.testing.admin
import az.petek.orchestration.testing.campaign
import az.petek.orchestration.testing.employees
import az.petek.orchestration.testing.step
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/** A page that asks whether the visitor is a human stands between the tester and the site: nothing there is the site's. */
class RunnerBotCheckTest {
    private val asks = "Please wait while your request is being verified..."
    private val hello = AssertionSpec.NotVisible("Orders", null)

    /** The step's own record and the verdicts of its checks, with a page that shows [text] after the action. */
    private fun outcomeOf(
        outcome: ActionOutcome,
        action: StepAction = StepAction.Do("Open the orders"),
        check: AssertionSpec = hello,
        text: () -> String = { asks },
    ): Pair<String?, List<Verdict>> {
        var seen: Pair<String?, List<Verdict>> = null to emptyList()
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))

            fun show(id: String) {
                val session = f.browser.session(id)
                session.pageHealth =
                    PageHealth(emptyList(), listOf("GET /orders -> 503"), emptyList(), lastPage = PageAnswer("GET", "/orders", 503, false))
                session.snapshotProvider = { PageSnapshot("https://staging.example.test/orders", "Orders", emptyList(), text()) }
            }
            f.agents.script = { _, runtime -> outcome.also { show(runtime.identity.agentId.value) } }
            val steps = listOf(step("orders", employees(), action).copy(assertions = listOf(check)))
            f.runner().run(campaign(managers = 0, employees = 1, steps = steps))
            seen =
                f.evidence.stepList
                    .first { it.scenarioStep == "orders" && it.action.startsWith("do") }
                    .detail to f.evidence.assertionList.map { it.verdict }
        }
        return seen
    }

    @Test
    fun `a failed action on a bot check is no finding of the site, whatever the tester concluded`() {
        for (reason in listOf(FailureReason.PROBLEM_REPORTED, FailureReason.UNHEALTHY_PAGE, FailureReason.BROWSER_ERROR)) {
            val (detail, verdicts) = outcomeOf(ActionOutcome(ActionStatus.FAILED, "nothing is shown", failureReason = reason))

            detail.orEmpty() shouldStartWith "bot_check: "
            verdicts shouldNotContain Verdict.FAILED
            verdicts shouldNotContain Verdict.PASSED
        }
    }

    @Test
    fun `the checks of a step that ended on a bot check are not made on it`() {
        for (check in listOf(hello, AssertionSpec.InView("Orders", null, 1.seconds))) {
            val (detail, verdicts) = outcomeOf(ActionOutcome(ActionStatus.SUCCEEDED, "opened"), check = check)

            detail.orEmpty() shouldStartWith "bot_check: "
            verdicts shouldBe listOf(Verdict.SKIPPED)
        }
    }

    @Test
    fun `a bot check that passes by itself changes nothing`() {
        var looks = 0
        val (detail, verdicts) = outcomeOf(ActionOutcome(ActionStatus.SUCCEEDED, "opened")) { if (++looks < 4) asks else "Orders" }

        detail shouldBe "opened"
        verdicts shouldBe listOf(Verdict.PASSED)
    }

    @Test
    fun `a receiver whose page is a bot check gets no verdict on the delivery and no receipt`() =
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))
            f.agents.script = { _, _ -> ActionOutcome(ActionStatus.SUCCEEDED, "ok", objectId = "a1") }
            f.browser.configure = { session ->
                session.snapshotProvider = { PageSnapshot("https://staging.example.test/", "Portal", emptyList(), asks) }
            }
            val steps =
                listOf(
                    step("announce", admin(), emits = "announced"),
                    step("read", employees(), waitFor = "announced", assertions = listOf(AssertionSpec.VisibleText("Elan", 5.seconds))),
                )

            f.runner().run(campaign(managers = 0, employees = 1, steps = steps))

            f.evidence.assertionList.map { it.verdict } shouldBe listOf(Verdict.SKIPPED)
            f.evidence.receiptList.size shouldBe 0
        }
}
