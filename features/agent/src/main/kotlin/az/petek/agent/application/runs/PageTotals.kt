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
 * Whether a total a page shows is the sum of the lines above it: `Tea 2 x 3 AZN`, `Sugar 1 x 4 AZN`, `Total: 10 AZN`.
 * It only speaks when the whole sum can be read. One amount that is no such line (delivery, a discount, a tax, a price
 * without its quantity), two totals without a line between them, or an unreadable number leaves the page unjudged: a wrong alarm about money is
 * worse than none.
 */
internal object PageTotals {
    private const val NUMBER = "\\d+(?:[.,\\u00a0\\u202f ]\\d{3})*(?:[.,]\\d{1,2})?(?!\\d)"
    private const val CURRENCY = "(?:[$€£₼₽₺]|\\b(?:azn|usd|eur|gbp|rub|try|man|manat|руб|tl)\\b\\.?)"
    private const val MONEY = "(?:$CURRENCY\\s*($NUMBER)|($NUMBER)\\s*$CURRENCY)"
    private val AMOUNT = Regex(MONEY, RegexOption.IGNORE_CASE)
    private val QUANTITY_FIRST = Regex("(?<![\\d.,])(\\d{1,3})\\s*[x×*]\\s*$MONEY", RegexOption.IGNORE_CASE)
    private val PRICE_FIRST = Regex("$MONEY\\s*[x×*]\\s*(\\d{1,3})(?![\\d.,])", RegexOption.IGNORE_CASE)
    private val TOTAL =
        Regex(
            "^(?:grand total|order total|total|cəmi|yekun|ümumi məbləğ|итого|всего|toplam|genel toplam)\\s*:?\\s*$MONEY$",
            RegexOption.IGNORE_CASE,
        )

    /** What is wrong with the total [visibleText] shows; null when it is right or cannot be judged. */
    fun problem(visibleText: String): String? {
        val lines = visibleText.lines().map { it.trim() }.filter(AMOUNT::containsMatchIn)
        // Several orders on one page: each has its own lines and its own total below them.
        val orders = mutableListOf<Pair<List<String>, String>>()
        var items = emptyList<String>()
        for (line in lines) {
            if (TOTAL.matches(line)) {
                if (items.isEmpty()) return null
                orders += items to line
                items = emptyList()
            } else {
                items = items + line
            }
        }
        if (orders.isEmpty()) return null
        // Lines below the only total belong to it too; below the last of several nobody can say.
        if (items.isNotEmpty()) {
            val (first, total) = orders.singleOrNull() ?: return null
            orders[0] = first + items to total
        }
        val judged = orders.map { (own, total) -> wrong(own, total) ?: return null }
        return judged.firstOrNull { it.isNotEmpty() }
    }

    /** What is wrong with [total] of [items]; empty when it is right, null when it cannot be judged. */
    private fun wrong(
        items: List<String>,
        total: String,
    ): String? {
        val sums = items.map { sumOf(it) ?: return null }
        val shown = AMOUNT.find(total)?.let(::money) ?: return null
        val sum = sums.fold(BigDecimal.ZERO, BigDecimal::add)
        if (sum.compareTo(shown) == 0) return ""
        val lines = items.joinToString("; ")
        return "shows \"$total\", but its ${items.size} line(s) add up to ${plain(sum)} ($lines)"
    }

    /** An amount as people write it: `15`, `3.5`. */
    fun plain(amount: BigDecimal): String = amount.stripTrailingZeros().toPlainString()

    /** Every amount of money [text] names, in order. */
    fun amounts(text: String): List<BigDecimal> = AMOUNT.findAll(text).mapNotNull(::money).toList()

    /** Quantity times price of a line that says both and no other amount. */
    private fun sumOf(line: String): BigDecimal? {
        if (AMOUNT.findAll(line).count() != 1) return null
        val price = AMOUNT.find(line)?.let(::money) ?: return null
        val quantity = QUANTITY_FIRST.find(line)?.groupValues?.get(1) ?: PRICE_FIRST.find(line)?.groupValues?.last()
        return quantity?.toBigDecimalOrNull()?.multiply(price)
    }

    /** `1,234.50`, `1.234,50` and `3,5` alike: a last group of one or two digits is the fraction. */
    private fun money(match: MatchResult): BigDecimal? {
        val text = match.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: return null
        val fraction = Regex("[.,](\\d{1,2})$").find(text)
        val whole = text.substring(0, fraction?.range?.first ?: text.length).filter(Char::isDigit)
        return "$whole.${fraction?.groupValues?.get(1) ?: "0"}".toBigDecimalOrNull()
    }
}
