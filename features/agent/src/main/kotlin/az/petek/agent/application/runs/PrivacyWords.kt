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

import az.petek.browser.domain.GivenConsent
import az.petek.browser.domain.PageFacts
import az.petek.browser.domain.SecretWords

/** What a page lets everybody read, or decides for its visitor: an open password, the whole number of a card, a consent given ahead. */
internal object PrivacyWords {
    private val CARD = Regex("(?<![\\d\\p{Lu}-])[2-6]\\d{3}([ -])\\d{4}\\1\\d{4}\\1(\\d{4})(?![ -]?\\d)")
    private val OF_A_CARD = Regex("card|(?<!\\p{L})kart|карт[аыуе]?(?!\\p{L})|visa|maestro", RegexOption.IGNORE_CASE)

    /** A number to try the page with, a picture of a card, or one that is meant to be known: where to send a gift. */
    private val NO_SECRET =
        Regex(
            "(?<!\\p{L})(?:tests?|examples?|sample|demo|gift|loyalty|" +
                "bonus|vouchers?|coupons?|library|member|donat|charit|" +
                "nümunə|hədiyyə|sınaq|kitabxana|yardım|ianə|пример|тестов|подароч|бонусн|библиотеч|пожертв|помощ|" +
                "örnek|hediye|kütüphane|bağış|discount|club|reward|endirim|klub|скидочн|клубн|накопит|indirim|kulüp|reducer|fidel|" +
                "лояльн|sadakat|sadiqlik|loialit|tələbə|öğrenci|student|студенч|fuel|yanacaq|топливн|yakıt|" +
                // A card meant to be paid to is shown on purpose.
                "(?:pay|send|transfer) (?:it |(?:the )?money )?to|payment to|köçür|ödəniş üçün|ödəyin|göndər|перевод|перевед|перечисл|" +
                "реквизит|rekvizit|rechizit|bank(?: account)? details|" +
                "оплат\\p{L}* на|для оплат|ödəmə üçün|ödəniş üsulları|havale|gönder|ödeme için|plăti|transfer)",
            RegexOption.IGNORE_CASE,
        )
    private val KNOWN_FOR_TESTS =
        setOf("4242424242424242", "4111111111111111", "5555555555554444", "4000000000000002", "4012888888881881", "5105105105105100") +
            setOf("5500000000000004", "2223003122003222", "5200828282828210")
    private const val AROUND = 2
    private val ADVERTISING =
        Regex(
            "newsletter|marketing|promotion|promo(?!\\p{L})|special offers|(?:offers|deals|news|updates) (?:and|by|via|from)|advertis|" +
                "reklam|kampaniya|endirim|xəbər bülleten|(?:təklif|yenilik)lər|рассылк|реклам|акци(?:и|ях)|предложени|" +
                "kampanya|bülten|fırsat|oferte|promo[țt]i|noutăț",
            RegexOption.IGNORE_CASE,
        )

    /** News of one's own order, or a card that gives a discount. */
    private val OWN_BUSINESS =
        Regex(
            "(?<!\\p{L})(?<!in )(?:order|delivery|booking|account)s?(?!\\p{L})|sifariş|çatdırılma|заказ|" +
                "(?<!\\p{L})доставк|sipariş|teslimat|comen[zd]|livr|" +
                "endirim kart|indirim kart|скидочн\\p{L}* карт|discount card",
            RegexOption.IGNORE_CASE,
        )

    /** Advertising whatever else the label names. */
    private val PLAINLY =
        Regex(
            "newsletter|marketing|special offers|advertis|reklam|kampaniya|kampanya|" +
                "реклам|oferte|fırsat",
            RegexOption.IGNORE_CASE,
        )

