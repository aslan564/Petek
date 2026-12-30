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

import az.petek.browser.domain.ListCell
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** Which way a list goes. */
internal enum class Way {
    UP,
    DOWN,
    ;

    val opposite: Way get() = if (this == UP) DOWN else UP
}

/**
 * The ways in which a column is in order. Sites sort by rules nobody sees: by a language's alphabet, without regard to
 * capitals, by a surname, by a rank ("low, medium, high") or by the exact time behind a date. A column is out of order only when
 * no rule a site could reasonably have used puts it in this order; words, only when they go up and down at letters that all
 * alphabets agree on ([isBroken]).
 */
internal object ListOrder {
    private const val MIN_VALUES = 3
    private const val MIN_FOR_PINNED = 6
    private const val MAX_PINNED = 2
    private val SPACES = Regex("\\s+")
    private val NO_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val PIECES = Regex("\\d+|\\D+")
    private val ARTICLE = Regex("^(?:the|an?) (?=.)", RegexOption.IGNORE_CASE)
    private const val MAX_LINES = 6
    private const val FIRST_LETTER = 0x10000
    private val AZ = Locale.of("az")

    /** The alphabet itself, which Java's own rules for the language do not follow, and the Latin order with `ə` right after `e`. */
    private val AZERBAIJANI = listOf("abcçdeəfgğhxıijkqlmnoöprsştuüvwyz", "abcçdeəfgğhıijklmnoöpqrsştuüvwxyz")

    /** Columns whose words have a rank of their own, or whose cells hold several values. */
    private val RANKED =
        Regex(
            "priorit|severit|status|state|stage|level|rank|size|importan|urgen|difficult|type|kind|label|tag|month|weekday|grade|" +
                "assignee|reporter|author|owner|created by|assigned|məsul|müəllif|" +
                "исполнител|автор|vacib|prioritet|mərhələ|vəziyyət|səviyyə|ölçü|növ|etiket|ay$|" +
                "приоритет|статус|состояни|уровен|размер|тип|метк|месяц",
            RegexOption.IGNORE_CASE,
        )
    private val VERSION = Regex("version|release|build|\\bip\\b|versiya|buraxılış|верси|выпуск", RegexOption.IGNORE_CASE)

    /** A column of amounts, where `28.02` is no day. */
    private val AMOUNT =
        Regex(
            "(?<!\\p{L})(?:price|cost|amount|total|sum|rating|score|number|no|rate|weight|qty|quantity|points|" +
                "qiymət|məbləğ|cəm|say|reytinq|bal|çəki|nömrə|miqdar|цен|стоим|сумм|итог|рейтинг|оценк|балл|колич|числ|номер|вес|" +
                "fiyat|tutar|toplam|puan|ağırlık|oran|numara|miktar)|[№#%$€₼₽₺]",
            RegexOption.IGNORE_CASE,
        )

    /** The letters every alphabet here has in the same order; `ı`, `ç`, `ə` and others stand in different places. */
    private val AGREED = listOf("abdefhklmnprtvz", "абвгдежзиклмнопрстуфхцчшщъыьэюя")
    private const val DOTTED = "iıIİ"
    private const val MIN_BREAKS = 2
    private const val MAX_NAMES = 3
    private val BLANKS = Regex("\\s+")
    private val RANK_WORDS =
        setOf(
            "low",
            "lowest",
            "medium",
            "normal",
            "high",
            "highest",
            "critical",
            "urgent",
            "major",
            "minor",
            "trivial",
            "blocker",
            "none",
            "xs",
            "s",
            "m",
            "l",
            "xl",
            "xxl",
            "small",
            "large",
            "open",
            "closed",
            "new",
            "done",
            "todo",
            "aşağı",
            "orta",
            "yüksək",
            "kritik",
            "низкий",
            "средний",
            "высокий",
            "критический",
        )

    /** The ways [column] called [name] is in order; empty: in none; null: it cannot be told. */
    fun ways(
        column: List<ListCell>,
        name: String = "",
        language: String = "",
    ): Set<Way>? {
        val cells = column.filterNot { ListValues.isBlank(it.text) && it.exact.isBlank() }
        if (cells.size < MIN_VALUES) return null
        val found = judged(cells, name, language) ?: return null
        // A row or two that stay on top whatever the order, without saying so.
        if (found.isEmpty() && cells.size >= MIN_FOR_PINNED) {
            if ((1..MAX_PINNED).any { judged(cells.drop(it), name, language)?.isNotEmpty() == true }) return null
        }
        return found
    }

