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

import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserContextLostException
import io.github.oshai.kotlinlogging.KotlinLogging
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val logger = KotlinLogging.logger {}

/**
 * The calls of the session [label] on its own [thread]: they fail once the session is closed, and once its browser was given
 * up because a page never answered. [giveUp] ends that browser's driver and says whether it could.
 */
internal class SessionCalls(
    private val label: String,
    private val thread: ConfinedThread,
    giveUp: () -> Boolean,
) {
    private val over = AtomicBoolean(false)

    @Volatile
    private var givenUp = false

    val closed: Boolean get() = over.get()

    init {
        thread.breakOff = {
            givenUp = true
            val ended = giveUp()
            logger.warn { "browser session '$label' gave no answer; its browser is given up${if (ended) "" else ", which failed"}" }
        }
    }

    /** Does [block], which waits for at most [waits] by itself; [typedText] is masked in the reason of a failure. */
    suspend fun <T> perform(
        action: String,
        typedText: String?,
        waits: Duration,
        block: () -> T,
    ): T {
        if (closed) throw closedFailure()
        return try {
            thread.run(waits) {
                // Queued before close() but reached only after it: the handles are being released.
                if (closed) throw closedFailure()
                if (givenUp) throw givenUpFailure(action)
                try {
                    translatingFailures(action, typedText, block)
                } catch (e: BrowserActionException) {
                    throw if (givenUp) givenUpFailure(action, e) else e
                }
            }
        } catch (_: RejectedExecutionException) {
            throw closedFailure()
        }
    }

    /** Takes no call any more; false when that was so already. A call a cancelled step left behind is not waited for long. */
    fun close(): Boolean {
        if (!over.compareAndSet(false, true)) return false
        thread.breakOffWhatRuns(CLOSE_PATIENCE)
        return true
    }

    private fun givenUpFailure(
        action: String,
        cause: BrowserActionException? = null,
    ) = BrowserContextLostException("$action failed: the page did not answer, so its browser was given up", cause, started = cause != null)

    private fun closedFailure() = BrowserActionException("browser session '$label' is closed")

    private companion object {
        val CLOSE_PATIENCE = 10.seconds
    }
}
