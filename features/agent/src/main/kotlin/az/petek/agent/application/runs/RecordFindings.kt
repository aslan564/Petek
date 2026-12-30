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
import az.petek.agent.domain.FailureReason
import az.petek.browser.domain.FormField

/** What `record_checks` or `build_checks` found wrong with the records of [page], what it could compare and what it could not try. */
internal class RecordFindings(
    private val trace: RunTrace,
    private val page: String,
) {
    private class Problem(
        val reason: FailureReason,
        val words: String,
    )

    private val problems = mutableListOf<Problem>()
    val untried = mutableListOf<String>()

    /** How many comparisons said something, one way or the other. */
    var judged = 0

    /** Whether the site was seen to lose an edit. */
    val losesEdits: Boolean get() = problems.any { it.reason == FailureReason.EDIT_LOST }

    suspend fun found(
        reason: FailureReason,
        words: String,
    ) {
        trace.captureScreenshot()
        problems += Problem(reason, words)
    }

    fun outcome(why: String?): ActionOutcome {
        val where = trace.addressOf(page)
        val rest = untried.takeIf { it.isNotEmpty() }?.let { " Not tried: ${it.distinct().joinToString()}." }.orEmpty()
        if (problems.isEmpty()) {
            if (why != null || judged == 0) return notJudged(why ?: "nothing of it could be compared", rest)
            return succeeded("$where: the new record was shown and kept as typed in $judged comparisons.$rest")
        }
        val sorted = problems.sortedBy { ORDER.indexOf(it.reason) }
        val more = why?.let { " Then $it." }.orEmpty()
        return failed(
            sorted.first().reason,
            "${sorted.size} problem(s) with a new record of $where: ${sorted.joinToString("; ") { it.words }}.$more$rest",
        )
    }

    fun notJudged(
        why: String,
        rest: String = "",
    ) = couldNotJudge("the records of ${trace.addressOf(page)}", "$why.$rest")

    private companion object {
        val ORDER =
            listOf(
                FailureReason.RECORD_WRONG,
                FailureReason.UNHEALTHY_PAGE,
                FailureReason.EDIT_LOST,
                FailureReason.RULE_BROKEN,
                FailureReason.WRONG_NUMBER_ACCEPTED,
                FailureReason.UNEXPECTED_RESULT,
            )
    }
}

/** What a finding calls [field]. */
internal fun labelOf(field: FormField): String = field.label.ifEmpty { field.type }

/** As much of [text] as a finding quotes. */
internal fun shortOf(text: String): String = text.replace('\n', ' ').let { if (it.length > MAX_QUOTED) it.take(MAX_QUOTED) + "…" else it }

private const val MAX_QUOTED = 100
