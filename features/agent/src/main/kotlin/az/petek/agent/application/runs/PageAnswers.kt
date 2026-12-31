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

import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.ObservedMutation
import az.petek.core.time.HarnessTimestamp
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private val NUMBERS = Regex("(?<![\\p{L}\\d])[-−]?\\d+|\\d+")
private val SPACES = Regex("\\s+")
private val LOOK_GAP = 250.milliseconds
private const val CALM_LOOKS = 3
private const val MAX_LOOKS = 40

/** Looks without a word or a request before the page is taken to have nothing to say: some answer after a second or so. */
private const val SILENT_LOOKS = 9

/** "Processing…": the answer is still to come. */
internal val BUSY = Regex("(…|\\.\\.\\.)$")

/** The text with every number written `#`, so a counter or an id does not make two answers differ. */
internal fun String.withoutNumbers(): String = replace(NUMBERS, "#").replace(SPACES, " ").trim(' ', ':', '-', '–', '—', ',', '·', '|')

/**
 * What the page of [session] did since [since]: the requests it sent and every line that was not there [before]. Waits until the page has its answers and stops changing; a message that shows only for a moment is
 * kept too.
 */
internal suspend fun settle(
    session: BrowserSession,
    since: HarnessTimestamp,
    before: Set<String>,
): Pair<List<ObservedMutation>, Set<String>> {
    val shown = LinkedHashSet<String>()
    var last: Set<String>? = null
    var calm = 0
    repeat(MAX_LOOKS) {
        delay(LOOK_GAP)
        val now = visibleLines(session)
        shown += now - before
        val waiting = session.networkObservation().pendingCalls > 0
        val working = (now - before).any(BUSY::containsMatchIn)
        calm = if (now == last && !waiting && !working) calm + 1 else 0
        last = now
        if (calm < CALM_LOOKS) return@repeat
        val writes = session.mutations(since)
        if (calm >= SILENT_LOOKS || shown.isNotEmpty() || writes.isNotEmpty()) return writes to shown
    }
    return session.mutations(since) to shown
}

/** The lines a visitor reads on the page now. */
internal suspend fun visibleLines(session: BrowserSession): Set<String> =
    session
        .snapshot()
        .visibleText
        .lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toSet()
