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

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.FailureReason
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.PartsSite
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.SessionOptions
import az.petek.browser.infrastructure.PlaywrightBrowserEngine
import az.petek.core.time.SystemHarnessClock
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import kotlin.time.Duration.Companion.seconds

/** `form_parts` against [PartsSite] in real Chromium: nothing to say about a healthy form, one finding per mistake. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FormPartsRunFunctionTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory

    @BeforeAll
    fun startEngine() = runBlocking<Unit> { sessions = engine.start(BrowserEngineConfig()) }

    @AfterAll
    fun stopEngine() {
        runBlocking { engine.stop() }
    }

    private suspend fun check(
        vararg defects: String,
        onOneAddress: Boolean = false,
        function: String = "form_parts",
        page: String = "/join",
    ): ActionOutcome =
        PartsSite().use { site ->
            site.defects = defects.toSet()
            site.onOneAddress = onOneAddress
            val session = sessions.open(SessionOptions("tester", site.baseUrl, defaultTimeout = 5.seconds))
            try {
                RunFunctionFixture(AgentTestData.itEmployee, contractSite = false, session = { session })
                    .run(function, mapOf("page" to page, "submit" to "#next"))
            } finally {
                session.close()
            }
        }

    @Test
    fun `a healthy form keeps what was typed through its three parts, at one address or at three`() =
        runBlocking<Unit> {
            listOf(false, true).map { async { check(onOneAddress = it) } }.awaitAll().forEach { outcome ->
                withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
                outcome.summary shouldContain "kept what was typed through 3 parts"
            }
        }

    @Test
    fun `each mistake of a form in parts is told`() =
        runBlocking<Unit> {
            // Each waits for its page most of the time, so a few go side by side.
            val places = Semaphore(SIDE_BY_SIDE)
            val told = MISTAKES.map { (defect, _) -> async { places.withPermit { check(defect) } } }.awaitAll()
            assertSoftly {
                MISTAKES.zip(told).forEach { (mistake, outcome) ->
                    withClue("${mistake.first}: ${outcome.summary}") {
                        outcome.failureReason shouldBe FailureReason.PARTS_WRONG
                        outcome.summary shouldContain mistake.second
                    }
                }
            }
        }

    @Test
    fun `a part behind another one is reached by passing the first, and its form is judged there`() =
        runBlocking<Unit> {
            suspend fun passed(
                onOneAddress: Boolean,
                vararg defects: String,
            ) = check(*defects, onOneAddress = onOneAddress, function = "empty_form", page = "/join pass #next")
            val healthy = listOf(false, true).map { async { passed(it) } }
            val careless = listOf(false, true).map { async { passed(it, "skips") } }
            healthy.awaitAll().forEach { withClue(it.summary) { it.status shouldBe ActionStatus.SUCCEEDED } }
            careless.awaitAll().forEach { withClue(it.summary) { it.failureReason shouldBe FailureReason.EMPTY_FORM_ACCEPTED } }
        }

    private companion object {
        const val SIDE_BY_SIDE = 4
        val MISTAKES =
            listOf(
                "forgets on back" to "the form's own way back loses what was typed in 'First name",
                "forgets on browser back" to "the browser's way back loses what was typed in",
                "mixes names" to "the last part shows 'Kamran' for 'Last name' where 'Leyla' was typed",
                "shows password" to "the last part shows the password that was typed",
                "skips" to "two quick presses on #next skip the part after it",
            )
    }
}
