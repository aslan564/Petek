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
import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.DbCheck
import az.petek.campaign.domain.StepAction
import az.petek.core.model.KnownIssue
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepStatus
import az.petek.evidence.domain.Verdict
import az.petek.orchestration.domain.NotedIssue
import az.petek.orchestration.domain.RunOptions
import az.petek.orchestration.domain.RunOutcome
import az.petek.orchestration.domain.RunSummary
import az.petek.orchestration.testing.RunnerFixture
import az.petek.orchestration.testing.VirtualClock
import az.petek.orchestration.testing.admin
import az.petek.orchestration.testing.campaign
import az.petek.orchestration.testing.step
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** What a check with a `known_issue` note does to the run's own result (the verdicts are `KnownIssueRule`'s). */
@OptIn(ExperimentalCoroutinesApi::class)
class RunnerKnownIssueTest {
    private val issue = KnownIssue("BUG-12", "Ad yerinə nömrə çıxır", LocalDate.of(2027, 1, 31))
    private val noted = AssertionSpec.Db("auth", "noted", knownIssue = issue)
    private val other = AssertionSpec.Db("auth", "other")

    private suspend fun RunnerFixture.runWith(
        verdicts: Map<String, Verdict>,
        action: ActionOutcome? = null,
    ): RunSummary {
        verify.dbVerdict = { spec, _ -> verdicts[spec.query] ?: Verdict.PASSED }
        action?.let { outcome -> agents.script = { _, _ -> outcome } }
        return runner().run(
            campaign(
                managers = 0,
                employees = 0,
                steps = listOf(step("read", admin(), StepAction.Do("Read"), assertions = listOf(noted, other))),
            ),
            RunOptions(),
        )
    }

    @Test
    fun `a run whose only difference is a known issue passes and names it`() =
        runTest {
            val summary = RunnerFixture(VirtualClock(testScheduler)).runWith(mapOf("noted" to Verdict.KNOWN_ISSUE))

            summary.outcome shouldBe RunOutcome.PASSED
            summary.assertionsFailed shouldBe 0
            summary.failedAgents shouldBe 0
            summary.knownIssues shouldContainExactly listOf(NotedIssue("BUG-12", "read"))
            summary.fixedKnownIssues shouldContainExactly emptyList()
        }

    @Test
    fun `another failing check of the same step fails the run`() =
        runTest {
            val summary =
                RunnerFixture(VirtualClock(testScheduler))
                    .runWith(mapOf("noted" to Verdict.KNOWN_ISSUE, "other" to Verdict.FAILED))

            summary.outcome shouldBe RunOutcome.FAILED
            summary.assertionsFailed shouldBe 1
        }

    @Test
    fun `a step whose action is not carried out fails the run whatever its note says`() =
        runTest {
            val summary =
                RunnerFixture(VirtualClock(testScheduler))
                    .runWith(mapOf("noted" to Verdict.KNOWN_ISSUE), ActionOutcome(ActionStatus.FAILED, "the save button did nothing"))

            summary.outcome shouldBe RunOutcome.FAILED
            summary.stepsFailed shouldBe 1
        }

    @Test
    fun `a fixed difference passes and asks for its note to be removed`() =
        runTest {
            val summary = RunnerFixture(VirtualClock(testScheduler)).runWith(emptyMap())

            summary.outcome shouldBe RunOutcome.PASSED
            summary.knownIssues shouldContainExactly emptyList()
            summary.fixedKnownIssues shouldContainExactly listOf(NotedIssue("BUG-12", "read"))
        }

    @Test
    fun `an expired note fails the run`() =
        runTest {
            val summary = RunnerFixture(VirtualClock(testScheduler)).runWith(mapOf("noted" to Verdict.FAILED))

            summary.outcome shouldBe RunOutcome.FAILED
            summary.knownIssues shouldContainExactly emptyList()
            summary.fixedKnownIssues shouldContainExactly emptyList()
        }

    @Test
    fun `a known issue of a db check at the run's end does not fail the run`() =
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))
            f.verify.dbVerdict = { _, _ -> Verdict.KNOWN_ISSUE }
            val campaign =
                campaign(managers = 0, employees = 0, steps = listOf(step("work", admin(), StepAction.Do("Work"))))
                    .copy(dbChecks = listOf(DbCheck("names are stored", noted, 40)))

            val summary = f.runner().run(campaign, RunOptions())

            summary.outcome shouldBe RunOutcome.PASSED
            summary.knownIssues shouldContainExactly listOf(NotedIssue("BUG-12", "db_check:names are stored"))
            f.evidence
                .steps(summary.runId)
                .single { it.scenarioStep == "db_check:names are stored" }
                .status shouldBe StepStatus.PASSED
        }
}
