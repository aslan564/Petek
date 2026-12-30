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

package az.petek.browser.domain

import java.time.LocalDate

/** What the example a field shows while it is empty (its placeholder) says about the value it takes. */
object FieldExample {
    private const val DIGITS = "1234567890"
    private const val LONGEST = 100

    /** "e.g. 95", "Məsələn: 95". */
    private val SUCH_AS =
        Regex(
            "^(?:for example|example|such as|e\\. ?g\\.?|eg|ex|məsələn|məs|например|напр|örneğin|örnek|örn|mesela)(?!\\p{L})[\\s.:,]*",
            RegexOption.IGNORE_CASE,
        )

    /** `NNNN-NNNN-NNNN`, `XXX XXX`: how the digits stand, not which. */
    private val OPEN = Regex("[NXx#_\\d][NXx#_\\d .-]*+")
    private const val OPEN_SIGNS = "NXx#_"
    private const val FEWEST_OPEN = 3
    private val ZEROS = Regex("0{4,}+(?:[ -]0{2,}+)*+")

    /** `1001-2002-9999`, `12-3456789`, `1234 5678`, `12345678`: a code; "100-500" and "2020-2021" are from one number to another. */
    private val GROUPED =
        Regex("\\d{2,}+(?:-\\d{2,}+){2,}+|\\d{4,}+-\\d{4,}+|\\d{2,3}-\\d{5,}+|\\d{5,}+-\\d{2,3}|\\d{4}(?: \\d{4})++|\\d{8,}+")
    private val YEARS = Regex("(?:19|20)\\d\\d(?:-(?:19|20)\\d\\d)?")
    private const val ROUND = "0000"
    private const val SHORTEST = 3

    /** `1,250.50`, `95`: a sum or a count. */
    private val NUMBER = Regex("\\d(?:[\\d .,-]*\\d)?")

    /** `2026-01-31`, `31.12.2026`, `12/31/2026`. */
    private val YEAR_FIRST = Regex("(?:19|20)\\d\\d([-./ ])\\d\\d?\\1\\d\\d?")
    private val YEAR_LAST = Regex("\\d\\d?([-./ ])(\\d\\d?)\\1(?:19|20)\\d\\d")
    private const val MONTHS = 12

    private val TELEPHONE =
        Regex("0\\d[\\d ().-]{6,14}|\\(?\\d{3}\\)?[ .-]\\d{3}[ .-]\\d{2}[ .-]?\\d{2}|\\+\\d[\\d() .xX#_-]{6,}|\\(\\d{3}\\)[\\d .xX#_-]{6,}")
    private const val FEWEST_OF_TELEPHONE = 9
    private const val LONGEST_KEPT = 6

    /** Its day is no month, so the order of a date stays readable. */
    private val NOBODYS_DAY = LocalDate.of(2001, 2, 28)
    private const val NOBODYS_TELEPHONE = "+1 (555) 000-0000"

    /** "5 digits", "6-digit code", "6 rəqəmli kod", "16 haneli", "6-значный код". */
    private val HOW_MANY = Regex("(?<!\\d)(\\d{1,2})[ -]?(?:digits?(?!\\p{L})|rəqəm|hane|цифр|значн)", RegexOption.IGNORE_CASE)
    private val LENGTHS = 3..20

    /** "SAVE10", "INV-2026-001": letters and digits in one word of capitals. */
    private val CODE = Regex("[A-Z\\d]{2,}+(?:[-_/][A-Z\\d]++)*+")

    /** Whether [example] shows a telephone number. */
    fun isTelephone(example: String): Boolean {
        val shown = shown(example)
        return TELEPHONE.matches(shown) && !ZEROS.matches(shown) && !isDay(shown) &&
            (!shown.startsWith("0") || shown.count(Char::isDigit) >= FEWEST_OF_TELEPHONE)
    }

    /** Whether [example] shows a sum or a count, no code. */
    fun isNumber(example: String): Boolean {
        val shown = shown(example)
        return NUMBER.matches(shown) && !isDay(shown) && !isTelephone(example) && code(example) == null
    }

