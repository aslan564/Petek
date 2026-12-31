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

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

private val logger = KotlinLogging.logger {}

/**
 * Keeps a page alive while nobody calls its session. With a route set, the browser asks this side about every request and
 * waits for the answer, and Playwright Java answers only while one of its calls runs: a tester that pauses would freeze
 * the site, and the button it pressed just before would seem to do nothing. So from [start] on, [answer] (a short call on
 * the session's own thread) runs again and again until [stop].
 */
internal class RouteAnswering(
    private val answer: suspend () -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            while (isActive) {
                delay(GAP)
                try {
                    answer()
                } catch (_: RejectedExecutionException) {
                    return@launch
                } catch (e: RuntimeException) {
                    // A page that is just being closed or replaced; the next round finds the new one.
                    logger.debug { "answering the page's requests failed: ${e.message}" }
                } catch (_: StackOverflowError) {
                    // More was asked at once than the thread's stack takes ([ConfinedThread]); the next round answers the rest.
                    logger.warn { PlaywrightFailures.TOO_MUCH_AT_ONCE }
                }
            }
        }
    }

    fun stop() = scope.cancel()

    private companion object {
        val GAP = 20.milliseconds
    }
}
