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
import az.petek.orchestration.testing.RunnerFixture
import az.petek.orchestration.testing.VirtualClock
import az.petek.orchestration.testing.campaign
import az.petek.orchestration.testing.employees
import az.petek.orchestration.testing.step
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** An action that stopped on a page the site answered with an error is on the site, and says what was answered. */
class RunnerErrorPageTest {
    private fun detailOf(
        page: PageAnswer?,
        requests: List<String> = emptyList(),
        text: String = "",
        outcome: ActionOutcome = ActionOutcome(ActionStatus.FAILED, "nothing is shown", failureReason = FailureReason.PROBLEM_REPORTED),
        checks: List<AssertionSpec> = emptyList(),
    ): String? {
        var detail: String? = null
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))
            f.agents.script = { _, runtime ->
                val session = f.browser.session(runtime.identity.agentId.value)
                session.pageHealth = PageHealth(emptyList(), requests, emptyList(), lastPage = page)
                session.snapshotProvider = { PageSnapshot("https://staging.example.test/password", "", emptyList(), text) }
                outcome
            }
            val step = step("password", employees(), StepAction.Do("Set the password")).copy(assertions = checks)
            f.runner().run(campaign(managers = 0, employees = 1, steps = listOf(step)))
            detail =
                f.evidence.stepList
                    .first { it.scenarioStep == "password" && it.action.startsWith("do") }
                    .detail
        }
        return detail
    }

    private val blank403 = PageAnswer("POST", "/password", 403, byAddress = false)

    @Test
    fun `an empty page after a form is the site's, with its status and address`() {
        detailOf(blank403, listOf("POST /password -> 403", "GET /api/me -> 500")) shouldBe
            "error_page: The page POST /password answered 403. nothing is shown Meanwhile: GET /api/me -> 500"
    }

    @Test
    fun `the page a tester recorded as blank is told once`() {
        val blank = "the page /password is blank; failed: POST /password answered 403"
        val outcome = ActionOutcome(ActionStatus.FAILED, "nothing is shown", failureReason = FailureReason.PROBLEM_REPORTED)

        detailOf(blank403, outcome = outcome.copy(pageErrors = listOf(blank))) shouldBe
            "error_page: The page POST /password answered 403. nothing is shown"
        detailOf(null, outcome = outcome.copy(pageErrors = listOf(blank))) shouldBe "problem_reported: nothing is shown Meanwhile: $blank"
    }

    @Test
    fun `a server error is the site's whatever its page says and however it was opened`() {
        detailOf(PageAnswer("GET", "/orders", 500, byAddress = true), text = "Something went wrong") shouldBe
            "error_page: The page GET /orders answered 500. nothing is shown"
    }

    @Test
    fun `a refusal in words, an address the tester made up, a good page and a failure of the AI stay what they are`() {
        val refused = "problem_reported: nothing is shown"
        detailOf(blank403, text = "The password is too short") shouldBe refused
        detailOf(PageAnswer("GET", "/passwords", 404, byAddress = true)) shouldBe refused
        detailOf(PageAnswer("GET", "/password", 200, byAddress = false)) shouldBe refused
        detailOf(null) shouldBe refused
        detailOf(
            PageAnswer("GET", "/orders", 500, byAddress = false),
            outcome = ActionOutcome(ActionStatus.ERROR, "no answer", failureReason = FailureReason.LLM_UNAVAILABLE),
        ) shouldBe "llm_unavailable: no answer"
    }

    @Test
    fun `a step that expects a refusal is still decided by its checks`() {
        detailOf(blank403, checks = listOf(AssertionSpec.NotVisible(null, "[data-testid=approve]"))).orEmpty().substringBefore(':') shouldBe
            "permission_denied"
    }

    @Test
    fun `a failed action names the writes the site turned down and what got no answer, not a missing icon`() {
        val requests =
            listOf(
                "GET /icon.png -> 404",
                "POST /api/order -> 422",
                "GET /app.js -> net::ERR_NETWORK_CHANGED",
                "GET /x -> net::ERR_ABORTED",
            )

        detailOf(null, requests) shouldBe
            "problem_reported: nothing is shown Meanwhile: POST /api/order -> 422; GET /app.js -> net::ERR_NETWORK_CHANGED"
    }
}