    /** [date] written as the day that [example] shows, day before month unless the example cannot be read so; null when it shows none. */
    fun day(
        example: String,
        date: LocalDate,
    ): String? {
        val shown = shown(example)
        val (year, month, day) = listOf("${date.year}", two(date.monthValue), two(date.dayOfMonth))
        YEAR_FIRST.matchEntire(shown)?.let { return listOf(year, month, day).joinToString(it.groupValues[1]) }
        val last = YEAR_LAST.matchEntire(shown) ?: return null
        val monthFirst = last.groupValues[2].toInt() > MONTHS
        return (if (monthFirst) listOf(month, day, year) else listOf(day, month, year)).joinToString(last.groupValues[1])
    }

    /**
     * Made-up digits in the form [example] shows or names; null when it asks for no such code. Never the digits of the example
     * itself, which may be somebody's account; a year alone is nobody's and is kept. [named]: the words on the field say that it
     * takes a code, so a short one is no count.
     */
    fun code(
        example: String,
        named: Boolean = false,
    ): String? {
        val shown = shown(example)
        val short = shown.length >= SHORTEST && shown.all(Char::isDigit) && (named || DIGITS.startsWith(shown))
        return when {
            isTelephone(example) || isDay(shown) -> null

            short || ZEROS.matches(shown) -> filled(shown)

            YEARS.matches(shown) -> shown.takeIf { '-' !in it }

            OPEN.matches(shown) && shown.count { it in OPEN_SIGNS } >= FEWEST_OPEN -> filled(shown)

            // Ten million is a sum, 12345678 is not.
            GROUPED.matches(shown) -> filled(shown).takeUnless { shown.all(Char::isDigit) && shown.endsWith(ROUND) }

            else -> digitsNamed(shown)
        }
    }

    /** Whether [example] shows a number, a day or a code, so that no text of a tester's own belongs in the field. */
    fun takesNoText(example: String): Boolean {
        val shown = shown(example)
        val mixed = CODE.matches(shown) && shown.any(Char::isDigit) && shown.any(Char::isLetter)
        return NUMBER.matches(shown) || mixed || isDay(shown) || isTelephone(example) || code(example) != null
    }

    /**
     * As much of [example] as tells what the field takes, for a file that is kept: a signed-in page may show somebody's own name,
     * address or number there. Read again, it says the same: a code keeps its form alone (`NNNN-NNNN`), words are left out.
     */
    fun toKeep(example: String): String {
        val shown = shown(example)
        val code = code(example)
        return when {
            isTelephone(example) -> {
                NOBODYS_TELEPHONE
            }

            code == shown && YEARS.matches(shown) -> {
                shown
            }

            code != null -> {
                code.map { if (it.isDigit()) OPEN_SIGNS.first() else it }.joinToString("")
            }

            isDay(shown) -> {
                day(shown, NOBODYS_DAY).orEmpty()
            }

            NUMBER.matches(shown) -> {
                shown.takeIf { it.count(Char::isDigit) <= LONGEST_KEPT } ?: "1"
            }

            takesNoText(example) -> {
                shown
                    .map {
                        if (it.isLetter()) {
                            'A'
                        } else if (it.isDigit()) {
                            '0'
                        } else {
                            it
                        }
                    }.joinToString("")
            }

            else -> {
                ""
            }
        }
    }

    private fun isDay(shown: String): Boolean = YEAR_FIRST.matches(shown) || YEAR_LAST.matches(shown)

    private fun two(number: Int): String = number.toString().padStart(2, '0')

    private fun shown(example: String): String =
        example
            .take(LONGEST)
            .trim()
            .replace(SUCH_AS, "")
            .trim()

    private fun digitsNamed(words: String): String? {
        val count =
            HOW_MANY
                .find(words)
                ?.groupValues
                ?.get(1)
                ?.toInt() ?: return null
        return DIGITS.repeat(count / DIGITS.length + 1).take(count).takeIf { count in LENGTHS }
    }

    private fun filled(form: String): String {
        var at = 0
        return form.map { if (it.isDigit() || it in OPEN_SIGNS) DIGITS[at++ % DIGITS.length] else it }.joinToString("")
    }
}
