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
import az.petek.campaign.domain.TrialValue
import java.math.BigDecimal

/** How much the number after [label] must move. */
internal class Change(
    val label: String,
    val by: BigDecimal,
)

/** One trial of `form_trials` as a scenario writes it: `refused | [id="amount"] = 9 | rule: Minimum 10`. */
internal class FormTrial(
    val expected: Expected,
    val values: Map<String, String>,
    val shows: List<String>,
    val hides: List<String>,
    val changes: List<Change>,
    val rule: String?,
) {
    enum class Expected { REFUSED, ACCEPTED, TYPED }

    companion object {
        private const val BETWEEN = " | "
        private const val IS = " ="
        private const val BY = " by "
        private val WORDS = listOf("shows", "hides", "changes", "rule")

        fun read(text: String): FormTrial {
            val parts = text.split(BETWEEN).map { it.trim() }
            val expected =
                Expected.entries.firstOrNull { it.name.equals(parts.first(), ignoreCase = true) }
                    ?: throw RunFailure(
                        FailureReason.MISSING_PREREQUISITE,
                        "a trial starts with refused, accepted or typed, not '${parts.first()}'",
                    )

            fun told(word: String) =
                parts.filter { it.startsWith("$word: ") }.map { it.removePrefix("$word: ").trim() }.filter { it.isNotEmpty() }
            return FormTrial(
                expected,
                valuesOf(parts.drop(1).filterNot { part -> WORDS.any { part.startsWith("$it: ") } }),
                told("shows"),
                told("hides"),
                told("changes").mapNotNull { change ->
                    change
                        .substringAfterLast(BY, "")
                        .trim()
                        .toBigDecimalOrNull()
                        ?.let { Change(change.substringBeforeLast(BY).trim(), it) }
                },
                told("rule").firstOrNull(),
            )
        }

        /** The values of the `valid` argument, by selector. */
        fun values(text: String): Map<String, String> = valuesOf(text.split(BETWEEN))

        private fun valuesOf(parts: List<String>): Map<String, String> =
            parts.filter { IS in it }.associate { it.substringBefore(IS).trim() to TrialValue.read(it.substringAfter(IS)) }
    }
}
