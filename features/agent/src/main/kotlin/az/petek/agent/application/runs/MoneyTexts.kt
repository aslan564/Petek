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
 * An amount of money in a text. [readings] is everything its number can mean, none when it is no single price (`10-15 AZN`).
 * [place] covers the number and its currency.
 */
internal class Amount(
    val place: IntRange,
    val readings: Set<BigDecimal>,
) {
    /** What it is when there is only one way to read it. */
    val value: BigDecimal? get() = readings.singleOrNull()
}

/**
 * Finds the amounts of money a text names. A page puts names and prices next to each other, so a number of the name may look
 * like a part of the price: "Phone 15 900 AZN" costs 900 or 15 900. Both are given then, and a check speaks only when there is
 * one. A line, or a cell of a table, never lends its digits to the next one.
 */
internal object MoneyTexts {
    private val CURRENCY =
        Regex(
            "[$€£₼₽₺]|(?<!\\p{L})(?:azn|usd|eur|gbp|rub|try|man|manat|руб\\p{L}{0,3}|tl)(?!\\p{L})\\.?",
            RegexOption.IGNORE_CASE,
        )

    /** Currencies that are words of a language too ("Man 3", "3 man tent"). */
    private val ALSO_WORDS = setOf("man", "try")
    private const val MARKS = ".,'’"
    private const val BLANKS = " \u00a0\u202f"
    private const val GROUP = 3
    private val RANGE_BEFORE = Regex("\\d\\s?[-–—/]\\s?$")
    private val RANGE_AFTER = Regex("^\\s?[-–—]\\s?\\d")
    private val WORD_AFTER = Regex("^\\s*\\p{L}")

    /** Where a number may begin with no doubt: after nothing, after a sign, a quantity's cross, or the word for the price itself. */
    private val CLEAR_BEFORE =
        Regex(
            "(?:^|[\\t\\r\\n:;=|(+−]|(?:^|[\\s\\d])[x×*]|(?<!\\p{L})(?:price|cost|total|sum|from|only|qiymət|qiyməti|məbləğ|cəmi|yekun|" +
                "цена|стоимость|сумма|итого|всего|от|fiyat|fiyatı|tutar|toplam))[$BLANKS]*$",
            RegexOption.IGNORE_CASE,
        )
    private val UNCLEAR_AFTER = Regex("^[$BLANKS](?![x×*])[\\p{L}\\p{N}]")
    private val NEXT_GROUP = Regex("^[$BLANKS]\\d{3}(?:[.,]\\d{1,2})?(?![\\d\\p{L}]|[.,]\\d)")
    private val WHOLE_GROUP = Regex("\\d{3}(?:[.,]\\d{1,2})?")
    private val GROUPED = Regex("[1-9]\\d{0,2}([.,'’])\\d{3}(?:\\1\\d{3})*(?:(?!\\1)[.,](\\d{1,2}))?")
    private val PLAIN = Regex("\\d+(?:[.,]\\d{1,2})?|0[.,]\\d+")

    /** A number beside a currency; [distance] tells how far: attached, on the line, in the next cell, on the next line. */
    private class Beside(
        val place: IntRange,
        val readings: Set<BigDecimal>,
        val distance: Int,
    )

    /** The amounts of [text] that can be read in one way only. */
    fun values(text: String): List<BigDecimal> = amounts(text).mapNotNull { it.value }

    fun amounts(text: String): List<Amount> {
        val signs = CURRENCY.findAll(text).toList()
        val beside = signs.map { sign -> nearest(numberBefore(text, sign), numberAfter(text, sign)).toMutableList() }
        // In "20 AZN 15 AZN" the second currency has only the 15, so the first one's is the 20.
        do {
            val taken = beside.mapNotNull { it.singleOrNull() }
            val freed = beside.filter { it.size > 1 }.any { all -> all.removeAll { one -> taken.any { it.place.meets(one.place) } } }
        } while (freed)
        return signs
            .zip(beside)
            .filter { (_, numbers) -> numbers.isNotEmpty() }
            .map { (sign, numbers) ->
                val all = numbers.map { it.place } + listOf(sign.range)
                Amount(all.minOf { it.first }..all.maxOf { it.last }, readings(text, sign, numbers))
            }.distinctBy { it.place.first }
    }

    private fun IntRange.meets(other: IntRange): Boolean = first <= other.last && other.first <= last

    private fun nearest(vararg numbers: Beside?): List<Beside> {
        val all = numbers.filterNotNull()
        return all.filter { one -> one.distance == all.minOf { it.distance } }
    }

