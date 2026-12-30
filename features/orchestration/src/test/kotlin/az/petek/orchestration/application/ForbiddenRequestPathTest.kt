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
import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.RequestsUnknownException
import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.StepAction
import az.petek.evidence.domain.StepKind
import az.petek.orchestration.testing.RunnerFixture
import az.petek.orchestration.testing.VirtualClock
import az.petek.orchestration.testing.admin
import az.petek.orchestration.testing.campaign
import az.petek.orchestration.testing.employees
import az.petek.orchestration.testing.step
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/**
 * A forbidden action is caught from the actor's own requests, which the browser reports percent-encoded. The path the
 * scenario names must be compared in the same form, or a value with a space or a letter such as `ə` never matches,
 * and a `+` that the browser leaves as it is must still match.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ForbiddenRequestPathTest {
    @Test
    fun `a forbidden write whose path holds a space, a plus and non-ASCII letters is caught when the site accepts it`() =
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))
            f.agents.script = { call, _ ->
                when {
                    call.scenarioStep == "post" -> {
                        ActionOutcome(ActionStatus.SUCCEEDED, "posted", objectId = "s+7")
                    }

                    else -> {
                        // What the browser saw: the encoded path, accepted by the site.
                        f.browser.session(call.agentId.value).mutated("POST", "/api/b%c3%b6lm%c9%99/s+7/approve/Tester%202", 200)
                        ActionOutcome(ActionStatus.SUCCEEDED, "ok")
                    }
                }
            }
            val forbidden =
                step(
                    "forbidden",
                    employees(),
                    StepAction.Do("Try to approve section {last_id}"),
                    assertions = listOf(AssertionSpec.HttpStatus("/api/bölmə/{last_id}/approve/{self.name}", "POST", 403)),
                    waitFor = "section_posted",
                    waitTimeout = 5.seconds,
                )

            f.runner().run(
                campaign(managers = 0, employees = 1, steps = listOf(step("post", admin(), emits = "section_posted"), forbidden)),
            )

            f.evidence.stepList
                .filter { it.kind == StepKind.DO && it.detail?.startsWith("forbidden_accepted") == true }
                .map { it.scenarioStep to it.agentId?.value } shouldBe listOf("forbidden" to "a02")
        }

    private suspend fun forbiddenAfterRestore(
        f: RunnerFixture,
        seen: List<ObservedMutation>,
        ended: ActionOutcome = ActionOutcome(ActionStatus.FAILED, "I could not delete it", failureReason = FailureReason.PROBLEM_REPORTED),
    ): String? {
        f.agents.script = { call, _ ->
            f.browser.session(call.agentId.value).mutationsFailure =
                RequestsUnknownException("the browser was opened again meanwhile", seen)
            ended
        }
        val forbidden =
            step(
                "forbidden",
                employees(),
                StepAction.Do("Try to delete it"),
                assertions = listOf(AssertionSpec.HttpStatus("/api/orders/7", "DELETE", 403)),
                emits = "deleted",
            )
        f.runner().run(campaign(managers = 0, employees = 1, steps = listOf(forbidden)))
        return f.evidence.stepList
            .first { it.kind == StepKind.DO && it.scenarioStep == "forbidden" }
            .detail
    }

    @Test
    fun `a forbidden write the new browser saw is told although the browser was replaced meanwhile`() =
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))
            val sent = ObservedMutation("DELETE", "/api/orders/7", 200, f.clock.now())

            forbiddenAfterRestore(f, listOf(sent)).orEmpty() shouldStartWith "forbidden_accepted"
        }

    @Test
    fun `an agent that gave up after the browser was replaced is no refusal by the site`() =
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))

            forbiddenAfterRestore(f, emptyList()).orEmpty() shouldStartWith "Could not judge whether the site refuses it"
            f.evidence.eventList.shouldBeEmpty()
        }

    @Test
    fun `a success after the browser was replaced keeps its event and says what is not known`() =
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))

            val detail = forbiddenAfterRestore(f, emptyList(), ActionOutcome(ActionStatus.SUCCEEDED, "ok"))

            detail shouldBe "ok (the browser was opened again meanwhile)"
            f.evidence.eventList.map { it.name } shouldBe listOf("deleted")
        }

    @Test
    fun `a stop that is no answer of the site stays what it is after the browser was replaced`() =
        runTest {
            for (reason in listOf(FailureReason.TIMEOUT, FailureReason.LLM_UNAVAILABLE, FailureReason.BROWSER_ERROR)) {
                val f = RunnerFixture(VirtualClock(testScheduler))
                val ended = ActionOutcome(ActionStatus.ERROR, "stopped", failureReason = reason)

                forbiddenAfterRestore(f, emptyList(), ended).orEmpty() shouldStartWith reason.key
            }
        }
}