    private fun judged(
        cells: List<ListCell>,
        name: String,
        language: String,
    ): Set<Way>? {
        val shown = cells.map { it.text.trim() }
        if (shown.distinct().size < 2 && cells.map { it.exact }.distinct().size < 2) return null
        val found = mutableSetOf<Way>()
        val exact = cells.map { it.exact }.takeIf { all -> all.none(String::isBlank) }
        if (exact != null) {
            val moments = ListValues.dates(exact)
            moments.forEach { found += waysOf(it, naturalOrder()) }
            // The exact moments settle it: what is shown of them says less.
            if (moments.isNotEmpty()) return found
            ListValues.numbers(exact).forEach { found += waysOf(it, naturalOrder()) }
            found += texts(exact, language)
        }
        val lines = shown.map { it.replace(SPACES, " ") }
        val dates = ListValues.dates(lines)
        if (dates.isNotEmpty()) return found + dates.flatMap { waysOf(it, naturalOrder()) }
        val numbers = ListValues.numbers(lines)
        if (ListValues.mayBeDays(lines) && !AMOUNT.containsMatchIn(name) && SortWish.priceWay(name) == null) return found.ifEmpty { null }
        if (numbers.isNotEmpty()) {
            // `1.10` may come after `1.9`, and `007` may be sorted as a word.
            if (VERSION.containsMatchIn(name)) return null
            if (lines.any { it.length > 1 && it.startsWith("0") && it[1].isDigit() }) found += texts(lines, language)
            return found + numbers.flatMap { waysOf(it, naturalOrder()) }
        }
        if (lines.any(ListValues::speaksOfTime)) return found.ifEmpty { null }
        if (speakOfValues(lines)) return null
        if (lines.count { it.first().isDigit() } > lines.size / 2 && lines.any { ListValues.numbers(listOf(it)).isNotEmpty() }) return null
        found += texts(shown, language)
        if (found.isNotEmpty()) return found
        val words = lines.map { it.lowercase() }
        val values = words.distinct().size
        val together = words.zipWithNext().count { (one, next) -> one != next } + 1 == values
        return when {
            // The order of a few values is the site's own; only that equal ones stand together is not.
            values < words.size && together -> null

            values < words.size && shown.none { '\n' in it || ',' in it } -> emptySet()

            RANKED.containsMatchIn(name) || words.all { it in RANK_WORDS } -> null

            (listOf(shown) + listOfNotNull(exact)).any { !isOutOfOrder(it) } -> null

            else -> emptySet()
        }
    }

    /** Whether [lines] hold values no rule here can compare ("Free, $5", "Mar 2025", "3/10"), or values beside plain words. */
    private fun speakOfValues(lines: List<String>): Boolean {
        val values = lines.map { ListValues.isValue(it) }
        return lines.any(ListValues::isHardToCompare) || (values.any { it } && !values.all { it })
    }

    /** The ways [texts] are in order by any of the alphabets and by any part of them people sort by. */
    private fun texts(
        texts: List<String>,
        language: String,
    ): Set<Way> {
        val orders = alphabets(language)
        return readings(texts).flatMap { reading -> orders.flatMap { waysOf(reading, it) } }.toSet()
    }

    /** Whether [texts] are in no order whatever part of them they are sorted by. */
    private fun isOutOfOrder(texts: List<String>): Boolean {
        // A surname may be the second of three words or the third of four; what is shorter goes by its last one.
        val words = texts.map { it.trim().split(BLANKS) }
        val later = (1..MAX_NAMES).map { from -> words.map { (it.drop(from).ifEmpty { listOf(it.last()) }).joinToString(" ") } }
        val last = words.map { it.last() }
        // One given name or two before two surnames: the first of them is the last but one.
        val first = words.map { if (it.size > 2) it.takeLast(2).joinToString(" ") else it.last() }
        return (readings(texts) + later + listOf(last, first)).all(::isBroken)
    }

    /** Whether neighbours in [reading] go up and go down, more than once each, at letters no alphabet disagrees on. */
    private fun isBroken(reading: List<String>): Boolean {
        val steps = reading.zipWithNext(::surely)
        return steps.count { it < 0 } >= MIN_BREAKS && steps.count { it > 0 } >= MIN_BREAKS
    }

