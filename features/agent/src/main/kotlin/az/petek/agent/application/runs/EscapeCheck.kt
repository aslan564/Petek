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

import az.petek.agent.domain.FailureReason
import az.petek.browser.domain.PageElement
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * What is typed into a field and left with Escape is not to be kept. Where it is, something else is typed and the page left as long
 * afterwards without Escape: a page that keeps that too saves whatever is typed, and Escape has nothing to take back there.
 */
internal class EscapeCheck(
    private val trace: RunTrace,
    private val guard: OwnGuard,
    private val findings: RecordFindings,
) {
    private val session get() = trace.runtime.session

    /**
     * Tries it with the first two of [values] in the field that [type] opens anew and types into (null when it does not open);
     * [stands] opens the page anew and tells whether it shows a value; null when it did not open as it should.
     */
    suspend fun check(
        what: String,
        values: List<String>,
        type: suspend (String) -> PageElement?,
        stands: suspend (String) -> Boolean?,
    ) {
        val (left, kept) = values
        val box = type(left) ?: return untried(what)
        val typed = TimeSource.Monotonic.markNow()
        delay(TYPED)
        val since = trace.now()
        // The box may have been drawn anew since, and one that is gone has been left already.
        val now = session.snapshot().elements.firstOrNull { BuildWords.takesText(it) && it.value == left } ?: return untried(what)
        trace.paced("press Escape in '${box.name}'") { session.press(now.ref, "Escape") }
        delay(LEFT)
        val answer = session.mutations(since).firstOrNull { BuildWords.mayWrite(it) }
        val first = stands(left) ?: return untried(what, NOT_OPENED)
        // Until the page was opened anew, which a pause between actions may have put off.
        val took = typed.elapsedNow()
        if (!first || !(stands(left) ?: return untried(what, NOT_OPENED))) {
            findings.judged++
            return
        }
        // Told only when a page that was left as long afterwards without Escape keeps nothing, twice.
        repeat(2) {
            guard.begin()
            type(kept) ?: return untried(what)
            delay(TYPED)
            // As the first one was before Escape; what the page does with its box after that is its own way to leave it.
            val stood = session.snapshot().elements.any { it.value == kept }
            delay(took + SPARE)
            if (!stood || guard.heldBack()) return untried(what)
            if (stands(kept) ?: return untried(what, NOT_OPENED)) {
                findings.judged++
                return
            }
        }
        findings.judged++
        findings.found(
            FailureReason.RECORD_WRONG,
            "'$left' typed into $what and left with Escape was saved" + answer?.let { " (${it.describe()})" }.orEmpty(),
        )
    }

    private fun untried(
        what: String,
        why: String = "it was not sure what the site does without it",
    ) {
        findings.untried += "Escape in $what ($why)"
    }

    private companion object {
        const val NOT_OPENED = "its page did not open again as it was"
        val TYPED = 1500.milliseconds
        val LEFT = 1500.milliseconds

        /** The page without Escape has more time to save, never less. */
        val SPARE = 1000.milliseconds
    }
}
