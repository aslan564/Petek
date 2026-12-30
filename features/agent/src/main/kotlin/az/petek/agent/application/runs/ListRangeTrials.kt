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

import az.petek.browser.domain.ListRow
import az.petek.browser.domain.RangeFilter
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * What `list_checks` types into a pair of fields for the least and the most: numbers the list itself shows, then the same two
 * turned round, then a number written with a comma between its thousands. The rows have to obey the numbers.
 */
internal class ListRangeTrials(
    private val driver: ListDriver,
    private val base: ListView,
    private val journal: ListJournal,
    /** Brings the fields up where the list as it opens does not show them yet. */
    private val open: suspend () -> ListView? = { driver.start() },
) {
    /** The numbers of one kind that the rows show: a column of a table, or the price of a card. */
    private inner class Numbers(
        val name: String,
        private val textOf: (ListRow) -> String?,
    ) {
        /** The numbers of [view] by its rows; a row without one is left out, null when one cannot be read for sure. */
        fun of(view: ListView): Map<String, BigDecimal>? {
            val texts =
                view.rows.map { ListView.idOf(it) to textOf(it) }.filterNot { (_, text) ->
                    text == null || ListValues.isBlank(text)
                }
            val readings = ListValues.numbers(texts.map { it.second!! })
            // "1,350" is one number in English and another in many languages.
            val sure = readings.singleOrNull() ?: readings.firstOrNull()?.takeIf { isEnglish }
            return sure?.let { numbers -> texts.map { it.first }.zip(numbers).toMap() }
        }
    }

    private class Range(
        val least: BigDecimal,
        val most: BigDecimal,
    ) {
        /** A number the list shows is rounded, so one that differs in its last place alone may be the edge itself. */
        fun leavesOut(number: BigDecimal): Boolean = number < least - lastPlace(number) || number > most + lastPlace(number)

        fun holds(number: BigDecimal): Boolean = number > least + lastPlace(number) && number < most - lastPlace(number)

        private fun lastPlace(number: BigDecimal): BigDecimal =
            BigDecimal.ONE.movePointLeft(number.stripTrailingZeros().scale().coerceAtLeast(0))
    }

    private val isEnglish = base.facts.language.startsWith("en", ignoreCase = true)

    fun all(checks: Set<String>): List<ListTrial> =
        if (ListChecksRunFunction.FILTER in checks && base.rows.size >= LEAST_ROWS && numbers().isNotEmpty()) {
            listOf(ListTrial("a range of numbers", ::ranges))
        } else {
            emptyList()
        }

    private fun numbers(): List<Numbers> {
        val columns =
            base.facts.columns.indices
                .filter {
                    base.facts.columns[it]
                        .text
                        .isNotBlank() && base.column(it) != null
                }.map { index -> Numbers(base.facts.columns[index].text) { row -> row.cells.getOrNull(index)?.text } }
        val prices =
            if (base.facts.columns.isEmpty()) {
                listOf(
                    Numbers(PRICE) { row -> row.leaves.singleOrNull(MONEY::containsMatchIn) },
                )
            } else {
                emptyList()
            }
        return (columns + prices).filter { kind -> kind.of(base).let { it != null && it.values.distinct().size >= LEAST_NUMBERS } }
    }

    private suspend fun ranges(): List<ListFinding> {
        if (open() == null) return emptyList()
        return driver
            .ranges()
            .mapNotNull { range -> kindOf(range)?.let { range to it } }
            .take(MOST_RANGES)
            .flatMap { (range, kind) -> judged(range, kind) }
    }

    /** The numbers [range] is for: only the ones it names, and only when it names one kind. */
    private fun kindOf(range: RangeFilter): Numbers? {
        fun words(text: String) = " " + text.lowercase().split(NO_WORD).joinToString(" ") + " "
        val said = words(range.name)
        val named =
            numbers().filter { kind ->
                if (kind.name == PRICE) PRICES.containsMatchIn(range.name) else words(kind.name).let { it.isNotBlank() && it in said }
            }
        return named.singleOrNull()
    }

    private suspend fun judged(
        range: RangeFilter,
        kind: Numbers,
    ): List<ListFinding> {
        val shown =
            kind
                .of(base)
                ?.values
                ?.distinct()
                ?.sorted() ?: return emptyList()
        val asked = Range(shown[shown.size / 4], shown[shown.size * 3 / 4])
        val straight = narrowed(range, asked.least.toPlainString(), asked.most.toPlainString()) ?: return emptyList()
        // A page that shows the same as before may not have applied anything.
        if (straight.ids == base.ids) return emptyList()
        val said = "'${kind.name}' from ${asked.least.said()} to ${asked.most.said()}"
        val numbers = if (straight.ids.isEmpty()) emptyMap() else kind.of(straight) ?: return emptyList()
        journal.judged += said
        val wrong = numbers.filterValues(asked::leavesOut)
        if (wrong.isNotEmpty()) {
            val one = wrong.values.first().said()
            return listOf(ListFinding("range ${kind.name}", "$said shows ${wrong.size} rows outside of that, as one of $one"))
        }
        val missing =
            if (straight.isWhole(driver.most)) {
                kind.of(base).orEmpty().filter { (id, number) ->
                    asked.holds(number) && id !in straight.ids
                }
            } else {
                emptyMap()
            }
        if (missing.isNotEmpty()) {
            val one = missing.values.first().said()
            return listOf(ListFinding("range ${kind.name}", "$said leaves out ${missing.size} rows that belong there, as one of $one"))
        }
        return listOfNotNull(turned(range, kind, asked, straight), thousands(range, kind, shown))
    }

    /** The end before the beginning: nothing fits, so the page shows nothing, refuses it or shows that it turned the two round. */
    private suspend fun turned(
        range: RangeFilter,
        kind: Numbers,
        asked: Range,
        straight: ListView,
    ): ListFinding? {
        if (straight.ids.isEmpty()) return null
        val view = narrowed(range, asked.most.toPlainString(), asked.least.toPlainString()) ?: return null
        journal.judged += "a range that ends before it begins"
        if (view.ids.isEmpty() || view.ids != straight.ids) return null
        if (driver.typedIn(range.least)?.toBigDecimalOrNull()?.compareTo(asked.least) == 0) return null
        return ListFinding(
            "turned range ${kind.name}",
            "'${kind.name}' from ${asked.most.said()} to ${asked.least.said()}, which ends before it begins, is taken without a word and " +
                "shows the ${view.ids.size} rows from ${asked.least.said()} to ${asked.most.said()}",
            ruled = false,
        )
    }

    /**
     * "50,000" as the least of a list that ends before it: a page that stops reading at the comma shows what is above 50. Only on
     * an English page, elsewhere the comma may begin a fraction.
     */
    private suspend fun thousands(
        range: RangeFilter,
        kind: Numbers,
        shown: List<BigDecimal>,
    ): ListFinding? {
        if (!range.takesText || !isEnglish) return null
        val cut = shown[shown.size / 2].setScale(0, RoundingMode.DOWN)
        if (cut < BigDecimal.ONE || cut >= THOUSAND || shown.last() >= cut * THOUSAND) return null
        val typed = "${cut.toPlainString()},000"
        val view = narrowed(range, typed, "") ?: return null
        journal.judged += "a number written '$typed'"
        // What is shown unchanged may be a refusal.
        if (view.ids.isEmpty() || view.ids == base.ids) return null
        val numbers = kind.of(view)?.values ?: return null
        if (numbers.isEmpty() || numbers.any { it < cut || it >= cut * THOUSAND }) return null
        return ListFinding(
            "thousands ${kind.name}",
            "'${kind.name}' from '$typed' is read as from ${cut.toPlainString()}: it shows ${view.ids.size} rows, as one of ${numbers.min().said()}",
            ruled = false,
        )
    }

    private suspend fun narrowed(
        range: RangeFilter,
        least: String,
        most: String,
    ): ListView? {
        val start = open() ?: return null
        val now = driver.ranges().firstOrNull { it.name == range.name } ?: return null
        val view = driver.narrow(now, least, most, start) ?: return null
        return view.takeIf { ShownList.pathOf(it.address) == ShownList.pathOf(base.address) && (!it.facts.lost || it.facts.saysNone) }
    }

    private fun BigDecimal.said() = stripTrailingZeros().toPlainString()

    private companion object {
        const val LEAST_ROWS = 4
        const val LEAST_NUMBERS = 4
        const val MOST_RANGES = 2
        const val PRICE = "price"
        val THOUSAND: BigDecimal = BigDecimal(1000)
        val NO_WORD = Regex("[^\\p{L}\\p{N}]+")
        val MONEY =
            Regex("^\\s*(?:[$€£₼₽₺]\\s*\\d[\\d.,  ]*|\\d[\\d.,  ]*\\s*(?:[$€£₼₽₺]|azn|manat|usd|eur))\\s*$", RegexOption.IGNORE_CASE)
        val PRICES = Regex("(?<!\\p{L})(price|cost|qiymət|цен[аы]|fiyat)", RegexOption.IGNORE_CASE)
    }
}
