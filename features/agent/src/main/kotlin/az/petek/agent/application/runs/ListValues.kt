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
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * Reads the numbers and dates of one column as people write them. A column can often be read in two ways (`1.234`, `03/04/2025`):
 * every way in which all of its texts can be read is given, and a check speaks only when it holds in none of them.
 */
internal object ListValues {
    private val BLANK = setOf("", "-", "–", "—", "n/a", "na", "none", "null", "yoxdur", "yok", "нет", "…", "...")
    private val NUMBER =
        Regex(
            "^(?:[#№~≈+]|(?<sign>[-−(]))?\\s*(?<before>[$€£₼₽₺¥₴₸]|(?:usd|eur|azn|gbp|rub|try|us\\$)\\b)?\\s*(?<minus>[-−])?" +
                "(?<number>\\d{1,3}(?:[ .,'’]\\d{3})+(?:[.,]\\d+)?|\\d+(?:[.,]\\d+)?)\\s*(?<unit>[^\\d\\s][^\\d]{0,14})?$",
            RegexOption.IGNORE_CASE,
        )

    /** The blanks between the thousands of a number a browser wrote: `1 250 ₽`. */
    private val NO_BREAK = Regex("[\\u00a0\\u202f]")
    private val SIZES =
        mapOf("b" to 0, "byte" to 0, "k" to 1, "kb" to 1, "kib" to 1, "m" to 2, "mb" to 2, "mib" to 2, "gb" to 3, "gib" to 3, "tb" to 4)

    /** The same letters of a count or a price: `1.2B` is a billion. */
    private val COUNTS = mapOf("" to 0, "k" to 1, "m" to 2, "b" to 3)
    private val THOUSAND = BigDecimal(1000)
    private val KIBI = BigDecimal(1024)

    private const val TIME =
        "(?:,?\\s+(?:at |в |saat )?(?<hour>\\d{1,2}):(?<minute>\\d{2})(?::(?<second>\\d{2}))?" +
            "\\s*(?<half>[ap]\\.?m\\.?)?)?"
    private const val WEEKDAY = "(?:\\p{L}{2,12}\\.?,\\s*)?"
    private val YEAR_FIRST = Regex("^(?<year>\\d{4})[-./](?<month>\\d{1,2})[-./](?<day>\\d{1,2})$TIME$", RegexOption.IGNORE_CASE)
    private val YEAR_LAST =
        Regex("^$WEEKDAY(?<one>\\d{1,2})[-./](?<two>\\d{1,2})[-./](?<year>\\d{4}|\\d{2})$TIME$", RegexOption.IGNORE_CASE)
    private val DAY_NAMED =
        Regex(
            "^$WEEKDAY(?<day>\\d{1,2})\\.?[\\s-]+(?<name>\\p{L}{3,12})\\.?,?[\\s-]+" +
                "(?<year>\\d{4})(?:\\s*(?:г\\.?|il))?$TIME$",
            RegexOption.IGNORE_CASE,
        )
    private val NAMED_DAY =
        Regex("^$WEEKDAY(?<name>\\p{L}{3,12})\\.?\\s+(?<day>\\d{1,2})(?:st|nd|rd|th)?,?\\s+(?<year>\\d{4})$TIME$", RegexOption.IGNORE_CASE)
    private val MONTHS =
        listOf(
            listOf("jan", "yan", "янв", "oca"),
            listOf("feb", "fev", "фев", "şub"),
            listOf("mar", "мар"),
            listOf("apr", "апр", "nis"),
            listOf("may", "май", "мая"),
            listOf("jun", "iyn", "i̇yn", "июн", "haz"),
            listOf("jul", "iyl", "i̇yl", "июл", "tem"),
            listOf("aug", "avq", "авг", "ağu"),
            listOf("sep", "sen", "сен", "eyl"),
            listOf("oct", "okt", "окт", "eki"),
            listOf("nov", "noy", "ноя", "kas"),
            listOf("dec", "dek", "дек", "ara"),
        )
    private val TIMELIKE =
        Regex(
            "\\bago\\b|\\b(?:just )?now\\b|yesterday|today|tomorrow|\\blast (?:week|month|year)\\b|\\bin \\d+ \\p{L}+$|" +
                "əvvəl|dünən|bugün|bu gün|sabah|indicə|(?<!\\p{L})(?:önce|dün|yarın)(?!\\p{L})|назад|вчера|" +
                "сегодня|только что|\\d{1,2}:\\d{2}|" +
                "\\b(?:\\d+|an?|one|this|next) (?:second|minute|hour|day|week|month|year)s?\\b|" +
                "(?<!\\p{L})(?:gün|saat|dəqiqə|həftə|dakika|hafta|(?:дн(?:я|ей|и)?|день|час(?:а|ов)?|мин(?:ут\\p{L}{0,2})?)(?!\\p{L}))|" +
                "^\\d+ ?(?:s|sec|m|min|h|hr|d|w|mo|y)(?: \\d+ ?\\p{L}+)*$",
            RegexOption.IGNORE_CASE,
        )
    private val DAY_ONLY = Regex("^(?:(\\p{L}{3,9})\\.? \\d{1,2}|\\d{1,2} (\\p{L}{3,9})\\.?)$")

