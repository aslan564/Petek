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
import az.petek.browser.domain.PageAnswer
import az.petek.browser.domain.PageHealth
import az.petek.browser.domain.PageSnapshot
import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.Flow
import az.petek.campaign.domain.FlowStep
import az.petek.campaign.domain.StepAction
import az.petek.evidence.domain.PAGE_ERRORS_ACTION
import az.petek.evidence.domain.StepStatus
import az.petek.orchestration.testing.RunnerFixture
import az.petek.orchestration.testing.VirtualClock
import az.petek.orchestration.testing.campaign
import az.petek.orchestration.testing.employees
import az.petek.orchestration.testing.step
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/** What the page itself reported while an action passed is kept, and fails nothing. */
class RunnerPageErrorsTest {
    private fun errorsOf(
        action: StepAction,
        text: String = "",
        console: List<String> = emptyList(),
        requests: List<String> = emptyList(),
        status: ActionStatus = ActionStatus.SUCCEEDED,
        lastPage: PageAnswer? = null,
        told: List<String> = emptyList(),
    ): List<Pair<StepStatus, String?>> {
        var found = emptyList<Pair<StepStatus, String?>>()
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))
            f.agents.script = { _, runtime ->
                val session = f.browser.session(runtime.identity.agentId.value)
                session.pageHealth = PageHealth(console, requests, emptyList(), lastPage = lastPage)
                session.snapshotProvider = { PageSnapshot("https://staging.example.test/cart", "Cart", emptyList(), text) }
                ActionOutcome(status, "done", pageErrors = told)
            }
            val base = campaign(managers = 0, employees = 1, steps = listOf(step("buy", employees(), action)))
            val flows = mapOf("buy" to Flow(listOf(FlowStep.Goto("/cart"))), "refused" to Flow(listOf(FlowStep.Goto("/error"))))
            f.runner().run(base.copy(target = base.target.copy(flows = flows)))
            found = f.system(PAGE_ERRORS_ACTION).map { it.status to it.detail }
        }
        return found
    }

    private val thrown = listOf("Failed to load resource", "uncaught: TypeError: x is undefined\n  at a.js:1")

    @Test
    fun `an uncaught error of the page is kept for a do step and for a flow`() {
        for (action in listOf(StepAction.Do("Order tea"), StepAction.Run("buy"))) {
            errorsOf(action, console = thrown) shouldBe
                listOf(StepStatus.SKIPPED to "the page's own code failed: TypeError: x is undefined")
        }
    }

    @Test
    fun `a server error during an action that passed is kept, a refusal and a request the browser gave up are not`() {
        val requests = listOf("GET /api/cart -> 500", "GET /api/cart -> 500", "POST /api/order -> 422", "GET /old -> net::ERR_ABORTED")
        for (action in listOf(StepAction.Do("Order tea"), StepAction.Run("buy"))) {
            errorsOf(action, requests = requests) shouldBe listOf(StepStatus.SKIPPED to "the site answered GET /api/cart -> 500")
        }
    }

    @Test
    fun `a page that opened with 403 in words is told with its address, unless the step speaks of an error`() {
        val forbidden = PageAnswer("GET", "/billing", 403, byAddress = false)
        val words = "Bu səhifə sizə bağlıdır"
        for (action in listOf(StepAction.Do("Open the bill"), StepAction.Run("buy"))) {
            errorsOf(action, text = words, lastPage = forbidden) shouldBe
                listOf(StepStatus.SKIPPED to "the page GET /billing answered 403")
        }
        errorsOf(StepAction.Do("Open the bill"), lastPage = forbidden.copy(status = 200)).shouldBeEmpty()
        errorsOf(StepAction.Do("Open the bill, an error page must come"), lastPage = forbidden).shouldBeEmpty()
        errorsOf(StepAction.Do("Open the bill, the site must answer 403"), lastPage = forbidden).shouldBeEmpty()
        val blank = listOf("the page /billing is blank; failed: GET /billing answered 403")
        errorsOf(StepAction.Do("Open the bill"), lastPage = forbidden, told = blank) shouldBe listOf(StepStatus.SKIPPED to blank.single())
    }

    @Test
    fun `files of earlier steps are taken in before a step that checks a download begins`() =
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))
            val before = mutableListOf<Int>()
            f.agents.script = { _, runtime ->
                before +=
                    f.browser
                        .session(runtime.identity.agentId.value)
                        .downloadsAsked.size
                ActionOutcome(ActionStatus.SUCCEEDED, "done")
            }
            val file = AssertionSpec.Download(nameMatches = null, minBytes = 1, within = 1.seconds)
            val steps =
                listOf(
                    step("open", employees(), StepAction.Do("Open")),
                    step("export", employees(), StepAction.Do("Export"), assertions = listOf(file)),
                )

            f.runner().run(campaign(managers = 0, employees = 1, steps = steps))

            before shouldBe listOf(0, 1)
        }

    @Test
    fun `an error text beside the success a flow waited for is kept`() {
        errorsOf(StepAction.Run("buy"), text = "Order taken\nXəta: ödəniş alınmadı\nErrors") shouldBe
            listOf(StepStatus.SKIPPED to "the page shows \"Xəta: ödəniş alınmadı\"")
    }

    @Test
    fun `an error the scenario is about, a failed action and a built-in function leave nothing`() {
        errorsOf(StepAction.Run("refused"), text = "Error: wrong password").shouldBeEmpty()
        errorsOf(StepAction.Do("Order tea"), console = thrown, status = ActionStatus.FAILED).shouldBeEmpty()
        errorsOf(StepAction.Run("site_health"), console = thrown).shouldBeEmpty()
    }
}
