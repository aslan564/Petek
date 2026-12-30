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

import java.math.BigDecimal

/**
 * The numbers a page shows, each by the words around it ("Balance: 1 250.00", or "Balance" above "1 250.00"). Words that
 * stand there twice with other numbers name none.
 */
internal class LineNumbers private constructor(
    private val byWords: Map<String, Set<BigDecimal>>,
) {
    /** The words whose number is [by] more or less than it was [before], as the page writes them. */
    fun movedBy(
        by: BigDecimal,
        before: LineNumbers,
    ): List<String> =
        byWords
            .filter { (words, now) ->
                val was = before.byWords[words] ?: return@filter false
                SiteNumbers.apart(was, now, by) || SiteNumbers.apart(was, now, by.negate())
            }.keys
            .map { words -> words.replace(MASK, "").trim { !it.isLetter() } }
            .filter { it.isNotEmpty() }

    companion object {
        private val DIGITS = Regex("\\d++(?:[ \\u00A0\\u202F'.,]\\d++)*+")
        private const val MASK = "#"
        private const val MAX_WORDS = 60

        fun of(lines: Collection<String>): LineNumbers {
            val read =
                lines.zip(listOf("") + lines).mapNotNull { (line, above) ->
                    val number = SiteNumbers.of(line).singleOrNull() ?: return@mapNotNull null
                    val words = DIGITS.replace(line, MASK)
                    val label = if (words.any(Char::isLetter)) words else "$above $words"
                    if (label.length <= MAX_WORDS && DIGITS !in label) label to number else null
                }
            return LineNumbers(read.groupBy({ it.first }, { it.second }).filterValues { it.size == 1 }.mapValues { it.value.single() })
        }
    }
}