    private fun readings(
        text: String,
        sign: MatchResult,
        numbers: List<Beside>,
    ): Set<BigDecimal> {
        val word = sign.value.lowercase().trimEnd('.') in ALSO_WORDS
        val asWord =
            word && (numbers.any { it.place.first > sign.range.last } || WORD_AFTER.containsMatchIn(text.drop(sign.range.last + 1)))
        // One of two numbers that is no price by itself makes the other one no surer.
        return if (asWord || numbers.any { it.readings.isEmpty() }) emptySet() else numbers.flatMap { it.readings }.toSet()
    }

    private fun distance(gap: String): Int =
        when {
            gap.isEmpty() -> 0
            '\n' in gap -> 3
            '\t' in gap -> 2
            else -> 1
        }

    private fun numberBefore(
        text: String,
        sign: MatchResult,
    ): Beside? {
        val head = text.take(sign.range.first)
        val upTo = head.trimEnd()
        if (upTo.lastOrNull()?.isDigit() != true) return null
        val number = upTo.takeLastWhile { it.isDigit() || it in MARKS }.trimStart { it in MARKS }
        val start = upTo.length - number.length
        val left = head.take(start)
        val attached = left.lastOrNull()?.isLetter() == true && !CLEAR_BEFORE.containsMatchIn(left)
        val ways = if (attached || RANGE_BEFORE.containsMatchIn(left)) emptySet() else withGroupsBefore(left, number)
        return Beside(start until upTo.length, ways, distance(head.drop(upTo.length)))
    }

    /** [number] alone and with the groups of digits in front of it (`15 900`), or only the longest where nothing else can be meant. */
    private fun withGroupsBefore(
        left: String,
        number: String,
    ): Set<BigDecimal> {
        val ways = mutableListOf(number)
        var rest = left
        // Only a number that begins with a whole group can go on to the left.
        while (WHOLE_GROUP.matches(number) && rest.lastOrNull()?.let { it in BLANKS } == true) {
            val group = rest.dropLast(1).takeLastWhile(Char::isDigit)
            if (group.length !in 1..GROUP || group.startsWith("0")) break
            rest = rest.dropLast(1 + group.length)
            ways += group + ways.last()
            if (group.length < GROUP) break
        }
        val sure = ways.size > 1 && CLEAR_BEFORE.containsMatchIn(rest)
        return meanings(if (sure) ways.takeLast(1) else ways)
    }

    private fun numberAfter(
        text: String,
        sign: MatchResult,
    ): Beside? {
        val tail = text.drop(sign.range.last + 1)
        val from = tail.trimStart()
        if (from.firstOrNull()?.isDigit() != true) return null
        val gap = tail.take(tail.length - from.length)
        val number = from.takeWhile { it.isDigit() || it in MARKS }.trimEnd { it in MARKS }
        val ways = mutableListOf(number)
        var rest = from.drop(number.length)
        if (number.length <= GROUP && number.all(Char::isDigit)) {
            while (true) {
                val group = NEXT_GROUP.find(rest)?.value ?: break
                rest = rest.drop(group.length)
                ways += ways.last() + group.drop(1)
            }
        }
        val attached = rest.firstOrNull()?.isLetter() == true && rest.first() !in "x×"
        val sure = ways.size > 1 && !UNCLEAR_AFTER.containsMatchIn(rest)
        val readings =
            if (attached || RANGE_AFTER.containsMatchIn(rest)) emptySet() else meanings(if (sure) ways.takeLast(1) else ways)
        val start = sign.range.last + 1 + gap.length
        return Beside(start until start + from.length - rest.length, readings, distance(gap))
    }

    /** The values of [ways]; none when one of them is no number anybody writes. */
    private fun meanings(ways: List<String>): Set<BigDecimal> {
        val values = ways.map { valueOf(it) ?: return emptySet() }
        return values.toSet()
    }

    /** `1,234.50`, `1.234,50` and `3,5` alike: groups have three digits, a last one of one or two is the fraction. */
    private fun valueOf(number: String): BigDecimal? {
        GROUPED.matchEntire(number)?.let { grouped ->
            val fraction = grouped.groupValues[2]
            val whole = number.dropLast(if (fraction.isEmpty()) 0 else fraction.length + 1).filter(Char::isDigit)
            return (if (fraction.isEmpty()) whole else "$whole.$fraction").toBigDecimal()
        }
        return number.takeIf(PLAIN::matches)?.replace(',', '.')?.toBigDecimal()
    }
}