    /** A name of a month or a weekday, as a whole word. */
    private val CALENDAR =
        Regex(
            "(?<!\\p{L})(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|" +
                "nov(?:ember)?|dec(?:ember)?|yan(?:var)?|fev(?:ral)?|mart|aprel|iyun|iyul|avq(?:ust)?|sen(?:tyabr)?|okt(?:yabr)?|" +
                "noy(?:abr)?|dek(?:abr)?|янв(?:ар[ья])?|фев(?:рал[ья])?|март?а?|апр(?:ел[ья])?|ма[йя]|июн[ья]?|июл[ья]?|авг(?:уста?)?|" +
                "сент?(?:ябр[ья])?|окт(?:ябр[ья])?|ноя(?:бр[ья])?|дек(?:абр[ья])?|oca(?:k)?|şub(?:at)?|nis(?:an)?|mayıs|haz(?:iran)?|" +
                "tem(?:muz)?|ağu(?:stos)?|eyl(?:ül)?|eki(?:m)?|kas(?:ım)?|ara(?:lık)?|" +
                "mon(?:day)?|tues?(?:day)?|wed(?:nesday)?|thu(?:rs?(?:day)?)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?|bazar(?: ertəsi)?|" +
                "çərşənbə|cümə|şənbə|пн|вт|ср|чт|пт|сб|вс|понедельник|вторник|сред[ау]|четверг|пятниц[ау]|суббот[ау]|воскресенье|" +
                "pazar(?:tesi)?|pzt|sal(?:ı)?|çar(?:şamba)?|per(?:şembe)?|cum(?:a(?:rtesi)?)?|cmt|paz)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    private const val CURRENCY = "(?:[$€£₼₽₺¥₴₸]|(?<!\\p{L})(?:usd|eur|azn|gbp|rub|try|manat|руб|tl)(?!\\p{L}))"
    private val MONEY = Regex("$CURRENCY\\s*\\d|\\d\\s*$CURRENCY", RegexOption.IGNORE_CASE)
    private val AMOUNT = Regex("(?:$CURRENCY\\s*)?[-−]?\\d[\\d.,'’ ]*(?:$CURRENCY\\.?)?", RegexOption.IGNORE_CASE)
    private val SHARE = Regex("^\\d+(?:[.,]\\d+)?\\s*/\\s*\\d+(?:[.,]\\d+)?$")

    /** A sentence that names a day or a price is still a sentence. */
    private const val MOST_WORDS = 6

    /** Whether [text] is a number or a full date by itself. */
    fun isValue(text: String): Boolean = numbers(listOf(text)).isNotEmpty() || dates(listOf(text)).isNotEmpty()

    /** How many prices [text] names. */
    fun prices(text: String): Int = MONEY.findAll(text).count()

    /** Whether [text] is a number, or a price, and nothing else: no `$50K`, no `1.2 MB`, no `#1004`, whose digits are not what it says. */
    fun isAmount(text: String): Boolean = AMOUNT.matches(text.replace(NO_BREAK, " ").trim())

    /** Whether [text] is a value whose place among others is not known for sure: a month, a weekday, a price, "3/10". */
    fun isHardToCompare(text: String): Boolean {
        val said = text.trim()
        if (SHARE.matches(said)) return true
        if (said.split(' ').size > MOST_WORDS) return false
        if (MONEY.containsMatchIn(said)) return true
        val name = CALENDAR.find(said) ?: return false
        return name.value.length == said.length || said.any(Char::isDigit)
    }

    private val DAY_AND_MONTH = Regex("^(\\d{1,2})\\.(\\d{2})\\.?$")

    /** Whether all of [texts] may as well be days without a year ("28.02", "01.03") as numbers with a fraction. */
    fun mayBeDays(texts: List<String>): Boolean =
        texts.all { text ->
            DAY_AND_MONTH.matchEntire(text.trim())?.destructured?.let { (day, month) -> day.toInt() in 1..31 && month.toInt() in 1..12 } ==
                true
        }

    fun isBlank(text: String): Boolean = text.trim().lowercase() in BLANK

    /** Whether [text] speaks of time in a way that cannot be put in order for sure: "2 days ago", "Mar 3". */
    fun speaksOfTime(text: String): Boolean =
        TIMELIKE.containsMatchIn(text.trim()) ||
            DAY_ONLY
                .matchEntire(text.trim())
                ?.groupValues
                .orEmpty()
                .drop(1)
                .any { it.isNotEmpty() && monthOf(it) > 0 }

    /** From 1; 0 when [name] is no month. */
    private fun monthOf(name: String): Int = MONTHS.indexOfFirst { names -> names.any(name.lowercase()::startsWith) } + 1

    /** The numbers of [texts], once for each way to read their signs; empty when one is no number or they count different things. */
    fun numbers(texts: List<String>): List<List<BigDecimal>> {
        val parts = texts.map { NUMBER.matchEntire(it.replace(NO_BREAK, " ").trim()) ?: return emptyList() }
        if (parts.map { it.part("before").lowercase() }.distinct().size > 1) return emptyList()
        val units = parts.map { unit(it.part("unit")) }
        val sized = units.distinct().size > 1
        if (sized && units.any { it.isNotEmpty() && it !in SIZES }) return emptyList()
        val scales = if (sized) scales(units.toSet(), money = parts.first().part("before").isNotEmpty()) else listOf { _ -> BigDecimal.ONE }
        return listOf('.', ',')
            .flatMap { point ->
                val values =
                    parts.map { part ->
                        val value = decimal(part.part("number"), point) ?: return@flatMap emptyList()
                        if (part.part("sign").isNotEmpty() || part.part("minus").isNotEmpty()) value.negate() else value
                    }
                scales.map { scale -> values.zip(units).map { (value, unit) -> value * scale(unit) } }
            }.distinct()
    }

    /** What the [units] of one column may multiply by: sizes by 1000 or 1024, counts and [money] by thousands, where `b` is a billion. */
    private fun scales(
        units: Set<String>,
        money: Boolean,
    ): List<(String) -> BigDecimal> {
        val counts = { unit: String -> THOUSAND.pow(COUNTS[unit] ?: 0) }
        val sizes = listOf(THOUSAND, KIBI).map { step -> { unit: String -> step.pow(SIZES[unit] ?: 0) } }
        return when {
            !COUNTS.keys.containsAll(units) -> sizes
            money -> listOf(counts)
            else -> sizes + counts
        }
    }

    private fun unit(text: String): String {
        val unit = text.trim().trimEnd(')', '.').lowercase()
        return if (unit.length > 2) unit.removeSuffix("s") else unit
    }

    /** [text] with [point] before its fraction; null when its other sign does not stand between groups of three. */
    private fun decimal(
        text: String,
        point: Char,
    ): BigDecimal? {
        val whole = text.substringBeforeLast(point)
        val fraction = if (point in text) text.substringAfterLast(point) else ""
        if (point in whole && point in text) return null
        val groups = whole.split(' ', '.', ',', '\'', '’')
        if (groups.size > 1 && (groups.first().length > 3 || groups.drop(1).any { it.length != 3 })) return null
        if (fraction.any { !it.isDigit() }) return null
        return "${groups.joinToString("")}.${fraction.ifEmpty { "0" }}".toBigDecimalOrNull()
    }

    /** The moments of [texts] in seconds, once for each way to read them; empty when one is no full date. */
    fun dates(texts: List<String>): List<List<Long>> =
        listOf(true, false).mapNotNull { dayFirst -> texts.map { date(it.trim(), dayFirst) ?: return@mapNotNull null } }.distinct()

    private fun date(
        text: String,
        dayFirst: Boolean,
    ): Long? {
        runCatching { OffsetDateTime.parse(text.replaceFirst(' ', 'T')) }.getOrNull()?.let { return it.toEpochSecond() }
        runCatching { LocalDateTime.parse(text.replaceFirst(' ', 'T')) }.getOrNull()?.let { return it.toEpochSecond(ZoneOffset.UTC) }
        val said = text.replace(Regex("\\s+"), " ")
        YEAR_FIRST.matchEntire(said)?.let { return it.moment(it.part("month").toInt(), it.part("day").toInt()) }
        YEAR_LAST.matchEntire(said)?.let {
            val (one, two) = it.part("one").toInt() to it.part("two").toInt()
            return if (dayFirst) it.moment(two, one) else it.moment(one, two)
        }
        val named = DAY_NAMED.matchEntire(said) ?: NAMED_DAY.matchEntire(said) ?: return null
        val month = monthOf(named.part("name"))
        return if (month == 0) null else named.moment(month, named.part("day").toInt())
    }

    private fun MatchResult.moment(
        month: Int,
        day: Int,
    ): Long? {
        val year = part("year").toInt().let { if (it < 100) 2000 + it else it }
        val hour = part("hour").toIntOrNull()
        val half = part("half").lowercase()
        val clock =
            when {
                hour == null -> 0
                half.startsWith("p") && hour < 12 -> hour + 12
                half.startsWith("a") && hour == 12 -> 0
                else -> hour
            }
        return try {
            val time = LocalTime.of(clock, part("minute").toIntOrNull() ?: 0, part("second").toIntOrNull() ?: 0)
            LocalDate.of(year, month, day).atTime(time).toEpochSecond(ZoneOffset.UTC)
        } catch (_: DateTimeException) {
            null
        }
    }

    private fun MatchResult.part(name: String): String = groups[name]?.value.orEmpty()
}
