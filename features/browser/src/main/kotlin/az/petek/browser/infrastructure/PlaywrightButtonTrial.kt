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

package az.petek.browser.infrastructure

import az.petek.browser.domain.ButtonTrial
import az.petek.browser.domain.PageControl
import az.petek.browser.domain.PageControls
import az.petek.browser.domain.PressAnswer
import az.petek.browser.domain.VisitCounters
import com.google.gson.Gson
import com.microsoft.playwright.BrowserContext
import com.microsoft.playwright.Dialog
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.PlaywrightException
import com.microsoft.playwright.options.LoadState
import com.microsoft.playwright.options.Position
import com.microsoft.playwright.options.ScreenshotCaret
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * [ButtonTrial] on contexts of their own, each a [copy] of the session's with its [sessions] (sessionStorage by origin). What a
 * page wants to write as it opens is stopped ([HeldWrites]); from the first press on the only way out of the copy is shut
 * ([OnlyWayOut]), whoever wants to send: the page, a page loaded ahead or one that is gone already. What came of a press is told
 * by whoever sees it first: `press-watch.js` in the page,
 * the requests that were stopped, the browser itself (a dialog, a file, a tab), and last the look of the screen ([ScreenChange]):
 * a menu drawn by a style, a drawing or a part no script may look into is seen there only.
 */