    /** "I do not want your offers", ticked, agrees to nothing. */
    private val REFUSES =
        Regex(
            "(?<!\\p{L})(?:not|don['’]?t|(?<=^)opt(?:ing)?[- ]out|no|never|without|istəmirəm|göndərməyin|reklams[ıi]z|" +
                "не|без|istemiyorum|gönderme|" +
                "deyil|değil|göndərilmir|yoxdur|yok|yoktur|olmadan|içermez|нет|" +
                "nu|fără)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    private val AGREES =
        Regex("agree|accept|consent|razı|qəbul|согла|принима|kabul|onaylı|sunt de acord|accept", RegexOption.IGNORE_CASE)
    private val BEFORE = Regex("current|old|cari|köhnə|indiki|текущ|стар|mevcut|eski|actual|vech", RegexOption.IGNORE_CASE)
    private val TYPED = setOf("text", "email", "tel", "password")
    private val REACHED = setOf("email", "tel")
    private val REACH = Regex("e-?mail|e-?poçt|e-?posta|почт|phone|telefon|телефон", RegexOption.IGNORE_CASE)

    /** The page itself calls it a card's number in the same line; the picture of a card shows its number alone. */
    private val SAID = Regex("(?:card(?:ul)?|kart(?:ı|ınız)?|карт[аыуе]?)(?: (?:number|no|nömrəsi))?[ :]{1,3}$", RegexOption.IGNORE_CASE)
    private val LONG_NUMBER = Regex("\\d(?:[ -]?\\d){12,18}")
    private const val SHOWN = 4
    private const val MOST_FIELDS = 3
    private const val BASE = 10

    fun problems(
        facts: PageFacts,
        visibleText: String,
    ): List<String> =
        facts.openFields.filter(SecretWords::shouldHide).take(MOST_FIELDS).map {
            "shows what is typed into '${it.label}' to whoever looks at the screen (the field is no password field)"
        } +
            listOfNotNull(wholeCard(visibleText)) +
            facts.givenConsents.filter(::isGivenAhead).take(MOST_FIELDS).map {
                "has the box '${it.label}' ticked before the visitor agreed to anything"
            }

    /**
     * Whether [box] agrees to advertising where an account is made: the visitor chose nothing there yet. On a page of settings or
     * filters such a box shows what somebody chose before, so a mail or a phone has to be asked for, with a new password or
     * the terms to agree to, and nothing may be filled in.
     */
    private fun isGivenAhead(box: GivenConsent): Boolean {
        if (!ADVERTISING.containsMatchIn(box.label) || REFUSES.containsMatchIn(box.label)) return false
        if (OWN_BUSINESS.containsMatchIn(box.label) && !PLAINLY.containsMatchIn(box.label)) return false
        val (ticks, typed) = box.beside.partition { it.type == "checkbox" }
        val asked = typed.filter { it.type in TYPED }
        val secrets = asked.filter { it.type == "password" || SecretWords.saysPassword(it.label) }
        val reached = asked.any { it.type in REACHED || REACH.containsMatchIn(it.label) }
        return reached && asked.none { it.filled } &&
            secrets.none { it.purpose == "current-password" || BEFORE.containsMatchIn(it.label) } &&
            (secrets.isNotEmpty() || ticks.any { !it.filled && AGREES.containsMatchIn(it.label) })
    }

    /** [text] with the digits of every number as long as a card's hidden but for the last four. */
    fun withoutNumbers(text: String): String = LONG_NUMBER.replace(text) { "…" + it.value.filter(Char::isDigit).takeLast(SHOWN) }

    /** The check digit of a real card's number; the made-up number on the picture of a card seldom has it. */
    private fun isRight(digits: String): Boolean =
        digits.reversed().mapIndexed { at, digit -> digit.digitToInt() * (1 + at % 2) }.sumOf { it / BASE + it % BASE } % BASE == 0

    /** The number itself is not repeated in the finding: only its end. */
    private fun wholeCard(visibleText: String): String? {
        val lines = visibleText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val ends =
            lines.indices.mapNotNull { at ->
                val number = CARD.find(lines[at]) ?: return@mapNotNull null
                val near = lines.subList(maxOf(0, at - AROUND), minOf(lines.size, at + AROUND + 1)).joinToString("\n")
                if (!OF_A_CARD.containsMatchIn(near) || NO_SECRET.containsMatchIn(near)) return@mapNotNull null
                val digits = number.value.filter(Char::isDigit)
                val said = SAID.containsMatchIn(lines[at].substring(0, number.range.first))
                // Without the check digit it is a card's only by the page's own word, and then nothing on it may speak of another kind.
                val sure = isRight(digits) || (said && !NO_SECRET.containsMatchIn(visibleText))
                if (digits in KNOWN_FOR_TESTS || !sure) return@mapNotNull null
                number.groupValues[2]
            }
        return ends.firstOrNull()?.let { "shows the whole number of a card (… $it) where its last four digits are enough" }
    }
}
