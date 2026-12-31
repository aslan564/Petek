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

/**
 * `page_checks`' `formats`: a value shown as the program holds it, not as people write it (`8506.788016184606`,
 * `2026-01-05T10:00:00Z`), and sums of one currency written in two ways on one page (`1,234.50 EUR` beside `99,90 EUR`).
 */
internal object ValueFormats {
    private const val CURRENCY = "(?:[$€£₼₽₺₴₹]|\\b(?:AZN|USD|EUR|GBP|RUB|TRY|RON|UAH|LEI|MANAT|TL|HUF|PLN)\\b)"

    /** "1 USD = 1.08345 EUR" and "$0.01512 / token" are rates, which nobody rounds to a cent. */
    private const val RATE = "(?!\\s*(?:/|=|per(?!\\p{L})|each(?!\\p{L})))"

    /** So many digits after the point are no price, no rate and no place on a map. */
    private val UNROUNDED = Regex("(?<![\\w.,])-?\\d+\\.\\d{9,}(?![\\w.])")
    private val UNROUNDED_MONEY =
        Regex(
            "(?<![=≈/] ?)$CURRENCY\\s?-?(?!0\\.00)\\d[\\d,]*\\.\\d{5,}(?!\\d)$RATE|" +
                "(?<![\\d.,])(?<![=≈/] ?)(?!0\\.00)\\d[\\d,]*\\.\\d{5,}\\s?$CURRENCY$RATE",
            RegexOption.IGNORE_CASE,
        )
    private val MACHINE_TIME =
        Regex("(?<![\\w\"'=])\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d(?::\\d\\d(?:\\.\\d+)?)?(?:Z|[+-]\\d\\d:?\\d\\d)?(?!\\w)")
    private const val AMOUNT = "(\\d+(?:[.,\\u00a0\\u202f ]\\d{3})*(?:[.,]\\d{2})?)(?![\\d.,]*\\d)"
    private val MONEY = Regex("($CURRENCY)\\s?$AMOUNT|(?<![\\d.,])$AMOUNT\\s?($CURRENCY)", RegexOption.IGNORE_CASE)

    /** What [visibleText] shows wrongly; empty when nothing is. A page about programs shows such things on purpose. */
    fun problems(visibleText: String): List<String> {
        if (LeakedText.aboutPrograms(visibleText)) return emptyList()
        val raw = UNROUNDED_MONEY.find(visibleText) ?: UNROUNDED.find(visibleText)
        return listOfNotNull(
            raw?.let { "shows a number nobody rounded: \"${it.value.trim()}\"" },
            MACHINE_TIME.find(visibleText)?.let { "shows a time as programs write it: \"${it.value}\"" },
            twoWays(visibleText),
        )
    }

    /** Two amounts of one currency of which one has a point and the other a comma before its cents. */
    private fun twoWays(text: String): String? =
        MONEY
            .findAll(text)
            .map { match -> (match.groupValues[1] + match.groupValues[4]).uppercase() to (match.groupValues[2] + match.groupValues[3]) }
            .groupBy({ it.first }, { it.second })
            .firstNotNullOfOrNull { (currency, amounts) ->
                val point = amounts.firstOrNull { CENTS_BY_POINT.containsMatchIn(it) }
                val comma = amounts.firstOrNull { CENTS_BY_COMMA.containsMatchIn(it) }
                if (point == null || comma == null) null else "writes sums of $currency in two ways: \"$point\" and \"$comma\""
            }

    private val CENTS_BY_POINT = Regex("\\.\\d{2}$")
    private val CENTS_BY_COMMA = Regex(",\\d{2}$")
}
