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

package az.petek.browser.infrastructure

import az.petek.browser.domain.BrowserContextLostException
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.SessionOptions
import az.petek.core.time.SystemHarnessClock
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * A page whose own code never ends answers nothing, and the browser's question has no time limit of its own (2026-12-30: a
 * run stood still for an hour on such a page). In real Chromium.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FrozenPageTest {
    private val site = TestSite()

    @AfterAll
    fun stop() = site.close()

    private fun browsing(
        hungAfter: Duration,
        test: suspend (BrowserSessionFactory) -> Unit,
    ) = runBlocking<Unit> {
        val engine = PlaywrightBrowserEngine(SystemHarnessClock(), PlaywrightDriver(), EngineSettings(hungAfter = hungAfter))
        try {
            test(engine.start(BrowserEngineConfig()))
        } finally {
            engine.stop()
        }
    }

    private suspend fun BrowserSessionFactory.onFrozenPage(): BrowserSession =
        open(SessionOptions("frozen", site.baseUrl)).also {
            it.navigate("/frozen")
            it.clickSelector("#freeze")
            Thread.sleep(FREEZES_AFTER_MS)
        }

    @Test
    fun `a page that never answers loses its browser, the others go on, and the session can be closed`() =
        browsing(hungAfter = 3.seconds) { sessions ->
            val other = sessions.open(SessionOptions("other", site.baseUrl))
            val session = sessions.onFrozenPage()

            val took =
                measureTime {
                    val lost = shouldThrow<BrowserContextLostException> { session.count("button") }
                    lost.message.orEmpty() shouldContain "did not answer"
                }

            took shouldBeLessThan 20.seconds
            // Whatever is asked next fails at once, in words that let the runner open a new browser.
            shouldThrow<BrowserContextLostException> { session.currentUrl() }
            measureTime { session.close() } shouldBeLessThan 20.seconds
            other.navigate("/frozen")
            other.count("#freeze") shouldBe 1
            other.close()
        }

    @Test
    fun `a session whose caller gave up on a page that never answers is closed all the same`() =
        browsing(hungAfter = 5.minutes) { sessions ->
            val session = sessions.onFrozenPage()
            shouldThrow<TimeoutCancellationException> { withTimeout(1.seconds) { session.count("button") } }

            measureTime { session.close() } shouldBeLessThan 40.seconds
        }

    private companion object {
        /** The page freezes itself a moment after the click, so the click itself still comes back. */
        const val FREEZES_AFTER_MS = 1_000L
    }
}
