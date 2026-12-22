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

import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.DbCheck
import az.petek.campaign.domain.StepAction
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepStatus
import az.petek.evidence.domain.Verdict
import az.petek.orchestration.domain.RunOptions
import az.petek.orchestration.domain.RunOutcome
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

/** `db_checks`: made once, after every step, each recorded as its own harness step. */
@OptIn(ExperimentalCoroutinesApi::class)
class RunnerDbChecksTest {
    private val active = DbCheck("all active", AssertionSpec.Db("auth", "select count(*) as n from users", equals = mapOf("n" to "3")), 40)
    private val manager =
        DbCheck(
            "manager is the owner",
            AssertionSpec.Db("employee", "select m.email from employees m where m.email = {tester.admin.1.email}"),
            44,
        )

    @Test
    fun `each check is its own record after the steps, and a failed one fails the run`() =
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))
            f.verify.dbVerdict = { spec, _ -> if (spec.source == "employee") Verdict.FAILED else Verdict.PASSED }
            val campaign =
                campaign(managers = 0, employees = 0, steps = listOf(step("work", admin(), StepAction.Do("Work"))))
                    .copy(dbChecks = listOf(active, manager))

            val summary = f.runner().run(campaign, RunOptions())

            val steps = f.evidence.steps(summary.runId)
            val checks = steps.filter { it.scenarioStep.startsWith(DbCheck.STEP_PREFIX) }
            checks.map { it.scenarioStep } shouldContainExactly listOf("db_check:all active", "db_check:manager is the owner")
            checks.map { it.status } shouldContainExactly listOf(StepStatus.PASSED, StepStatus.FAILED)
            checks.forEach {
                it.agentId.shouldBeNull()
                it.kind shouldBe StepKind.SYSTEM
            }
            checks[1].detail.orEmpty() shouldContain "manager is the owner: FAILED"
            (steps.indexOfLast { it.scenarioStep == "work" } < steps.indexOf(checks[0])) shouldBe true
            summary.assertionsFailed shouldBe 1
            summary.outcome shouldBe RunOutcome.FAILED
        }

    @Test
    fun `a check sees the run's testers and day, but no tester of its own`() =
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))
            val campaign =
                campaign(
                    managers = 0,
                    employees = 0,
                    steps = listOf(step("work", admin(), StepAction.Do("Work"))),
                ).copy(dbChecks = listOf(manager))

            f.runner().run(campaign, RunOptions())

            val input =
                f.verify.actorCalls
                    .single { (specs, _) -> specs.any { it is AssertionSpec.Db } }
                    .second
            input.agentId.shouldBeNull()
            input.session.shouldBeNull()
            input.scenarioStep shouldBe "db_check:manager is the owner"
            input.templates.self shouldBe emptyMap()
            input.templates.testers.keys shouldContainExactly setOf("admin.1")
            (input.templates.today != null) shouldBe true
        }

    @Test
    fun `a check the database could not answer is skipped, not passed`() =
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))
            f.verify.dbVerdict = { _, _ -> Verdict.INCONCLUSIVE }
            val campaign =
                campaign(
                    managers = 0,
                    employees = 0,
                    steps = listOf(step("work", admin(), StepAction.Do("Work"))),
                ).copy(dbChecks = listOf(active))

            val summary = f.runner().run(campaign, RunOptions())

            f.evidence
                .steps(summary.runId)
                .single { it.scenarioStep == active.scenarioStep }
                .status shouldBe StepStatus.SKIPPED
            summary.assertionsInconclusive shouldBe 1
            (summary.outcome == RunOutcome.PASSED) shouldBe false
        }
}