    /** Below 0 when [one] comes before [other] in every alphabet, above 0 when after it; 0 when that depends on the alphabet. */
    private fun surely(
        one: String,
        other: String,
    ): Int {
        val (left, right) =
            one.zip(other).firstOrNull { (a, b) -> a != b && (a in DOTTED || b in DOTTED || !a.equals(b, ignoreCase = true)) } ?: return 0
        val letters = AGREED.firstOrNull { left.lowercaseChar() in it && right.lowercaseChar() in it } ?: return 0
        return letters.indexOf(left.lowercaseChar()).compareTo(letters.indexOf(right.lowercaseChar()))
    }

    /** What of [texts] a site may sort by: all of a text, a line of it, a surname, a title without its article. */
    private fun readings(texts: List<String>): List<List<String>> {
        val lines =
            texts.map { text ->
                text
                    .lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .ifEmpty { listOf("") }
            }
        // A cell of a person holds initials, a name and an address: any line all cells have may be the one sorted by.
        val common = lines.minOf { it.size }.coerceAtMost(MAX_LINES)
        val single = (0 until common).flatMap { at -> listOf(lines.map { it[at] }, lines.map { it[it.lastIndex - at] }) }.distinct()
        val parts =
            listOf(lines.map { it.joinToString(" ") }, lines.map { it.maxBy(String::length) }) + single +
                single.flatMap { surnames(it) } + single.map { all -> all.map { it.replace(ARTICLE, "") } }
        val words = parts.map { all -> all.map { it.replace(NO_WORD, " ").trim() } }
        return (parts + words + words.map { all -> all.map { it.replace(" ", "") } }).distinct().filter { it.distinct().size > 1 }
    }

    /** People are sorted by their surnames too, the few with one name by that; a longer text is nobody's name. */
    private fun surnames(names: List<String>): List<List<String>> {
        val gaps = names.map { it.count(' '::equals) }
        val single = gaps.count { it == 0 }
        return if (gaps.all { it <= 2 } &&
            single * MIN_VALUES <= names.size
        ) {
            listOf(names.map { it.substringAfterLast(' ') })
        } else {
            emptyList()
        }
    }

    private fun alphabets(language: String): List<Comparator<String>> {
        val own = listOfNotNull(language.takeIf { it.isNotBlank() }?.let(Locale::forLanguageTag))
        val locales = listOf(Locale.ROOT, Locale.of("az"), Locale.of("ru"), Locale.of("tr")) + own
        val collators = locales.distinct().map { locale -> Collator.getInstance(locale).apply { strength = Collator.PRIMARY } }
        val plain = collators.map { collator -> Comparator<String> { one, other -> collator.compare(one, other) } }
        val all =
            plain + naturalOrder<String>() + compareBy<String> { it.lowercase() } + compareBy<String> { it.uppercase() } +
                AZERBAIJANI.map(::byAlphabet)
        return all + all.map(::natural)
    }

    /** By the places of the letters in [alphabet]; signs come before them, letters it does not have after them or with their plain form. */
    private fun byAlphabet(alphabet: String): Comparator<String> {
        fun place(letter: Char): Int {
            val at = alphabet.indexOf(letter)
            if (at >= 0) return FIRST_LETTER + at
            if (!letter.isLetter()) return letter.code.coerceAtMost(FIRST_LETTER - 1)
            val base = alphabet.indexOf(Normalizer.normalize(letter.toString(), Normalizer.Form.NFD).first())
            return if (base >= 0) FIRST_LETTER + base else FIRST_LETTER + alphabet.length + letter.code
        }

        fun places(text: String) = text.lowercase(AZ).map(::place)
        return Comparator { one, other ->
            val (left, right) = places(one) to places(other)
            left.zip(right).map { (a, b) -> a.compareTo(b) }.firstOrNull { it != 0 } ?: left.size.compareTo(right.size)
        }
    }

    /** `item 9` before `item 10`, the words between the numbers by [order]. */
    private fun natural(order: Comparator<String>): Comparator<String> =
        Comparator { one, other ->
            val (left, right) = PIECES.findAll(one).map { it.value }.toList() to PIECES.findAll(other).map { it.value }.toList()
            left
                .zip(right)
                .map { (a, b) ->
                    if (a[0].isDigit() && b[0].isDigit()) a.toBigInteger().compareTo(b.toBigInteger()) else order.compare(a, b)
                }.firstOrNull { it != 0 } ?: left.size.compareTo(right.size)
        }

    private fun <T> waysOf(
        values: List<T>,
        order: Comparator<in T>,
    ): Set<Way> {
        val steps = values.zipWithNext().map { (one, next) -> order.compare(one, next) }
        return setOfNotNull(Way.UP.takeIf { steps.all { it <= 0 } }, Way.DOWN.takeIf { steps.all { it >= 0 } })
    }
}
