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

import az.petek.agent.application.StepEvidence
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.BrowserActionException
import az.petek.core.testing.SequentialIdGenerator
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.jupiter.api.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** `pacing.action_gap_ms` in run steps: what may send a request waits, typing does not. */
@OptIn(ExperimentalCoroutinesApi::class)
class RunTracePacingTest {
    private val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)

    private fun sentWith(gap: Duration): List<Long> {
        val sent = mutableListOf<Long>()
        runTest {
            fixture.browser.visibleSelectors += listOf("#name", "#send")
            fixture.browser.onAction = { sent += testScheduler.currentTime }
            val evidence = StepEvidence(fixture.evidence, fixture.artifacts, fixture.clock, SequentialIdGenerator())
            val trace = RunTrace(evidence, fixture.runtime, AgentTestData.step().copy(actionGap = gap), "edit_form", testTimeSource)

            trace.openUrl("/form")
            trace.fill("#name", "Leyla")
            trace.click("#send")
            trace.click("#send")
        }
        return sent
    }

    @Test
    fun `the page and the two clicks are the gap apart, the typing between them is not held back`() {
        sentWith(3.seconds) shouldContainExactly listOf(0L, DRAWN, 3_000L, 6_000L)
    }

    @Test
    fun `a page that did not answer in time is opened once more`() {
        val sent = mutableListOf<String>()
        runTest {
            fixture.browser.onAction = {
                sent += it
                if (sent.size == 1) throw BrowserActionException("navigate to /form failed: Timeout 15000ms exceeded.")
            }
            val evidence = StepEvidence(fixture.evidence, fixture.artifacts, fixture.clock, SequentialIdGenerator())
            RunTrace(evidence, fixture.runtime, AgentTestData.step(), "site_health", testTimeSource).openUrl("/form")
        }
        sent.filter { it.startsWith("navigate") } shouldContainExactly listOf("navigate /form", "navigate /form")
    }

    @Test
    fun `the back button leads to the page before, and fails when there is none`() =
        runTest {
            val evidence = StepEvidence(fixture.evidence, fixture.artifacts, fixture.clock, SequentialIdGenerator())
            val trace = RunTrace(evidence, fixture.runtime, AgentTestData.step(), "brick", testTimeSource)
            trace.openUrl("/list")
            shouldThrow<RunFailure> { trace.back() }
            trace.openUrl("/item")

            trace.back()

            fixture.browser.currentUrl() shouldBe "/list"
        }

    @Test
    fun `without a gap nothing waits`() {
        sentWith(Duration.ZERO) shouldContainExactly listOf(0L, DRAWN, DRAWN, DRAWN)
    }

    private companion object {
        /** An opened page is given this long to draw itself, whatever the gap. */
        const val DRAWN = 1_000L
    }
}
