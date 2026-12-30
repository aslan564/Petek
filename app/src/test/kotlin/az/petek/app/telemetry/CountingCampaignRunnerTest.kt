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

package az.petek.app.telemetry

import az.petek.campaign.domain.ActorExpression
import az.petek.campaign.domain.ActorSelector
import az.petek.campaign.domain.Budget
import az.petek.campaign.domain.Campaign
import az.petek.campaign.domain.CampaignSettings
import az.petek.campaign.domain.OnFail
import az.petek.campaign.domain.RegistrationQuota
import az.petek.campaign.domain.RoleQuota
import az.petek.campaign.domain.ScenarioStep
import az.petek.campaign.domain.StepAction
import az.petek.campaign.domain.StepPhase
import az.petek.campaign.domain.TargetProfile
import az.petek.core.ids.RunId
import az.petek.core.model.Role
import az.petek.core.telemetry.UsageSink
import az.petek.orchestration.application.CampaignRunner
import az.petek.orchestration.domain.RunOptions
import az.petek.orchestration.domain.RunOutcome
import az.petek.orchestration.domain.RunSummary
import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.net.URI

class CountingCampaignRunnerTest {
    @Test
    fun `every number of testers gives a tag telemetry takes`() {
        listOf(1, 2, 10, 11, 30, 31, 100, 101, 200, 100_000).forEach { testers ->
            shouldNotThrowAny { UsageSink.Tags.of("testers" to CountingCampaignRunner.bucket(testers)) }
        }
    }

    @Test
    fun `tester counts are bucketed, never exact`() {
        listOf(1 to "1", 2 to "2-10", 10 to "2-10", 11 to "11-30", 30 to "11-30", 31 to "31-100", 100 to "31-100", 101 to "101-up")
            .forEach { (testers, bucket) -> CountingCampaignRunner.bucket(testers) shouldBe bucket }
    }

    @Test
    fun `a counter that fails never stops the run it counts`() =
        runBlocking<Unit> {
            val summary = RunSummary(RunId("run_x"), RunOutcome.PASSED, 1, 0, 0, 0, null, 10)
            val runner =
                object : CampaignRunner {
                    override suspend fun run(
                        campaign: Campaign,
                        options: RunOptions,
                    ) = summary
                }
            val broken = UsageSink { _, _, _ -> error("the counter file is broken") }

            CountingCampaignRunner(runner, broken, "codex-cli").run(CAMPAIGN, RunOptions()) shouldBe summary
            CountingCampaignRunner(runner, UsageSink.NONE, "Not A Word").run(CAMPAIGN, RunOptions()) shouldBe summary
        }

    private companion object {
        val CAMPAIGN =
            Campaign(
                settings =
                    CampaignSettings(
                        target = URI("https://portal.test"),
                        testers = 2,
                        seed = 1,
                        names = emptyList(),
                        roles = RoleQuota(1, 0, 1),
                        departments = listOf("IT"),
                        registration = RegistrationQuota(0, 1),
                        budget = Budget(5, 5),
                        onFail = OnFail.CONTINUE,
                        name = "watch",
                    ),
                target = TargetProfile(emptyMap(), emptyMap(), emptyMap()),
                setup = emptyList(),
                steps =
                    listOf(
                        ScenarioStep(
                            "look",
                            StepPhase.MAIN,
                            ActorExpression(listOf(ActorSelector(Role.EMPLOYEE)), "employee[*]"),
                            StepAction.Do("Bax"),
                            null,
                            null,
                            false,
                            emptyList(),
                            null,
                            1,
                        ),
                    ),
                sourceHash = "abc",
            )
    }
}
