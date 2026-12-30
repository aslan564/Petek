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

import az.petek.browser.domain.PageFacts

/** What a page lets everybody read, or decides for its visitor: an open password, the whole number of a card, a consent given ahead. */
internal object PrivacyWords {
    private val CARD = Regex("(?<![\\d\\p{Lu}-])[2-6]\\d{3}([ -])\\d{4}\\1\\d{4}\\1(\\d{4})(?![ -]?\\d)")
    private val OF_A_CARD = Regex("card|(?<!\\p{L})kart|карт[аыуе]?(?!\\p{L})|visa|maestro", RegexOption.IGNORE_CASE)

    /** A number to try the page with, or one that is no secret. */
    private val NO_SECRET =
        Regex(
            "(?<!\\p{L})(?:tests?|examples?|sample|demo|gift|loyalty|bonus|vouchers?|coupons?|nümunə|hədiyyə|sınaq|пример|тестов|подароч|" +
                "бонусн|örnek|hediye)",
            RegexOption.IGNORE_CASE,
        )
    private val KNOWN_FOR_TESTS =
        setOf("4242424242424242", "4111111111111111", "5555555555554444", "4000000000000002", "4012888888881881", "5105105105105100")
    private const val AROUND = 2

    fun problems(
        facts: PageFacts,
        visibleText: String,
    ): List<String> =
        facts.openSecrets.map { "shows what is typed into '$it' to whoever looks at the screen (the field is no password field)" } +
            listOfNotNull(wholeCard(visibleText)) +
            facts.givenConsents.map { "has the box '$it' ticked before the visitor agreed to anything" }

    /** The number itself is not repeated in the finding: only its end. */
    private fun wholeCard(visibleText: String): String? {
        val lines = visibleText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val ends =
            lines.indices.mapNotNull { at ->
                val number = CARD.find(lines[at]) ?: return@mapNotNull null
                val near = lines.subList(maxOf(0, at - AROUND), minOf(lines.size, at + AROUND + 1)).joinToString("\n")
                if (!OF_A_CARD.containsMatchIn(near) || NO_SECRET.containsMatchIn(near)) return@mapNotNull null
                if (number.value.filter(Char::isDigit) in KNOWN_FOR_TESTS) return@mapNotNull null
                number.groupValues[2]
            }
        return ends.firstOrNull()?.let { "shows the whole number of a card (… $it) where its last four digits are enough" }
    }
}