internal class PlaywrightButtonTrial(
    private val copy: () -> Pair<BrowserContext, OnlyWayOut>,
    private val sessions: Map<String, List<List<String>>>,
    /** The scripts that stayed away from the tester's own pages too. */
    private val missing: MissingScripts,
    private val redact: (String) -> String,
    /** Runs what it is given on the session's thread. */
    private val thread: suspend (String, () -> Any?) -> Any?,
    /** Runs it there when its turn comes; nobody waits for it. */
    private val later: (() -> Unit) -> Unit,
) : ButtonTrial {
    /**
     * One request: its [name] without the query, a mark of all of it, body too, and one of all but its numbers ([alike]): news
     * asked for since the last time are the same question. The page never hears what a [beacon] brings.
     */
    private data class Asked(
        val name: String,
        val whole: Int,
        val alike: Int,
        val beacon: Boolean = false,
    ) {
        constructor(name: String, all: String, beacon: Boolean = false) :
            this(name, all.hashCode(), numberless(all).hashCode(), beacon)
    }

    /** What a sign seen after a press says. */
    private enum class Weight { SURE, UNSURE, NOTHING }

    /** One copy with its page. */
    private inner class Opened(
        private val context: BrowserContext,
        private val way: OnlyWayOut,
    ) {
        private val scripts = MissingScripts().also { it.watch(context) }
        val writes = HeldWrites(context, questions = true)
        val told = mutableListOf<String>()
        private val asked = mutableListOf<Asked>()
        val page: Page

        /** How many requests there were so far. */
        var requests = 0
            private set

        /** A script was asked for that could not come any more: whatever is silent may only wait for it. */
        private var cutOff = false

        /** The page wanted a worker or a call before the button was pressed. */
        var wantedEarly = false

        /** Why silence proves nothing here, or null. */
        val mute: PressAnswer? get() =
            when {
                writes.wantedSocket -> PressAnswer("it may have spoken through a WebSocket", sure = false, lasting = true)
                wantedEarly -> PressAnswer("the page wanted $BESIDE as the pointer came", sure = false)
                cutOff -> PressAnswer("a script of the page came too late", sure = false)
                else -> null
            }

        init {
            writes.hold()
            context.addInitScript("($SEED)(${Gson().toJson(sessions)})")
            context.addInitScript(BundledScripts.besideTheWay)
            // A window or a frame of the page has to have it before the browser is asked for its page.
            context.addInitScript(HeldSockets.SILENT)
            context.onRequest { request ->
                val whole = "${request.method()} ${request.url()}\n${PageWrites.bodyOf(request).orEmpty()}"
                requests++
                if (writes.everything && request.resourceType() == "script" && !counts(PageWrites.nameOf(request), page)) cutOff = true
                if (asked.size < MOST_ASKED) asked += Asked(PageWrites.nameOf(request), whole, beacon = request.resourceType() == "ping")
            }
            page = context.newPage()
            page.onDialog { dialog: Dialog ->
                told += "a dialog"
                runCatching { dialog.dismiss() }
            }
            page.onDownload { told += "a file" }
            page.onFileChooser { told += "a file window" }
            page.onPopup { tab ->
                told += "a window"
                runCatching { tab.close() }
            }
            if (!writes.holdSockets(
                    page,
                    silently = true,
                )
            ) {
                throw PlaywrightException("this browser cannot keep a page from opening a WebSocket")
            }
        }

        /** What was asked for since this was last called, a WebSocket too. */
        fun asked(): List<Asked> = (asked + writes.take().filter { it.startsWith(WEBSOCKET) }.map { Asked(it, it) }).also { asked.clear() }

        /** The scripts that did not come here alone; asked before the way is shut. */
        fun missing(): List<String> = scripts.besides(this@PlaywrightButtonTrial.missing)

        val isShut get() = writes.everything

        /** From now on nothing gets out, and what is under way ends. */
        fun shut() {
            if (isShut) return
            writes.holdEverything()
            way.shut()
        }

        /** Nothing gets out any more, now or later, and nobody finds a way in; from any thread. */
        fun end() = way.close()

        /** What the page sends as it goes must not get out either, and no route sees that. */
        fun leave() {
            end()
            runCatching { context.close() }
        }
    }

    @Volatile
    private var opened: Opened? = null

    @Volatile
    private var ended = false

    /** Requests the page sends by itself, seen while nobody pressed anything: news asked for every few seconds. */
    private val usual = mutableSetOf<Asked>()

    /** What followed a click on nothing in particular: a counter of clicks. */
    private val ofAnyClick = mutableSetOf<Asked>()

    /** What changes by itself or after any click, as `press-watch.js` marks it. */
    private var moving = emptyList<String>()

    override suspend fun open(
        address: String,
        watched: Duration,
    ): PageControls =
        thread("open $address to press its buttons") {
            leave()
            val now = begin()
            opened = now
            // Given up while it was made: whoever gave up did not see it.
            if (ended) {
                leave()
                throw PlaywrightException("the trial was thrown away")
            }
            now.page.navigate(address)
            settle(now.page)
            alive(now.page)
            wake(now)
            val stopped =
                now.writes.take() + listOfNotNull(BESIDE.takeIf { now.page.evaluate(WANTED) == true })
            val missing = now.missing()
            now.asked()
            if (watched.isPositive()) learn(now, watched)
            PageControls(
                read(now.page),
                now.page.url().substringBefore('?'),
                stopped.filterNot { it.startsWith(WEBSOCKET) || counts(it, now.page) },
                missing,
            )
        } as PageControls

    private fun begin(): Opened {
        val (context, way) = copy()
        return try {
            Opened(context, way)
        } catch (e: PlaywrightException) {
            way.close()
            runCatching { context.close() }
            throw e
        }
    }

    /** A page that never comes to rest answers no question, and one put to it would be waited for without an end. */
    private fun alive(page: Page) {
        page.waitForFunction("() => true", null, Page.WaitForFunctionOptions().setTimeout(BUSY_MS).setPollingInterval(LOOK_EVERY_MS))
    }

    /** Many a page loads its scripts only once somebody moves the pointer: that has to be over before nothing comes in any more. */
    private fun wake(now: Opened) {
        val before = now.requests
        toCorner(now.page)
        settleIfAsked(now, before)
        alive(now.page)
    }

    /** Waits for what was asked for since there were [before] requests, if anything was. */
    private fun settleIfAsked(
        now: Opened,
        before: Int,
    ) {
        now.page.waitForTimeout(LOOK_EVERY_MS)
        if (now.requests > before) settle(now.page)
    }

    /** Puts the pointer where the page as it is shown begins. */
    private fun toCorner(page: Page) {
        val corner = page.evaluate("() => [scrollX, scrollY]") as List<*>
        page.locator(PAGE).hover(
            Locator
                .HoverOptions()
                .setPosition((corner[0] as Number).toDouble(), (corner[1] as Number).toDouble())
                .setForce(true)
                .setTimeout(BUSY_MS),
        )
    }

    private fun settle(page: Page) {
        // A page that keeps asking never gets quiet; it had its time then.
        runCatching { page.waitForLoadState(LoadState.NETWORKIDLE, Page.WaitForLoadStateOptions().setTimeout(QUIET_MS)) }
        page.waitForTimeout(DRAWN_MS)
    }

    /** What moves within [watched], and what follows a click on nothing in particular (a counter of clicks, a kept time). */
    private fun learn(
        now: Opened,
        watched: Duration,
    ) {
        val page = now.page
        page.evaluate(BundledScripts.pressWatch)
        page.waitForTimeout(watched.inWholeMilliseconds.toDouble())
        now.shut()
        // A page may tell that its news stay away, once it asks for them again.
        page.waitForTimeout(NO_NEWS_MS)
        alive(page)
        usual += now.asked()
        val spot = page.evaluate(NOTHING_THERE) as? List<*>
        if (spot != null) {
            val at = Position((spot[0] as Number).toDouble(), (spot[1] as Number).toDouble())
            page.locator(PAGE).click(
                Locator
                    .ClickOptions()
                    .setPosition(at)
                    .setForce(true)
                    .setTimeout(BUSY_MS),
            )
            page.waitForTimeout(AFTER_CLICK_MS)
        }
        alive(page)
        ofAnyClick += now.asked().filter { weight(it, atOnce = false) == Weight.SURE }
        now.told.clear()
        moving =
            (page.evaluate("() => window.__petekPress ? window.__petekPress.moving() : []") as? List<*>)
                .orEmpty()
                .filterIsInstance<String>()
    }

    override suspend fun controls(): List<PageControl> =
        (thread("read what can be pressed") { read(current().page) } as List<*>).filterIsInstance<PageControl>()

    private fun read(page: Page): List<PageControl> =
        (page.evaluate(BundledScripts.pageControls) as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().mapNotNull {
            PageControl(
                selector = it["selector"] as? String ?: return@mapNotNull null,
                name = redact(it["name"] as? String ?: return@mapNotNull null),
                looksOnly = it["looks"] == true,
                beside = (it["beside"] as? Number)?.toInt() ?: 0,
                inMenu = it["menu"] == true,
                passed = (it["passed"] as? String)?.ifEmpty { null },
                besideField = it["filled"] == true,
            )
        }

    override suspend fun press(
        selector: String,
        within: Duration,
    ): PressAnswer? = thread("press $selector and watch") { press(current(), selector, within) } as PressAnswer?

    private fun press(
        now: Opened,
        selector: String,
        within: Duration,
    ): PressAnswer? {
        val page = now.page
        alive(page)
        val control: Locator = page.locator(selector).first()
        val before = now.requests
        control.scrollIntoViewIfNeeded()
        if (!now.isShut) {
            // What is scrolled to may load its script only now.
            settleIfAsked(now, before)
        }
        now.shut()
        // The pointer may still stand on what was pressed before.
        toCorner(page)
        page.waitForTimeout(LOOK_EVERY_MS)
        alive(page)
        page.evaluate(BundledScripts.pressWatch, moving)
        page.evaluate("(selector) => window.__petekPress.comes(selector)", selector)
        val without = ScreenChange(shot(page), page.also { it.waitForTimeout(LOOK_EVERY_MS) }.let(::shot))
        val around = areas(page, "around") + areas(page, "boxes")
        now.asked()
        control.hover()
        page.waitForTimeout(STILL_MS)
        alive(page)
        // Only what comes up counts: a row that is coloured under the pointer says nothing.
        if (page.evaluate("() => window.__petekPress.shown()") == true) return PressAnswer("something came up under the pointer")
        // A page fetched ahead under the pointer is not fetched again by the press.
        now
            .asked()
            .firstOrNull { !isCount(it, page) && !counts(it.name, page) && weight(it, atOnce = false) == Weight.SURE }
            ?.let { return requestOf(it) }
        val screen = ScreenChange(shot(page), page.also { it.waitForTimeout(STILL_MS) }.let(::shot))
        // No part of the page tells of it, but further away than the row of the control something looks different.
        if (without.differs(shot(page), around + areas(page, "boxes")) ==
            true
        ) {
            return PressAnswer("the screen changed under the pointer", sure = false)
        }
        now.told.clear()
        if (page.evaluate(WANTED) == true) now.wantedEarly = true
        page.evaluate("(selector) => window.__petekPress.begin(selector)", selector)
        val own = listOfNotNull(control.boundingBox()?.let { Area(it.x, it.y, it.width, it.height) })
        val aside = areas(page, "boxes")
        now.asked()
        control.click()
        val once = answer(now, within) ?: looks(screen, page, own, aside)
        // A part of a page may open by two clicks, as a file in a list does.
        if (once != null || control.evaluate(NO_BUTTON) != true) return once ?: now.mute
        control.dblclick()
        // Two clicks also mark the word they fall on.
        page.evaluate("() => getSelection() && getSelection().removeAllRanges()")
        return answer(now, TWICE) ?: looks(screen, page, own, aside) ?: now.mute
    }

    /** What moves is looked for before and after: a notice may have come up or gone meanwhile. */
    private fun looks(
        screen: ScreenChange,
        page: Page,
        own: List<Area>,
        aside: List<Area>,
    ): PressAnswer? =
        when (screen.differs(shot(page), own, aside + areas(page, "boxes"))) {
            true -> PressAnswer(LOOKS_DIFFERENT)
            false -> null
            null -> PressAnswer("too much of the screen moves by itself", sure = false)
        }

    /** The first thing that comes [within] that time and that the page does not do by itself, else what it may have done so. */
    private fun answer(
        now: Opened,
        within: Duration,
    ): PressAnswer? {
        var waited = 0L
        var unsure: PressAnswer? = null
        while (waited < within.inWholeMilliseconds) {
            now.page.waitForTimeout(LOOK_EVERY_MS)
            waited += LOOK_EVERY_MS.toLong()
            val one = answer(now, atOnce = waited <= AT_ONCE_MS) ?: continue
            if (one.sure) return one
            unsure = one
        }
        return unsure
    }

    private fun areas(
        page: Page,
        which: String,
    ): List<Area> =
        (page.evaluate("(which) => window.__petekPress[which]()", which) as? List<*>).orEmpty().filterIsInstance<List<*>>().map { sides ->
            val (left, top, wide, high) = sides.map { (it as Number).toDouble() }
            Area(left, top, wide, high)
        }

    /** A button may ask for the same news as the page does by itself: right [atOnce] nobody can tell whose question it was. */
    private fun weight(
        asked: Asked,
        atOnce: Boolean,
    ): Weight =
        when {
            usual.any { it.name == asked.name && it.whole == asked.whole } -> if (atOnce) Weight.UNSURE else Weight.NOTHING
            usual.any { numberless(it.name) == numberless(asked.name) && it.alike == asked.alike } -> Weight.UNSURE
            else -> Weight.SURE
        }

    private fun answer(
        now: Opened,
        atOnce: Boolean,
    ): PressAnswer? {
        val asked =
            now.asked().filterNot { isCount(it, now.page) }.groupBy {
                val weight = weight(it, atOnce)
                // It may be the site's own list of events: only what a click on nothing also brings is surely a count.
                if (weight == Weight.SURE && counts(it.name, now.page)) Weight.UNSURE else weight
            }
        asked[Weight.SURE]?.let { return requestOf(it.first()) }
        now.told.firstOrNull()?.let { return PressAnswer(it) }
        val unsure = asked[Weight.UNSURE]?.let { PressAnswer("a request that may be none of the button's", sure = false) }
        return try {
            alive(now.page)
            val said = now.page.evaluate("(left) => (window.__petekPress ? window.__petekPress.answer() : left)", LEFT) as? String
            when {
                said != null -> PressAnswer(said, leads = said == LEFT)
                now.page.evaluate(MAYBE) == true -> PressAnswer("a change that also comes by itself", sure = false)
                else -> unsure
            }
        } catch (e: PlaywrightException) {
            if (!PlaywrightFailures.isNavigation(e.message.orEmpty())) throw e
            PressAnswer(LEFT, leads = true)
        }
    }

    /** One that asks for something would show it, had it been let; one that writes leads nowhere. */
    private fun requestOf(asked: Asked) = PressAnswer("a request", leads = asked.name.startsWith("GET "))

    /** A count of clicks may name what was clicked: then only its address is the same as after a click on nothing. */
    private fun isCount(
        asked: Asked,
        page: Page,
    ) = VisitCounters.covers(asked.name) || asked in ofAnyClick ||
        ((asked.beacon || counts(asked.name, page)) && ofAnyClick.any { it.beacon == asked.beacon && it.name == asked.name })

    private fun counts(
        sent: String,
        page: Page,
    ) = VisitCounters.probablyCovers(sent, page.url())

    /** With the caret as it is: hiding it for the picture changes the page, which would be an answer. */
    private fun shot(page: Page): ByteArray = page.screenshot(Page.ScreenshotOptions().setCaret(ScreenshotCaret.INITIAL))

    private fun current(): Opened = opened ?: throw PlaywrightException("no page is open to press anything on")

    private fun leave() {
        opened?.leave()
        opened = null
    }

    override fun close() {
        ended = true
        opened?.end()
        later { leave() }
    }

    private companion object {
        /** What `press-watch.js` tells of another address too. */
        const val LEFT = "another address"
        const val LOOKS_DIFFERENT = "the screen looks different"
        const val MAYBE = "() => !!window.__petekPress && window.__petekPress.maybe()"
        const val PAGE = "html"
        const val MOST_ASKED = 2_000

        /** Numbers, and names of things made of them. */
        val NUMBERS = Regex("[0-9a-fA-F-]+")

        fun numberless(text: String) = NUMBERS.replace(text) { found -> if (found.value.any(Char::isDigit)) "#" else found.value }

        const val NO_NEWS_MS = 3_000.0
        const val WEBSOCKET = "WEBSOCKET "
        const val QUIET_MS = 3_000.0
        const val DRAWN_MS = 700.0
        const val AFTER_CLICK_MS = 700.0
        const val STILL_MS = 300.0
        const val LOOK_EVERY_MS = 100.0
        const val AT_ONCE_MS = 200L

        /** Far longer than a page needs that is only slow. */
        const val BUSY_MS = 10_000.0
        val TWICE = 700.milliseconds
        const val WANTED = "() => window.__petekWanted === true"
        const val BESIDE = "a call or a worker of its own"
        const val NO_BUTTON = "(el) => !el.matches('button, a, input, [role]')"

        /** The sessionStorage of the page's origin, put in before the first script of a new tab runs. */
        const val SEED =
            "(all) => { try { const own = all[location.origin]; if (!own || window !== window.top || sessionStorage.length) return; " +
                "for (const [name, value] of own) sessionStorage.setItem(name, value); } catch (e) { /* none to put in */ } }"

        /** A place of the shown page with nothing to press or to type in, near its middle first. */
        const val NOTHING_THERE =
            "() => { for (const y of [0.5, 0.3, 0.7, 0.9, 0.1]) for (const x of [0.02, 0.98, 0.5, 0.25, 0.75]) { " +
                "const at = [innerWidth * x, innerHeight * y]; const el = document.elementFromPoint(...at); " +
                "if (el && getComputedStyle(el).cursor !== 'pointer' && " +
                "!el.closest('a, button, input, select, textarea, label, summary, iframe, [role], [onclick], [tabindex]')) return [at[0] + scrollX, at[1] + scrollY]; } return null; }"
    }
}
