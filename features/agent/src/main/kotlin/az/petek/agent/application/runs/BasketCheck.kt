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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.math.BigDecimal
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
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

    /** What the basket calls each thing that was added, by its name in the shop. */
    private val lineNames = mutableMapOf<String, String>()

    /** What the shop asks for each thing, by its name. */
    private val prices = LinkedHashMap<String, BigDecimal>()

    /** What this check put in: nothing else is ever taken out. */
    private val added = LinkedHashSet<String>()

    /** What was really compared, and what is still in the basket at the end. */
    private val compared = LinkedHashSet<String>()
    private var left = ""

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
        goods.forEach { good -> priceOf(good)?.let { prices[good.name] = it } }
        if (shop.facts.number == null && !opensEmpty(shop)) return notJudged("nothing says whether the basket is empty")
        val why =
            try {
                tried(goods)
            } finally {
                // A step that ran out of time still takes out what it put in.
                withContext(NonCancellable) { withTimeoutOrNull(CLEANUP) { attempt { emptied() } } }
            }
        return outcome(why)
    }

    /** Whether the basket, which shows no number on its button, is empty: only its own words tell. */
    private suspend fun opensEmpty(shop: View): Boolean {
        press(shop.facts.opener ?: return false)
        val basket = look() ?: return false
        return basket.lines.isEmpty() && EMPTY.containsMatchIn(basket.text) && backToShop() != null
    }

    /** Fills the basket and compares; why it could not be followed, or null. */
    private suspend fun tried(goods: List<BasketRow>): String? {
        val chosen = fill(goods.take(THINGS).map { it.name }) ?: return "what was added could not be followed"
        val basket = openBasket() ?: return "no basket was found after adding to it"
        // Another kind of page than a list of what was added: nothing can be said about it.
        if (chosen.none { name ->
                basket.lines.any { nameOf(it) == name }
            }
        ) {
            return "the basket shows none of what was added in a way that can be read"
        }
        holds(basket, chosen)
        val parts =
            listOf(
                "'+' and '−'" to ::morePieces,
                "odd quantities" to ::oddQuantities,
                "taking one out" to ::oneTakenOut,
                "an unknown code" to ::unknownCode,
                "loading it again" to ::loadedAgain,
                "a thing that is sold out" to ::soldOutThing,
                "free delivery" to ::freeDelivery,
            )
        for ((_, part) in parts) {
            if (started.elapsedNow() > limit) break
            attempt { part() }
        }
        return null
    }

    /** A button that went away or is covered ends one part, not the whole check. */
    private suspend fun attempt(part: suspend () -> Unit) {
        try {
            part()
        } catch (e: BrowserActionException) {
            trace.note("a part of the basket", StepStatus.SKIPPED, e.message)
        }
    }

    /** Puts [names] in one by one; those that really went in, or null when something else came up. */
    private suspend fun fill(names: List<String>): List<String>? {
        for (name in names) {
            // A shop may lead to the basket after every thing that is added.
            val before = (if (added.isEmpty()) look() else backToShop()) ?: return null
            val good = before.goods.firstOrNull { it.name == name } ?: continue
            press(good.add ?: continue)
            added += name
            val after = look() ?: return null
            if (trace.currentUrl() != shopAddress || after.lines.isNotEmpty()) continue
            if (before.facts.number != null && after.facts.number == before.facts.number) {
                // A window that asks which kind is wanted, or a sign-in, may have come up instead.
                if (after.goods.none { it.name == name }) return null
                if (!asksSomething() && !says(before, after)) {
                    tell("count", "the number on the basket stays ${before.facts.number} after '$name' is added")
                }
            }
            if (after.facts.number != null) compared += "the number on its button"
        }
        return added.toList()
    }

    private suspend fun asksSomething(): Boolean = session.snapshot().dialogText.isNotEmpty()

    /** Whether the page answered with words it did not show before. */
    private fun says(
        before: View,
        after: View,
    ): Boolean {
        val old = before.text.lines().toSet()
        return after.text.lines().any { line -> line !in old && line.any(Char::isLetter) }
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
        compared += "its things"
        for (name in chosen) {
            val line = basket.lines.firstOrNull { nameOf(it) == name }
            if (line == null) {
                // "Mug, blue" may be what is called "Mug" in the shop.
                if (basket.lines.none { alike(it.name, name) }) tell("missing", "'$name' was added, but the basket does not show it")
                continue
            }
            val price = prices[name] ?: continue
            val amounts = line.texts.flatMap(MoneyTexts::amounts).flatMap { it.readings }
            val count = line.count
            if (count == null && line.quantity != null) continue
            if (amounts.isNotEmpty()) compared += "its prices"
            if (amounts.isNotEmpty() && amounts.none { OrderSums.near(it, price) || OrderSums.near(it, price * BigDecimal(count ?: 1)) }) {
                val shown = amounts.joinToString(" or ") { PageTotals.plain(it) }
                tell("price", "'$name' costs ${PageTotals.plain(price)} in the shop and $shown in the basket")
            }
            if (count != null && count > 1) tell("twice", "'$name' was added once, but the basket holds $count of it")
        }
        basket.lines.filter { line -> chosen.none { alike(line.name, it) } }.forEach {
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
        if (sums != null) compared += "its sums"
        sums?.problems()?.forEach { tell("sum ${it.substringAfter("shows ").take(SUM_KEY)}", "the basket $it") }
        val lines =
            basket.lines.map { line ->
                val price = nameOf(line)?.let(prices::get)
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
        val was = look() ?: return
        press(line(name)?.plus ?: return)
        val after = line(name)?.count ?: return
        val now = look() ?: return
        val stock = nameOf(name)?.let(stock::get)
        // One per customer, or the last piece: a number that stays is right then, and many a shop says so.
        val full = after == before && (stock == null || before >= stock || says(was, now))
        if (after != before + 1 && !full) tell("plus", "one press of '+' turns $before of '$name' into $after")
        compared += "'+' and '−'"
        adds(now, "after '+' beside '$name'")
        if (stock == null) return
        if (stock > MOST_PRESSED) return
        while ((line(name)?.count ?: return) <= stock) {
            val count = line(name)?.count ?: return
            press(line(name)?.plus ?: break)
            if (line(name)?.count == count) break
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
        if (!takenOut(out.remove ?: return)) return
        val after = look() ?: return
        compared += "taking one out"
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
        compared += "an unknown code"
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
        compared += "loading it again"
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
        press(gone.add ?: return)
        added += gone.name
        val after = look() ?: return
        compared += "a thing that is sold out"
        val more = (after.facts.number ?: 0) > (shop.facts.number ?: 0) || after.lines.any { nameOf(it) == gone.name }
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
            press(look()?.goods?.firstOrNull { it.name == good.name }?.add ?: return)
            added += good.name
            openBasket() ?: return
            repeat(count - 1) { press(line(good.name)?.plus ?: return) }
            if (other != null && good == one.first) backToShop() ?: return
        }
        val basket = look() ?: return
        val sums = basket.sums ?: return
        if (sums.goods?.compareTo(from) != 0) return
        val fee = sums.delivery ?: return
        compared += "free delivery"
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

    /** Takes out what this check put in; what stays is named in the outcome. An empty basket costs nothing. */
    private suspend fun emptied() {
        left = ""
        if (added.isEmpty()) return
        val basket = openBasket()
        if (basket == null) {
            // Nobody saw it empty, unless its number says so.
            if (look()?.facts?.number != 0) left = added.joinToString { "'$it'" }
            return
        }
        var presses = 0
        while (presses++ < MOST_TAKEN) {
            val now = look() ?: break
            val mine = now.lines.firstOrNull { line -> added.any { lineOf(it, now.lines) == line.name } } ?: break
            if (!takenOut(mine.remove ?: mine.minus ?: break)) break
            val after = look() ?: break
            if (after.lines.map { it.name to it.count } != now.lines.map { it.name to it.count }) continue
            // The button that takes a line out did nothing: one piece less, if there is a way.
            if (mine.remove == null) break
            press(line(mine.name)?.minus ?: break)
        }
        val after = look()
        left = after?.lines?.joinToString { "${it.count ?: 1} x '${it.name}'" } ?: added.joinToString { "'$it'" }
        if (after == null || left.isNotEmpty()) return
        val total = after.sums?.total
        if (total != null && total.signum() > 0) tell("empty", "an empty basket costs ${PageTotals.plain(total)}")
        val number = after.facts.number
        if (number != null && number > 0) tell("count", "the number on the basket is $number, but nothing is left in it")
    }

    /**
     * What the basket calls the added thing [name]; asked once, so that "Mug, blue" of somebody before is not taken for the
     * "Mug" that is out already.
     */
    private fun lineOf(
        name: String,
        lines: List<BasketRow>,
    ): String? =
        lineNames[name]
            ?: (lines.firstOrNull { it.name == name } ?: lines.firstOrNull { alike(it.name, name) })
                ?.name
                ?.also { lineNames[name] = it }

    /**
     * Presses [mark], which takes something out, and answers the window that asks about it; false when it cannot be answered.
     * Only a button that was not there before is an answer: the one that orders may stand in the same window.
     */
    private suspend fun takenOut(mark: Int): Boolean {
        val before = session.snapshot()
        val lines = look()?.lines.orEmpty()
        press(mark)
        val after = look() ?: return false
        val now = session.snapshot()
        val fresh = Confirmation.fresh(before.elements, now.elements).filter { it.inDialog }
        val asksOnly = before.dialogText.isEmpty() && MoneyTexts.values(now.dialogText).isEmpty()
        val yes = fresh.filter { Confirmation.takesOut(it, asksOnly) }
        val less = fewer(lines, after.lines)
        // A window that hides the whole basket has not taken it out yet.
        if (yes.isEmpty()) return fresh.isEmpty() || (less && (after.lines.isNotEmpty() || lines.size == 1))
        if (less && after.lines.isNotEmpty()) return true
        val answer = yes.singleOrNull() ?: return false
        trace.paced("press '${answer.name}'") { session.click(answer.ref) }
        seenLast = null
        look()
        return Confirmation.fresh(before.elements, session.snapshot().elements).none { it.inDialog && it.name == answer.name }
    }

    /** Whether there is less of anything than in [before]; a basket that slides in shows the lines of the page once more. */
    private fun fewer(
        before: List<BasketRow>,
        after: List<BasketRow>,
    ): Boolean =
        before.groupBy { it.name }.any { (name, same) ->
            val now = after.filter { it.name == name }
            now.size < same.size || now.sumOf { it.count ?: 1 } < same.sumOf { it.count ?: 1 }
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

    private suspend fun firstName(): String? = look()?.lines?.firstOrNull { nameOf(it) != null }?.name

    private suspend fun line(name: String): BasketRow? = look()?.lines?.firstOrNull { it.name == name }

    /** What the shop calls the thing of [line]; null when no name, or more than one, fits. */
    private fun nameOf(line: BasketRow): String? = nameOf(line.name)

    private fun nameOf(shown: String): String? {
        prices.keys.singleOrNull { it.equals(shown, ignoreCase = true) }?.let { return it }
        // A basket may shorten a long name, and says so by three dots.
        val start = SHORTENED.matchEntire(shown)?.groupValues?.get(1) ?: return null
        return prices.keys.singleOrNull { it.startsWith(start, ignoreCase = true) }
    }

    /** Whether the two may name one thing: too little to find fault with either. */
    private fun alike(
        line: String,
        name: String,
    ): Boolean {
        val shown = SHORTENED.matchEntire(line)?.groupValues?.get(1) ?: line
        return shown.isNotEmpty() && (name.startsWith(shown, ignoreCase = true) || shown.startsWith(name, ignoreCase = true))
    }

    private suspend fun press(mark: Int) {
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
            // With another amount beside it ("Delivery $5, free from $50") nobody can tell which one is meant.
            val said = view.text.lines().firstOrNull { FREE_FROM.containsMatchIn(it) && MoneyTexts.values(it).size == 1 }
            freeFrom = said?.let { MoneyTexts.values(it).single() }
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

    private suspend fun outcome(why: String?): ActionOutcome {
        val where = trace.addressOf(page)
        val stays = if (left.isEmpty()) "" else " Left in the basket, take it out by hand: $left."
        if (found.isEmpty()) {
            if (why != null || compared.isEmpty()) return notJudged(why ?: "nothing in it could be compared", stays)
            return succeeded(
                "The basket of $where holds, counts and sums what was put into it (compared: ${compared.joinToString()}).$stays",
            )
        }
        trace.captureScreenshot()
        return failed(
            FailureReason.BASKET_WRONG,
            "${found.size} problem(s) with the basket of $where: ${found.values.joinToString("; ")}.$stays",
        )
    }

    private fun notJudged(
        why: String,
        stays: String = "",
    ) = succeeded("$NOT_JUDGED the basket of ${trace.addressOf(page)}: $why.$stays")

    private companion object {
        const val THINGS = 3
        const val MOST_TAKEN = 60
        val CLEANUP = 45.seconds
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
                "(?<![\\d.,])(\\d{1,4})\\s*(?:pcs |pieces |items )?" +
                    "(?:in stock|left(?! (?!in )\\p{L})|available(?! \\p{L})|ədəd qalıb|в наличии|adet kaldı)|" +
                    "^[^\\p{L}\\d]*(?:in stock|stock|stokda|в наличии|stokta)\\s*[:(–-]?\\s*(\\d{1,4})\\)?\\s*(?:pcs|pieces|items|units|left|ədəd|шт\\.?|adet)?$",
                RegexOption.IGNORE_CASE,
            )
        val EMPTY =
            Regex(
                "(?<!\\p{L})(?:empty|no (?:items|products)|nothing in|boşdur|boş|heç nə|məhsul yoxdur|пуст\\p{L}*|нет товаров|ürün (?:yok|bulunm))(?!\\p{L})",
                RegexOption.IGNORE_CASE,
            )

        /** Only words that count the amount itself in: "over $100" leaves it open. */
        val FREE_FROM =
            Regex(
                "free (?:shipping|delivery).{0,40}(?:(?:from|at least|starting at|≥|>=)\\s*\\S?\\d|" +
                    "\\d\\S*\\s*(?:or more|and up|and above|\\+))|" +
                    "pulsuz çatdırılma.{0,40}\\d.{0,20}(?:başlayaraq|və (?:daha çox|yuxarı))|" +
                    "\\d.{0,30}(?:başlayaraq|və daha çox).{0,20}pulsuz çatdırılma|" +
                    "бесплатная доставка от\\s*\\S?\\d",
                RegexOption.IGNORE_CASE,
            )

        /** The one price of a thing; "from $5 to $9" has none, and neither has one with a second price beside it. */
        fun priceOf(row: BasketRow): BigDecimal? =
            row.texts
                .flatMap(MoneyTexts::values)
                .distinctBy { it.stripTrailingZeros() }
                .singleOrNull()

        fun soldOut(row: BasketRow): Boolean = row.texts.any(SOLD_OUT::containsMatchIn)

        val SHORTENED = Regex("(.{4,}?)\\s*(?:…|\\.{3})")
    }
}
