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
import az.petek.browser.domain.BrowserContextLostException
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.Viewport
import az.petek.browser.testing.FakeBrowserSession
import az.petek.campaign.domain.ScreenSize
import az.petek.campaign.domain.StepAction
import az.petek.core.testing.FakeHarnessClock
import az.petek.orchestration.testing.RunnerFixture
import az.petek.orchestration.testing.VirtualClock
import az.petek.orchestration.testing.campaign
import az.petek.orchestration.testing.employees
import az.petek.orchestration.testing.step
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** A step with a `screen` of its own: its testers have that window during it, and their own again after it. */
class RunnerScreenTest {
    @Test
    fun `a step runs in its own window and the next one in the tester's again, also when it failed`() =
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))
            val seen = mutableListOf<Viewport>()
            f.agents.script = { _, runtime ->
                seen += f.browser.session(runtime.identity.agentId.value).viewport
                ActionOutcome(if (seen.size == 1) ActionStatus.FAILED else ActionStatus.SUCCEEDED, "done")
            }
            val phone = step("phone", employees(), StepAction.Do("Look")).copy(screen = ScreenSize(390, 844))
            f.runner().run(campaign(managers = 0, employees = 1, steps = listOf(phone, step("desk", employees(), StepAction.Do("Look")))))

            seen shouldContainExactly listOf(Viewport(390, 844), Viewport(1280, 720))
        }

    @Test
    fun `a browser opened anew after a crash has the window of the step`() =
        runBlocking<Unit> {
            val first = FakeBrowserSession("a01")
            val second = FakeBrowserSession("a01")
            val lost =
                object : BrowserSession by first {
                    override suspend fun clickSelector(selector: String): Unit = throw BrowserContextLostException("Target crashed")
                }
            val session = RestoringBrowserSession(lost, { second }, { _, _, _ -> }, FakeHarnessClock())

            session.resizeViewport(390, 844)
            session.clickSelector("#a")

            second.viewport shouldBe Viewport(390, 844)
        }
}
