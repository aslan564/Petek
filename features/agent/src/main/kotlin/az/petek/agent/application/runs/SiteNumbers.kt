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

/** Numbers as sites write them: `1,234.50`, `1.234,50`, `1 234,5`. */
internal object SiteNumbers {
    private val NUMBER =
        Regex("(?<![\\p{L}\\d.,])[-−+]?(?:\\d{1,3}(?:[ \\u00A0\\u202F'.,]\\d{3})+(?!\\d)(?:[.,]\\d{1,8})?|\\d+(?:[.,]\\d{1,8})?)")
    private val GROUPS = Regex("[ \\u00A0\\u202F']")
    private val AFTER_WORD = Regex("\\p{L}[ \\u00A0\\u202F]$")
    private const val THOUSAND = 3
    private val CLOSE = BigDecimal("0.01")

    /**
     * Every number in [text], each as all it can mean: `1.234` is a thousand or a little more than one, and the `3 200` of
     * "Room 3 200" may be two numbers.
     */
    fun of(text: String): List<Set<BigDecimal>> =
        NUMBER
            .findAll(text)
            .map { number ->
                meanings(number.value) +
                    if (AFTER_WORD.containsMatchIn(text.take(number.range.first))) parts(number.value) else emptySet()
            }.filter { it.isNotEmpty() }
            .toList()

    /** Whether [text] shows [wanted], whatever its sign and to the last cent, which sites round differently. */
    fun shows(
        text: String,
        wanted: Set<BigDecimal>,
    ): Boolean = of(text).any { number -> number.any { one -> wanted.any { (it.abs() - one.abs()).abs() <= CLOSE } } }

    /** Whether some reading of both numbers lies [by] apart. */
    fun apart(
        before: Set<BigDecimal>,
        after: Set<BigDecimal>,
        by: BigDecimal,
    ): Boolean = before.any { from -> after.any { to -> ((to - from) - by).abs() <= CLOSE } }

    private fun parts(written: String): Set<BigDecimal> {
        val parts = GROUPS.split(written.trimStart('-', '−', '+'))
        return if (parts.size > 1) parts.flatMap(::meanings).toSet() else emptySet()
    }

    private fun meanings(written: String): Set<BigDecimal> {
        val plain = GROUPS.replace(written.replace('−', '-'), "").removePrefix("+")
        val marks = plain.filter { it == '.' || it == ',' }
        val last = plain.indexOfLast { it == '.' || it == ',' }
        val whole = plain.filterNot { it == '.' || it == ',' }
        val decimal = if (last < 0) whole else plain.take(last).filterNot { it == '.' || it == ',' } + "." + plain.drop(last + 1)
        val behind = plain.length - last - 1
        val readings =
            when {
                marks.isEmpty() -> listOf(whole)
                marks.toSet().size == 2 -> listOf(decimal)
                marks.length > 1 -> listOf(whole)
                behind == THOUSAND -> listOf(whole, decimal)
                else -> listOf(decimal)
            }
        return readings.mapNotNull { it.toBigDecimalOrNull() }.toSet()
    }
}
