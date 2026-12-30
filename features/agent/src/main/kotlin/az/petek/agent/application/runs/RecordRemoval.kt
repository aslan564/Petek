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

import az.petek.browser.domain.ObservedMutation
import az.petek.core.time.HarnessTimestamp
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/**
 * Deletes what `record_checks` made itself, and nothing else: only the one button that says "Delete" in the innermost list
 * row that shows the record's own code, a word nothing else on the site has, is ever pressed.
 */
internal class RecordRemoval(
    private val trace: RunTrace,
) {
    private val session get() = trace.runtime.session

    /** Whether the list open now offers to delete [code] in its row. */
    suspend fun offered(code: String): Boolean = opener(rowOf(code)) != null

    private fun rowOf(code: String) = "$ROWS:has-text(\"$code\"):not(:has($ROWS:has-text(\"$code\")))"

    private suspend fun opener(row: String): String? =
        OPENERS.map { "$row >> $it" }.firstOrNull { session.isSelectorVisible("$it >> nth=0") }

    /** The site's answers to deleting [code] from the list open now; null when no such button, or nothing happened. */
    suspend fun fromRow(code: String): List<ObservedMutation>? {
        val row = rowOf(code)
        val button = opener(row) ?: return null
        if (session.isSelectorVisible("$row >> nth=1") || session.isSelectorVisible("$button >> nth=1")) return null
        if (!isAbout(row, code)) return null
        val before = session.snapshot().elements
        // Read once before the start, so answers to earlier requests are not taken for this one's.
        session.mutations(trace.now())
        val since = trace.now()
        trace.click("$button >> nth=0")
        repeat(LOOKS) {
            delay(GAP)
            val answers = session.mutations(since)
            if (answers.isNotEmpty()) return answers
            // A window that stood there before, such as a word about cookies, asks nothing.
            val fresh = Confirmation.fresh(before, session.snapshot().elements)
            // Outside a window a mere "Delete" may be that of another row that came up meanwhile.
            val among = fresh.filter { it.inDialog }.ifEmpty { fresh.filterNot { ONLY_DELETE.matches(it.name) } }
            if (among.any(Confirmation::says)) {
                // Of "Delete all" and "Delete" only the second is a yes; between two that are, it is not for a check to choose.
                val question = Confirmation.single(among) ?: return null
                trace.paced("press '${question.name}'") { session.click(question.ref) }
                return answered(since)
            }
        }
        return null
    }

    private suspend fun answered(since: HarnessTimestamp): List<ObservedMutation>? {
        repeat(LOOKS) {
            delay(GAP)
            session.mutations(since).takeIf { it.isNotEmpty() }?.let { return it }
        }
        return null
    }

    /**
     * Whether [row] is the record itself: what it says first is the record's name. A column of a board that holds its card, a
     * post with its comment or a category with "latest: …" begins with a name of its own.
     */
    private suspend fun isAbout(
        row: String,
        code: String,
    ): Boolean {
        val said =
            session
                .readText("$row >> nth=0")
                .orEmpty()
                .split('\n', '\t')
                .map { it.trim() }
        val first = said.firstOrNull { text -> WORD.containsMatchIn(text) } ?: return false
        return first.contains(code, ignoreCase = true)
    }

    private companion object {
        const val LOOKS = 10
        val GAP = 300.milliseconds
        const val ROWS = ":is(li, tr, article, [role=row], [role=listitem])"
        const val WORDS = "[^\\p{L}]*(delete|remove|sil|удалить)[^\\p{L}]*"
        const val DELETE = "[name=/^$WORDS$/iu]"
        val ONLY_DELETE = Regex(WORDS, RegexOption.IGNORE_CASE)
        val OPENERS = listOf("role=button$DELETE", "role=link$DELETE")
        val WORD = Regex("\\p{L}{3}")
    }
}
