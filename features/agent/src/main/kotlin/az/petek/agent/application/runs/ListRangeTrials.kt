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
 * What `list_checks` types into a pair of fields for the least and the most: whole numbers between those the list shows, then the
 * same two turned round, then a number written with a comma between its thousands. The rows have to obey the numbers. Nothing is
 * judged where a page may mean something else by them: a column of `$50K`, a card with two prices, fields that rewrite what was
 * typed.
 */
internal class ListRangeTrials(
    private val driver: ListDriver,
    private val base: ListView,
    private val journal: ListJournal,
) {
    /** The numbers of one kind that the rows show: a column of a table, or the price of a card. */
    private class Numbers(
        val name: String,
        private val textOf: (ListRow) -> String?,
    ) {
        /** The numbers of [view], leaving out rows without one; null when one is no plain amount or can be read in two ways. */
        fun of(view: ListView): List<BigDecimal>? {
            val texts = view.rows.mapNotNull(textOf).filterNot(ListValues::isBlank)
            if (!texts.all(ListValues::isAmount)) return null
            // "20.5" and "20.50" are one number.
            return if (texts.isEmpty()) emptyList() else ListValues.numbers(texts).singleOrNull()?.map { it.stripTrailingZeros() }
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
                .filter { base.column(it) != null }
                .map { index -> Numbers(base.facts.columns[index].text) { row -> row.cells.getOrNull(index)?.text } }
        val price =
            Numbers(PRICE) { row ->
                row.leaves
                    .singleOrNull { ListValues.prices(it) == 1 }
                    ?.takeIf { ListValues.prices(row.text) == 1 && !BEGINS.containsMatchIn(row.text) }
            }
        return (columns + listOfNotNull(price.takeIf { base.facts.columns.isEmpty() }))
            .filter { kind -> kind.name.isNotBlank() && (kind.of(base)?.distinct()?.size ?: 0) >= LEAST_NUMBERS }
    }

    private suspend fun ranges(): List<ListFinding> {
        driver.start()
        return driver
            .ranges()
            .mapNotNull { range -> kindOf(range)?.let { range to it } }
            // Two pairs for one heading cannot both be about it.
            .let { pairs -> pairs.filter { pair -> pairs.count { it.second.name == pair.second.name } == 1 } }
            .take(MOST_RANGES)
            .flatMap { (range, kind) -> judged(range, kind) }
    }

    /** The numbers [range] is for: only where it names all of one heading. "Price per metre" is about something else than "Price". */
    private fun kindOf(range: RangeFilter): Numbers? {
        if (range.name.isBlank()) return null
        if (base.facts.columns.isEmpty()) return numbers().singleOrNull()?.takeIf { range.name in PRICES }

        fun words(text: String) =
            text
                .lowercase()
                .split(NO_WORD)
                .filter { it.isNotEmpty() && it !in CURRENCIES }
                .joinToString(" ")
        return numbers().singleOrNull { words(it.name) == range.name }
    }

    private suspend fun judged(
        range: RangeFilter,
        kind: Numbers,
    ): List<ListFinding> {
        val before = kind.of(base).orEmpty().sorted()
        // Whole numbers alone are written alike everywhere: no field takes a point for a comma, or drops it.
        val asked =
            Range(
                before[before.size / 4].setScale(0, RoundingMode.FLOOR),
                before[before.size * 3 / 4].setScale(0, RoundingMode.CEILING),
            )
        if (asked.least.signum() < 0 || asked.least >= asked.most || before.none(asked::leavesOut)) return emptyList()
        val straight =
            narrowed(range, asked.least.toPlainString() to asked.least, asked.most.toPlainString() to asked.most) ?: return emptyList()
        // A page that shows the same as before may not have applied anything.
        if (straight.texts() == base.texts() || driver.refuses()) return emptyList()
        val numbers = kind.of(straight) ?: return emptyList()
        val said = "'${kind.name}' from ${asked.least.toPlainString()} to ${asked.most.toPlainString()}"
        journal.judged += said
        val wrong = numbers.filter(asked::leavesOut)
        if (wrong.isNotEmpty()) {
            return listOf(finding(kind, "$said shows ${wrong.size} rows outside of that, as one of ${wrong.first().said()}"))
        }
        // By their numbers and not by their rows: a link may carry the filter, a row its place in the list.
        val missing = before.filter(asked::holds).toMutableList().also { rest -> numbers.forEach(rest::remove) }
        if (missing.isNotEmpty() && straight.isWhole(driver.most)) {
            return listOf(finding(kind, "$said leaves out ${missing.size} rows that belong there, as one of ${missing.first().said()}"))
        }
        return listOfNotNull(turned(range, kind, asked, straight), thousands(range, kind, before))
    }

    private fun finding(
        kind: Numbers,
        text: String,
    ) = ListFinding("range ${kind.name}", text, ruled = false)

    /** The end before the beginning: nothing fits, so the page shows nothing, refuses it or shows that it turned the two round. */
    private suspend fun turned(
        range: RangeFilter,
        kind: Numbers,
        asked: Range,
        straight: ListView,
    ): ListFinding? {
        if (straight.ids.isEmpty()) return null
        val view =
            narrowed(range, asked.most.toPlainString() to asked.most, asked.least.toPlainString() to asked.least, emptied = false)
                ?: return null
        if (driver.refuses()) return null
        journal.judged += "a range that ends before it begins"
        if (view.texts() != straight.texts()) return null
        return ListFinding(
            "turned range ${kind.name}",
            "'${kind.name}' from ${asked.most.toPlainString()} to ${asked.least.toPlainString()}, which ends before it begins, is taken " +
                "without a word and shows the ${view.ids.size} rows from ${asked.least.toPlainString()} to ${asked.most.toPlainString()}",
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
        before: List<BigDecimal>,
    ): ListFinding? {
        if (!range.takesText || !isEnglish) return null
        val cut = before[before.size / 2].setScale(0, RoundingMode.FLOOR)
        if (cut < BigDecimal.ONE || cut >= THOUSAND || before.last() >= cut * THOUSAND) return null
        val typed = "${cut.toPlainString()},000"
        val view = narrowed(range, typed to cut * THOUSAND, "" to null) ?: return null
        // What is shown unchanged may be a refusal.
        if (driver.refuses() || view.texts() == base.texts()) return null
        val numbers = kind.of(view) ?: return null
        journal.judged += "a number written '$typed'"
        if (numbers.isEmpty() || numbers.any { it < cut || it >= cut * THOUSAND }) return null
        return ListFinding(
            "thousands ${kind.name}",
            "'${kind.name}' from '$typed' is read as from ${cut.toPlainString()}: it shows ${view.ids.size} rows, as one of ${numbers.min().said()}",
            ruled = false,
        )
    }

    /**
     * The list between two numbers, each as it is typed and what it is; null when the fields say afterwards that they mean others,
     * or nothing says it any more. [emptied]: a page that empties both fields is believed to have taken them.
     */
    private suspend fun narrowed(
        range: RangeFilter,
        least: Pair<String, BigDecimal?>,
        most: Pair<String, BigDecimal?>,
        emptied: Boolean = true,
    ): ListView? {
        val start = driver.start()
        val now = same(range) ?: return null
        val view = driver.narrow(now, least.first, most.first, start) ?: return null
        if (ShownList.pathOf(view.address) != ShownList.pathOf(base.address) || (view.facts.lost && !view.facts.saysNone)) return null
        val after = same(range) ?: return null
        val left = driver.typedIn(after.least).orEmpty()
        val right = driver.typedIn(after.most).orEmpty()
        if (left.isBlank() && right.isBlank()) return view.takeIf { emptied }
        return view.takeIf { says(left, least.second) && says(right, most.second) }
    }

    /** [range] as it stands on the page now: in its place, or under its name. */
    private suspend fun same(range: RangeFilter): RangeFilter? {
        val all = driver.ranges().filter { it.name == range.name }
        return all.firstOrNull { it.least == range.least && it.most == range.most } ?: all.singleOrNull()
    }

    /** Whether [text], which stands in a field, is [number], or nothing when none was asked. */
    private fun says(
        text: String,
        number: BigDecimal?,
    ): Boolean = if (number == null) text.isBlank() else ListValues.numbers(listOf(text)).any { it.single().compareTo(number) == 0 }

    private fun ListView.texts() = rows.map { it.text }

    private fun BigDecimal.said() = stripTrailingZeros().toPlainString()

    private companion object {
        const val LEAST_ROWS = 4
        const val LEAST_NUMBERS = 4
        const val MOST_RANGES = 2
        const val PRICE = "price"
        val THOUSAND: BigDecimal = BigDecimal(1000)
        val NO_WORD = Regex("[^\\p{L}\\p{N}]+")
        val PRICES = setOf("price", "prices", "qiymət", "qiyməti", "qiymətlər", "цена", "цены", "fiyat", "fiyatı")
        val CURRENCIES = setOf("usd", "eur", "azn", "gbp", "rub", "try", "tl", "manat", "руб")

        /** The price a card begins at: other kinds of the same thing cost more. */
        val BEGINS =
            Regex(
                "(?<!\\p{L})(from|starting|starts|begins|as low as|up to|başlayan|başlayır|itibarən|от|до|başlayan)(?!\\p{L})|" +
                    "\\d\\s*(\\+|[$€£₼₽₺]?\\s*['’-]?(dan|dən|den|tan|tən|ten)(?!\\p{L}))",
                RegexOption.IGNORE_CASE,
            )
    }
}
