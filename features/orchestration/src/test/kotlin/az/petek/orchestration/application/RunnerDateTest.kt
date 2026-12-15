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
import az.petek.campaign.domain.StepAction
import az.petek.orchestration.domain.RunOptions
import az.petek.orchestration.testing.RunnerFixture
import az.petek.orchestration.testing.VirtualClock
import az.petek.orchestration.testing.admin
import az.petek.orchestration.testing.campaign
import az.petek.orchestration.testing.step
import io.kotest.matchers.collections.shouldContainExactly
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.hours

/** `{date.*}` in a campaign text: days counted from the day the run started, by the harness clock. */
@OptIn(ExperimentalCoroutinesApi::class)
class RunnerDateTest {
    @Test
    fun `a step's dates count from the day the run started, also after midnight has passed`() =
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))
            val started =
                f.clock
                    .now()
                    .wall
                    .atZone(ZoneId.systemDefault())
                    .toLocalDate()
            val told = CopyOnWriteArrayList<String>()
            f.agents.script = { call, _ ->
                told += (call.action as StepAction.Do).instruction
                // A whole day goes by between the two steps: the run's day stays the one it started on.
                delay(24.hours)
                ActionOutcome(ActionStatus.SUCCEEDED, "ok")
            }
            val campaign =
                campaign(
                    managers = 0,
                    employees = 0,
                    maxMinutes = 3000,
                    steps =
                        listOf(
                            step("ask", admin(), StepAction.Do("Ask for leave from {date.plus_1} to {date.plus_3}")),
                            step("look", admin(), StepAction.Do("Open the calendar of {date.today}, then {date.minus_1}")),
                        ),
                )

            f.runner().run(campaign, RunOptions())

            told.shouldContainExactly(
                "Ask for leave from ${started.plusDays(1)} to ${started.plusDays(3)}",
                "Open the calendar of $started, then ${started.minusDays(1)}",
            )
        }
}
