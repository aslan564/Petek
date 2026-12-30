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
import java.math.RoundingMode

/**
 * The summary of an order as shops write it: a subtotal, a tax, a delivery, a discount and the total, each with its amount on
 * the same line or on the next one. Whether they fit together is only said when every amount between the subtotal and the
 * total is one of them: with a line nobody knows, the page may well be right.
 */
internal class OrderSums private constructor(
    private val parts: List<Part>,
) {
    enum class Kind { SUBTOTAL, TAX, DELIVERY, DISCOUNT, FEE, TOTAL }

    class Part(
        val kind: Kind,
        val words: String,
        val amount: BigDecimal,
        val percent: BigDecimal?,
    )

    val subtotal: BigDecimal? get() = of(Kind.SUBTOTAL)
    val total: BigDecimal? get() = of(Kind.TOTAL)
    val delivery: BigDecimal? get() = of(Kind.DELIVERY)

    /** What the lines above must add up to: the subtotal, or the total of a summary that names nothing else. */
    val goods: BigDecimal? get() = subtotal ?: total?.takeIf { parts.size == 1 }

    private fun of(kind: Kind): BigDecimal? = parts.singleOrNull { it.kind == kind }?.amount

    /** What does not fit, in words for a finding; empty when it fits or cannot be judged. */
    fun problems(): List<String> {
        val base = subtotal ?: return emptyList()
        val shown = total ?: return emptyList()
        val discount = parts.filter { it.kind == Kind.DISCOUNT }.sum()
        val delivery = parts.filter { it.kind == Kind.DELIVERY || it.kind == Kind.FEE }.sum()
        val tax = parts.filter { it.kind == Kind.TAX }.sum()
        // Prices with the tax in them already name it once more; a subtotal may have the discount taken off.
        val possible = listOf(base - discount, base).flatMap { listOf(it + delivery, it + delivery + tax) }
        val sum =
            if (possible.any { near(it, shown, CENT) }) {
                null
            } else {
                "shows ${words(Kind.TOTAL)}, but ${parts.filter { it.kind != Kind.TOTAL }.joinToString { it.words }} make " +
                    PageTotals.plain(base - discount + delivery + tax)
            }
        return listOfNotNull(sum) + parts.filter { it.percent != null }.mapNotNull { share(it, base, discount, delivery) }
    }

    /** "Tax (8%)" that is no 8 % of anything the summary names. */
    private fun share(
        part: Part,
        base: BigDecimal,
        discount: BigDecimal,
        delivery: BigDecimal,
    ): String? {
        val percent = part.percent ?: return null
        val of =
            when (part.kind) {
                Kind.TAX -> listOf(base, base - discount, base + delivery, base - discount + delivery)
                Kind.DISCOUNT -> listOf(base, base + delivery, base + part.amount)
                else -> return null
            }
        // A discount changes a whole subtotal, a tax may be rounded line by line.
        val right =
            of.any { near(it * percent / HUNDRED, part.amount, TWO_CENTS) } ||
                (part.kind == Kind.TAX && of.any { near(it * percent / (HUNDRED + percent), part.amount, TWO_CENTS) })
        if (right) return null
        val would = (of.first() * percent / HUNDRED).setScale(2, RoundingMode.HALF_UP)
        return "shows ${part.words}, but ${PageTotals.plain(percent)}% of ${PageTotals.plain(base)} is ${PageTotals.plain(would)}"
    }

    private fun words(kind: Kind): String = parts.first { it.kind == kind }.words

    private fun List<Part>.sum(): BigDecimal = fold(BigDecimal.ZERO) { sum, it -> sum + it.amount }

    private operator fun BigDecimal.div(by: BigDecimal): BigDecimal = divide(by, SCALE, RoundingMode.HALF_UP)

    companion object {
        private const val SCALE = 6
        private val HUNDRED = BigDecimal("100")
        private val CENT = BigDecimal("0.01")
        private val TWO_CENTS = BigDecimal("0.02")
        private const val MAX_LABEL = 40
        private val FREE = Regex("^(?:free|pulsuz|ödənişsiz|бесплатно|ücretsiz)(?!\\p{L}).{0,20}$", RegexOption.IGNORE_CASE)
        private val PARENTHESES = Regex("\\([^)]*\\)")
        private val WITH_TAX =
            Regex("(?:incl|with|daxil|включая|dahil)\\p{L}*.{0,25}|(?:ədv|ндс|kdv|vat|tax).{0,20}", RegexOption.IGNORE_CASE)

        /** A line that may well be the real total, or a second one. */
        private val SAYS_TOTAL = Regex("(?<!\\p{L})(?:total|cəmi?|yekun|итог\\p{L}*|toplam)(?!\\p{L})", RegexOption.IGNORE_CASE)
        private const val AROUND = 2
        private val COSTS_NOTHING = Regex("(?<!\\p{L})(?:free|pulsuz|ödənişsiz|бесплатн|ücretsiz)", RegexOption.IGNORE_CASE)
        private val PERCENT = Regex("(\\d{1,2}(?:[.,]\\d{1,2})?)\\s?%")
        private val WORDS =
            listOf(
                Kind.SUBTOTAL to
                    "sub-?\\s?total|items? total|merchandise|aralıq cəm\\p{L}*|məhsullar(?:ın cəmi)?|подытог|стоимость товаров|товары|ara toplam",
                Kind.TAX to "(?:sales |estimated )?tax(?:es)?|vat|gst|ədv|vergi|ндс|налог|kdv",
                Kind.DELIVERY to "shipping|delivery(?: fee)?|postage|çatdırılma|доставка|kargo|teslimat",
                Kind.DISCOUNT to "discount|coupon|promo(?:tion)?|savings|endirim|kupon|скидка|промокод|indirim",
                Kind.FEE to "(?:service|handling|processing|small order) fee|tip|xidmət haqqı|сервисный сбор|hizmet bedeli",
                Kind.TOTAL to
                    "(?:grand |order |estimated )?total(?: due| to pay| price| amount| cost)?|cəmi|yekun|ümumi (?:məbləğ|cəm)|итого|всего|(?:genel )?toplam",
            ).map { (kind, words) -> kind to Regex("^(?:$words)(?![\\p{L}])", RegexOption.IGNORE_CASE) }

        private fun isOnlyMoney(line: String): Boolean {
            val amounts = MoneyTexts.amounts(line).sortedByDescending { it.place.first }
            return amounts.isNotEmpty() && amounts.fold(line) { text, it -> text.removeRange(it.place) }.none(Char::isLetter)
        }

        /** The summary [visibleText] shows; null without exactly one total or with an amount between its lines that nobody knows. */
        fun of(visibleText: String): OrderSums? {
            val lines = visibleText.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val parts = mutableListOf<Pair<Int, Part>>()
            val known = mutableSetOf<Int>()
            // Lines that belong to a summary by their first word, but say more than anybody here understands.
            val unclear = mutableSetOf<Int>()
            lines.forEachIndexed { at, line ->
                val (kind, label) =
                    WORDS.firstNotNullOfOrNull { (kind, words) -> words.find(line)?.let { kind to it.value } }
                        ?: return@forEachIndexed
                if (line.length > MAX_LABEL + label.length) return@forEachIndexed
                // "Total savings" is no total, and "Delivery is free from $100" no delivery.
                val rest =
                    MoneyTexts
                        .amounts(
                            line,
                        ).sortedByDescending { it.place.first }
                        .fold(line) { text, it -> text.removeRange(it.place) }
                val more = PARENTHESES.replace(rest, " ").drop(label.length).trim(' ', ':', '-', '–', '.', '+')
                if (more.any(Char::isLetter) && !FREE.matches(more) && !WITH_TAX.matches(more)) {
                    val next = lines.getOrNull(at + 1).orEmpty()
                    val sum = MoneyTexts.values(line).isNotEmpty() || isOnlyMoney(next)
                    if (sum && !COSTS_NOTHING.containsMatchIn(line)) unclear += at
                    return@forEachIndexed
                }
                val here = MoneyTexts.values(line)
                val next = lines.getOrNull(at + 1).orEmpty()
                val amount =
                    when {
                        here.size == 1 -> {
                            here.single()
                        }

                        here.isNotEmpty() -> {
                            return@forEachIndexed
                        }

                        kind == Kind.DELIVERY && FREE.matches(line.drop(label.length).trim(' ', ':', '-', '–')) -> {
                            BigDecimal.ZERO
                        }

                        kind == Kind.DELIVERY && FREE.matches(next) -> {
                            BigDecimal.ZERO.also { known += at + 1 }
                        }

                        next.length <= MAX_LABEL -> {
                            MoneyTexts.values(next).singleOrNull()?.also { known += at + 1 }
                                ?: return@forEachIndexed
                        }

                        else -> {
                            return@forEachIndexed
                        }
                    }
                known += at
                val said = if (here.isEmpty()) "$line $next" else line
                val percent =
                    PERCENT
                        .find(line)
                        ?.groupValues
                        ?.get(1)
                        ?.replace(',', '.')
                        ?.toBigDecimalOrNull()
                parts += at to Part(kind, "'$said'", amount, percent)
            }
            if (parts.count { it.second.kind == Kind.TOTAL } != 1) return null
            if (listOf(Kind.SUBTOTAL, Kind.DELIVERY).any { kind -> parts.count { it.second.kind == kind } > 1 }) return null
            val from = parts.minOf { it.first }
            val to = parts.maxOf { it.first }
            if ((from..to).any { it !in known && MoneyTexts.values(lines[it]).isNotEmpty() }) return null
            val around = (from - AROUND until from) + (to + 1..to + AROUND)
            if (around.any { it in unclear }) return null
            if (around.any { at ->
                    at !in known &&
                        lines.getOrNull(at)?.let { SAYS_TOTAL.containsMatchIn(it) && MoneyTexts.values(it).isNotEmpty() } == true
                }
            ) {
                return null
            }
            return OrderSums(parts.map { it.second })
        }

        fun near(
            one: BigDecimal,
            other: BigDecimal,
            by: BigDecimal = CENT,
        ): Boolean = (one - other).abs() <= by
    }
}
