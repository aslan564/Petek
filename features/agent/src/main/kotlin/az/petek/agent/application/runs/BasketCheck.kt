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

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.FailureReason
import az.petek.browser.domain.BasketFacts
import az.petek.browser.domain.BasketRow
import az.petek.browser.domain.BrowserActionException
import az.petek.evidence.domain.NOT_JUDGED
import az.petek.evidence.domain.StepStatus
import kotlinx.coroutines.delay
import java.math.BigDecimal
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** One run of `basket_checks` ([BasketChecksRunFunction]) on the shop at [page], with nothing begun later than [limit]. */
internal class BasketCheck(
    private val trace: RunTrace,
    private val page: String,
    private val limit: Duration,
) {
    private val session = trace.runtime.session
    private val started = TimeSource.Monotonic.markNow()

    /** Findings by what they are about: a sum that is wrong stays wrong after every change, and is told once. */
    private val found = LinkedHashMap<String, String>()
    private var shopAddress = ""

    /** What the shop asked for each thing that was added, by its name. */
    private val prices = HashMap<String, BigDecimal>()

    private class View(
        val facts: BasketFacts,
        val text: String,
    ) {
        /** What lies in the basket: a line that can be changed or taken out, but not bought. */
        val lines = facts.rows.filter { it.add == null && it.name.isNotEmpty() && (it.remove ?: it.minus ?: it.plus ?: it.field) != null }
        val goods = facts.rows.filter { it.add != null && it.name.isNotEmpty() }
        val sums = OrderSums.of(text)
        val pieces = lines.sumOf { it.count ?: 1 }
    }

    suspend fun run(): ActionOutcome {
        trace.open(page)
        val shop = look() ?: return notJudged("the page could not be read")
        shopAddress = trace.currentUrl()
        val goods = shop.goods.filter { priceOf(it) != null && !soldOut(it) }.distinctBy { it.name }
        if (goods.isEmpty()) return notJudged("nothing with a price can be put into a basket there")
        if ((shop.facts.number ?: 0) > 0 || shop.lines.isNotEmpty()) return notJudged("the basket holds something already")
        try {
            val chosen = fill(goods) ?: return outcome(0)
            val basket = openBasket() ?: return if (found.isEmpty()) notJudged("no basket was found after adding to it") else outcome(1)
            if (chosen.none { name -> basket.lines.any { same(it.name, name) } }) {
                // Another kind of page than a list of what was added: nothing can be said about it.
                return if (found.isEmpty()) notJudged("the basket shows none of what was added in a way that can be read") else outcome(1)
            }
            holds(basket, chosen)
            val parts = listOf(::morePieces, ::oddQuantities, ::oneTakenOut, ::unknownCode, ::loadedAgain, ::soldOutThing, ::freeDelivery)
            for (part in parts) {
                if (started.elapsedNow() > limit) break
                attempt { part() }
            }
        } finally {
            attempt { emptied() }
        }
        return outcome(1)
    }

    /** A button that went away or is covered ends one part, not the whole check. */
    private suspend fun attempt(part: suspend () -> Unit) {
        try {
            part()
        } catch (e: BrowserActionException) {
            trace.note("a part of the basket", StepStatus.SKIPPED, e.message)
        }
    }

    /** Puts up to three things in, the second of them twice; the names of what went in. */
    private suspend fun fill(goods: List<BasketRow>): List<String>? {
        val names = goods.take(THINGS).map { it.name }
        goods.forEach { good -> priceOf(good)?.let { prices[good.name] = it } }
        val counted = look()?.facts?.number != null
        for (name in names) {
            val before = look() ?: return null
            val good = before.goods.firstOrNull { it.name == name } ?: continue
            press(good.add)
            val after = look() ?: return null
            if (counted && after.facts.number != null && after.facts.number == before.facts.number) {
                // A window that asks which kind is wanted, or a sign-in, may have come up instead.
                if (after.goods.none { it.name == name }) return null
                val busy =
                    trace.runtime.session
                        .snapshot()
                        .dialogText
                        .isNotEmpty()
                if (!busy) tell("count", "the number on the basket stays ${before.facts.number} after '$name' is added")
            }
        }
        return names
    }

    private suspend fun openBasket(): View? {
        val now = look() ?: return null
        if (now.lines.isNotEmpty()) return now
        press(now.facts.opener ?: return null)
        return look()?.takeIf { it.lines.isNotEmpty() }
    }

    /** What was added lies in the basket at the price of the shop, and nothing else does. */
    private suspend fun holds(
        basket: View,
        chosen: List<String>,
    ) {
        for (name in chosen) {
            val line = basket.lines.firstOrNull { same(it.name, name) }
            if (line == null) {
                tell("missing", "'$name' was added, but the basket does not show it")
                continue
            }
            val price = prices[name] ?: continue
            val amounts = line.texts.flatMap(MoneyTexts::amounts).flatMap { it.readings }
            val count = line.count
            if (count == null && line.quantity != null) continue
            if (amounts.isNotEmpty() && amounts.none { OrderSums.near(it, price) || OrderSums.near(it, price * BigDecimal(count ?: 1)) }) {
                tell(
                    "price",
                    "'$name' costs ${PageTotals.plain(
                        price,
                    )} in the shop and ${amounts.joinToString(" or ") { PageTotals.plain(it) }} in the basket",
                )
            }
            if (count != null && count > 1) tell("twice", "'$name' was added once, but the basket holds $count of it")
        }
        basket.lines.filter { line -> chosen.none { same(line.name, it) } }.forEach {
            tell("strange", "'${it.name}' is in the basket, although nobody added it")
        }
        adds(basket, "as it was filled")
    }

    /** Whether the basket's own numbers fit together now, told with what was done last ([after]). */
    private fun adds(
        basket: View,
        after: String,
    ) {
        val sums = basket.sums
        sums?.problems()?.forEach { tell("sum ${it.substringAfter("shows ").take(SUM_KEY)}", "the basket $it") }
        val lines =
            basket.lines.map { line ->
                val price = prices.entries.firstOrNull { same(line.name, it.key) }?.value
                val count = line.count ?: 1.takeIf { line.quantity == null }
                if (price == null || count == null) null else price * BigDecimal(count)
            }
        val shown = sums?.goods
        if (shown != null && lines.isNotEmpty() && null !in lines) {
            val right = lines.filterNotNull().fold(BigDecimal.ZERO, BigDecimal::add)
            if (!OrderSums.near(shown, right)) {
                val what = basket.lines.joinToString { "${it.count ?: 1} x '${it.name}'" }
                tell(
                    "subtotal",
                    "$after, the basket holds $what for ${PageTotals.plain(right)} in all, but says ${PageTotals.plain(shown)}",
                )
            }
        }
        val number = basket.facts.number
        if (number != null && number != basket.pieces && number != basket.lines.size) {
            tell("count", "$after, the number on the basket is $number, but it holds ${basket.pieces} pieces in ${basket.lines.size} lines")
        }
    }

    /** One more by the button, then as many as the shop says it has and one more than that. */
    private suspend fun morePieces() {
        val name = firstName() ?: return
        val before = line(name)?.count ?: return
        press(line(name)?.plus ?: return)
        val after = line(name)?.count ?: return
        if (after != before + 1) tell("plus", "one press of '+' turns $before of '$name' into $after")
        look()?.let { adds(it, "after '+' beside '$name'") }
        val stock = stock[name] ?: return
        if (stock > MOST_PRESSED) return
        while ((line(name)?.count ?: return) <= stock) {
            val was = line(name)?.count ?: return
            press(line(name)?.plus ?: break)
            if (line(name)?.count == was) break
        }
        val most = line(name)?.count ?: return
        if (most > stock) tell("stock", "the basket takes $most of '$name', although the shop says it has $stock")
        repeat(MOST_PRESSED) {
            val now = line(name) ?: return
            if ((now.count ?: return) <= 1) return@repeat
            press(now.minus ?: return)
        }
        look()?.let { adds(it, "after '−' beside '$name'") }
    }

    /** Fewer than one, by the button and by typing, and half a piece. */
    private suspend fun oddQuantities() {
        val name = firstName() ?: return
        val field = line(name)?.field
        if (field == null) {
            val now = line(name) ?: return
            if (now.count != 1) return
            press(now.minus ?: return)
            val left = line(name)?.quantity?.toBigDecimalOrNull() ?: return
            if (left.signum() <= 0) tell("below", "'−' beside '$name' leaves $left of it in the basket")
            if (left.signum() <= 0) line(name)?.plus?.let { press(it) }
            return
        }
        for (odd in ODD) {
            val now = line(name)?.field ?: return
            val right = line(name)?.quantity ?: return
            type(now, odd)
            val after = line(name) ?: return
            val sums = look()?.sums?.goods
            type(after.field ?: return, right)
            val before = look()?.sums?.goods
            // Text that only stands in the field is nothing taken yet: the sum tells.
            if (after.quantity == odd && sums != null && before != null && sums.compareTo(before) != 0) {
                tell("odd $odd", "the basket takes $odd of '$name' and counts with it: ${PageTotals.plain(sums)}")
            }
        }
    }

    /** A line that is not the last one taken out: it alone is gone, and the sums follow. */
    private suspend fun oneTakenOut() {
        val before = look() ?: return
        if (before.lines.size < 2) return
        val out = before.lines[(before.lines.size - 1) / 2]
        press(out.remove ?: return)
        val after = look() ?: return
        val names = after.lines.map { it.name }
        val gone = before.lines.map { it.name } - names.toSet()
        when {
            gone.isEmpty() && after.lines.size == before.lines.size -> {
                tell(
                    "remove",
                    "'${out.name}' is still in the basket after it was taken out",
                )
            }

            gone != listOf(out.name) -> {
                tell("remove", "taking out '${out.name}' took out ${gone.joinToString { "'$it'" }} instead")
            }
        }
        adds(after, "after '${out.name}' was taken out")
    }

    private suspend fun unknownCode() {
        val before = look() ?: return
        val field = before.facts.codeField ?: return
        val apply = before.facts.applyCode ?: return
        val old = visibleLines(session)
        type(field, NO_CODE)
        val since = trace.now()
        trace.click(BasketFacts.selector(look()?.facts?.applyCode ?: apply))
        val (_, shown) = settle(session, since, old)
        seenLast = null
        val after = look() ?: return
        val was = before.sums?.total
        val now = after.sums?.total
        if (was != null && now != null && was.compareTo(now) != 0) {
            tell("code", "the unknown code '$NO_CODE' changed the total from ${PageTotals.plain(was)} to ${PageTotals.plain(now)}")
        } else if (shown.none { line -> line.any(Char::isLetter) }) {
            tell("code", "the unknown code '$NO_CODE' is answered with no word")
        }
        after.facts.codeField?.let { type(it, "") }
    }

    private suspend fun loadedAgain() {
        val before = look() ?: return
        if (before.lines.isEmpty()) return
        trace.openUrl(trace.currentUrl())
        seenLast = null
        var after = look() ?: return
        // A basket that slides in is closed after loading and has to be opened again.
        if (after.lines.isEmpty() && (after.facts.number ?: 0) > 0) after = openBasket() ?: return
        if (after.lines.isEmpty()) {
            tell("reload", "the basket with ${before.lines.size} lines is empty after the page is loaded again")
            return
        }
        if (after.lines.map { it.name to it.count } != before.lines.map { it.name to it.count }) {
            tell(
                "reload",
                "the basket holds other things after the page is loaded again: ${after.lines.joinToString {
                    "${it.count ?: 1} x '${it.name}'"
                }}",
            )
        }
        adds(after, "after the page was loaded again")
    }

    private suspend fun soldOutThing() {
        val shop = backToShop() ?: return
        val gone = shop.goods.firstOrNull(::soldOut) ?: return
        press(gone.add)
        val after = look() ?: return
        val more = (after.facts.number ?: 0) > (shop.facts.number ?: 0) || after.lines.any { same(it.name, gone.name) }
        if (more) tell("sold out", "'${gone.name}' can be put into the basket, although the shop says it is sold out")
    }

    /** "Free delivery from $100": an order of exactly that much is free of it. */
    private suspend fun freeDelivery() {
        val from = freeFrom ?: return
        emptied()
        val shop = backToShop() ?: return
        val goods = shop.goods.filter { !soldOut(it) && priceOf(it) != null }.distinctBy { it.name }
        val (one, other) = exactly(from, goods) ?: return
        for ((good, count) in listOfNotNull(one, other)) {
            press(look()?.goods?.firstOrNull { it.name == good.name }?.add)
            openBasket() ?: return
            repeat(count - 1) { press(line(good.name)?.plus) }
            if (other != null && good == one.first) backToShop() ?: return
        }
        val basket = look() ?: return
        val sums = basket.sums ?: return
        if (sums.goods?.compareTo(from) != 0) return
        val fee = sums.delivery ?: return
        if (fee.signum() > 0) {
            tell(
                "free",
                "an order of exactly ${PageTotals.plain(
                    from,
                )} pays ${PageTotals.plain(fee)} for delivery, although the page says '$freeWords'",
            )
        }
    }

    /** One or two things whose prices, taken a few times each, make exactly [sum]. */
    private fun exactly(
        sum: BigDecimal,
        goods: List<BasketRow>,
    ): Pair<Pair<BasketRow, Int>, Pair<BasketRow, Int>?>? {
        fun most(good: BasketRow) = minOf(MOST_PRESSED, stock[good.name] ?: MOST_PRESSED)
        for (one in goods) {
            for (count in 1..most(one)) {
                val left = sum - checkNotNull(priceOf(one)) * BigDecimal(count)
                if (left.signum() == 0) return (one to count) to null
                if (left.signum() < 0) break
                for (other in goods.filter { it.name > one.name }) {
                    val times = left.divideAndRemainder(checkNotNull(priceOf(other)))
                    if (times[1].signum() == 0 && times[0] <= BigDecimal(most(other))) return (one to count) to (other to times[0].toInt())
                }
            }
        }
        return null
    }

    /** Takes every line out again; an empty basket costs nothing. */
    private suspend fun emptied() {
        openBasket() ?: return
        for (turn in 0 until MOST_LINES) {
            val now = look() ?: return
            val first = now.lines.firstOrNull() ?: break
            press(first.remove ?: first.minus ?: return)
        }
        val left = look() ?: return
        if (left.lines.isNotEmpty()) return
        val total = left.sums?.total
        if (total != null && total.signum() > 0) tell("empty", "an empty basket costs ${PageTotals.plain(total)}")
        val number = left.facts.number
        if (number != null && number > 0) tell("count", "the number on the basket is $number, but nothing is left in it")
    }

    /** The shop again by the browser's way back, which keeps what a page only remembers; else by its address. */
    private suspend fun backToShop(): View? {
        look()?.takeIf { trace.currentUrl() == shopAddress && it.goods.isNotEmpty() }?.let { return it }
        repeat(MOST_BACK) {
            if (trace.currentUrl() != shopAddress && !wentBack()) return@repeat
        }
        val back = look()
        if (back != null && back.goods.isNotEmpty()) return back
        trace.openUrl(shopAddress)
        seenLast = null
        return look()?.takeIf { it.goods.isNotEmpty() }
    }

    private suspend fun wentBack(): Boolean =
        try {
            trace.back()
            seenLast = null
            true
        } catch (e: RunFailure) {
            // Loaded again, the page may have nothing before it.
            trace.note("the shop before the basket", StepStatus.SKIPPED, e.message)
            false
        }

    private suspend fun firstName(): String? = look()?.lines?.firstOrNull { line -> prices.keys.any { same(line.name, it) } }?.name

    private suspend fun line(name: String): BasketRow? = look()?.lines?.firstOrNull { it.name == name }

    private suspend fun press(mark: Int?) {
        if (mark == null) return
        trace.click(BasketFacts.selector(mark))
        seenLast = null
    }

    private suspend fun type(
        field: Int,
        value: String,
    ) {
        val selector = BasketFacts.selector(field)
        trace.fill(selector, value)
        trace.press(selector, "Tab")
        seenLast = null
    }

    /** The page once it stands still; read again only after something was done to it. */
    private suspend fun look(): View? {
        val address = trace.currentUrl()
        seenLast?.let { (at, view) -> if (at == address) return view }
        return read()?.also { seenLast = trace.currentUrl() to it }
    }

    private var seenLast: Pair<String, View>? = null

    private suspend fun read(): View? {
        var last: Pair<BasketFacts, String>? = null
        var calm = 0
        repeat(MAX_LOOKS) {
            delay(GAP)
            val facts = session.basketFacts() ?: return null
            val now = facts to session.snapshot().visibleText
            calm = if (now == last && session.networkObservation().pendingCalls == 0) calm + 1 else 0
            last = now
            if (calm >= CALM) return seen(View(facts, now.second))
        }
        return last?.let { seen(View(it.first, it.second)) }
    }

    /** Pieces the shop says it has, by name, and the amount it delivers for nothing from: read wherever they are said. */
    private val stock = HashMap<String, Int>()
    private var freeFrom: BigDecimal? = null
    private var freeWords = ""

    private fun seen(view: View): View {
        for (good in view.goods) {
            val left = good.texts.firstNotNullOfOrNull { IN_STOCK.find(it) } ?: continue
            stock[good.name] =
                left.groupValues
                    .drop(1)
                    .first { it.isNotEmpty() }
                    .toInt()
        }
        if (freeFrom == null) {
            val said = view.text.lines().firstOrNull { FREE_FROM.containsMatchIn(it) && MoneyTexts.values(it).isNotEmpty() }
            freeFrom = said?.let { MoneyTexts.values(it).first() }
            freeWords = said?.trim()?.take(SAID).orEmpty()
        }
        return view
    }

    private fun tell(
        about: String,
        words: String,
    ) {
        found.putIfAbsent(about, words)
    }

    private suspend fun outcome(judged: Int): ActionOutcome {
        val where = trace.addressOf(page)
        if (found.isEmpty()) {
            if (judged == 0) return notJudged("what was added could not be followed")
            return succeeded("The basket of $where holds, counts and sums what was put into it.")
        }
        trace.captureScreenshot()
        return failed(
            FailureReason.BASKET_WRONG,
            "${found.size} problem(s) with the basket of $where: ${found.values.joinToString("; ")}.",
        )
    }

    private fun notJudged(why: String) = succeeded("$NOT_JUDGED the basket of ${trace.addressOf(page)}: $why.")

    private companion object {
        const val THINGS = 3
        const val MOST_LINES = 8
        const val MOST_BACK = 3
        const val MOST_PRESSED = 12
        const val SUM_KEY = 6
        const val SAID = 100
        const val NO_CODE = "PETEKNOCODE"
        val ODD = listOf("-1", "1.5")
        val GAP = 150.milliseconds
        const val CALM = 2
        const val MAX_LOOKS = 40

        val BasketRow.count: Int? get() = quantity?.toIntOrNull()

        val SOLD_OUT =
            Regex(
                "(?:out of stock|sold out|unavailable|bitib|stokda yox|tükənib|нет в наличии|распродан|tükendi|stokta yok)",
                RegexOption.IGNORE_CASE,
            )
        val IN_STOCK =
            Regex(
                "(?<![\\d.,])(\\d{1,4})\\s*(?:pcs |pieces |items )?(?:in stock|left|available|ədəd qalıb|в наличии|adet kaldı)|" +
                    "(?:in stock|stock|stokda|в наличии|stokta)\\s*[:–-]?\\s*(\\d{1,4})(?![\\d.,])",
                RegexOption.IGNORE_CASE,
            )

        /** Only words that count the amount itself in: "over $100" leaves it open. */
        val FREE_FROM =
            Regex(
                "free (?:shipping|delivery).{0,40}(?:(?:from|at least|starting at|≥|>=)\\s*\\S?\\d|" +
                    "\\d\\S*\\s*(?:or more|and up|and above|\\+))|" +
                    "pulsuz çatdırılma.{0,40}\\d|\\d.{0,30}(?:başlayaraq|və daha çox).{0,20}pulsuz çatdırılma|" +
                    "бесплатная доставка от\\s*\\S?\\d",
                RegexOption.IGNORE_CASE,
            )

        fun priceOf(row: BasketRow): BigDecimal? =
            row.texts
                .firstNotNullOfOrNull { MoneyTexts.values(it).takeIf(List<BigDecimal>::isNotEmpty) }
                ?.singleOrNull()

        fun soldOut(row: BasketRow): Boolean = row.texts.any(SOLD_OUT::containsMatchIn)

        /** A basket may shorten a long name. */
        fun same(
            one: String,
            other: String,
        ): Boolean {
            if (one == other) return true
            if (minOf(one.length, other.length) < SHORTENED) return false
            return one.startsWith(other.dropLast(1)) || other.startsWith(one.trimEnd('.', '…'))
        }

        const val SHORTENED = 12
    }
}
