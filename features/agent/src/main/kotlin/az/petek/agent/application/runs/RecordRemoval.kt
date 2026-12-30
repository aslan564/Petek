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
import az.petek.browser.domain.PageElement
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

    /** The site's answers to deleting [code] from the list open now; null when no such button, or nothing happened. */
    suspend fun fromRow(code: String): List<ObservedMutation>? {
        val row = "$ROWS:has-text(\"$code\"):not(:has($ROWS:has-text(\"$code\")))"
        val button = OPENERS.map { "$row >> $it" }.firstOrNull { session.isSelectorVisible("$it >> nth=0") } ?: return null
        if (session.isSelectorVisible("$row >> nth=1") || session.isSelectorVisible("$button >> nth=1")) return null
        val before = elements().filter(::asks).groupingBy { it.name }.eachCount()
        // Read once before the start, so answers to earlier requests are not taken for this one's.
        session.mutations(trace.now())
        val since = trace.now()
        trace.click("$button >> nth=0")
        repeat(LOOKS) {
            delay(GAP)
            val answers = session.mutations(since)
            if (answers.isNotEmpty()) return answers
            val question =
                elements().filter(::asks).firstOrNull { one ->
                    elements().count { it.name == one.name } > (before[one.name] ?: 0)
                }
            if (question != null) {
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

    private fun asks(element: PageElement): Boolean = element.role in PRESSED && element.enabled && YES.matches(element.name.trim())

    private suspend fun elements(): List<PageElement> = session.snapshot().elements

    private companion object {
        const val LOOKS = 10
        val GAP = 300.milliseconds
        const val ROWS = ":is(li, tr, article, [role=row], [role=listitem])"
        const val DELETE = "[name=/^[^\\p{L}]*(delete|remove|sil|удалить)[^\\p{L}]*$/iu]"
        val OPENERS = listOf("role=button$DELETE", "role=link$DELETE")
        val PRESSED = setOf("button", "link", "clickable")
        val YES =
            Regex(
                "[^\\p{L}]*(yes|ok|confirm|continue|delete|remove|bəli|sil|təsdiqlə|да|удалить|подтвердить)" +
                    "(,? [\\p{L}]+){0,3}[^\\p{L}]*",
                RegexOption.IGNORE_CASE,
            )
    }
}
