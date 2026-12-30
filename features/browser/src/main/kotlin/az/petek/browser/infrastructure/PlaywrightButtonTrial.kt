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
import com.microsoft.playwright.options.ScreenshotCaret
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * [ButtonTrial] on contexts of their own, each a [copy] of the session's with its [sessions] (sessionStorage by origin). What a
 * page wants to write as it opens is stopped by [hold]; from the first press on the only way out of the copy is shut
 * ([OnlyWayOut]), whoever wants to send: the page, a worker, a page loaded ahead or one that is gone already. What came of a press is told by whoever sees it first: `press-watch.js` in the page,
 * the requests that were stopped, the browser itself (a dialog, a file, a tab), and last the look of the screen ([ScreenChange]):
 * a menu drawn by a style, a drawing or a part no script may look into is seen there only.
 */
internal class PlaywrightButtonTrial(
    private val copy: () -> Pair<BrowserContext, OnlyWayOut>,
    private val sessions: Map<String, List<List<String>>>,
    private val hold: (BrowserContext) -> HeldWrites,
    private val redact: (String) -> String,
    /** Runs what it is given on the session's thread. */
    private val thread: suspend (String, () -> Any?) -> Any?,
) : ButtonTrial {
    /** One request: its [name] without the query, and all of it, body too; the page never hears what a [beacon] brings. */
    private data class Asked(
        val name: String,
        val whole: String,
        val beacon: Boolean = false,
    )

    /** One copy with its page. */
    private inner class Opened(
        private val context: BrowserContext,
        private val way: OnlyWayOut,
    ) {
        val writes = hold(context)
        val told = mutableListOf<String>()
        private val asked = mutableListOf<Asked>()
        val page: Page

        init {
            writes.hold()
            context.addInitScript("($SEED)(${Gson().toJson(sessions)})")
            context.addInitScript(BESIDE_THE_WAY)
            context.onRequest { request ->
                val whole = "${request.method()} ${request.url()}\n${PageWrites.bodyOf(request).orEmpty()}"
                asked += Asked(PageWrites.nameOf(request), whole, beacon = request.resourceType() == "ping")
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
            if (!writes.holdSockets(page)) throw PlaywrightException("this browser cannot keep a page from opening a WebSocket")
        }

        /** What was asked for since this was last called, a WebSocket too. */
        fun asked(): List<Asked> = (asked + writes.take().filter { it.startsWith(WEBSOCKET) }.map { Asked(it, it) }).also { asked.clear() }

        /** From now on nothing gets out, and what is under way ends. */
        fun shut() {
            if (writes.everything) return
            writes.everything = true
            way.shut()
        }

        /** What the page sends as it goes must not get out either, and no route sees that. */
        fun leave() {
            way.shut()
            runCatching { context.close() }
            way.close()
        }
    }

    private var opened: Opened? = null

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
            now.page.navigate(address)
            settle(now.page)
            alive(now.page)
            val stopped =
                now.writes.take() + listOfNotNull(BESIDE.takeIf { now.page.evaluate("() => window.__petekWanted === true") == true })
            now.asked()
            if (watched.isPositive()) learn(now, watched)
            PageControls(
                read(now.page),
                now.page.url().substringBefore('?'),
                stopped.filterNot { it.startsWith(WEBSOCKET) || counts(it, now.page) },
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
        alive(page)
        usual += now.asked()
        val spot = page.evaluate(NOTHING_THERE) as? List<*>
        if (spot != null) {
            page.mouse().click((spot[0] as Number).toDouble(), (spot[1] as Number).toDouble())
            page.waitForTimeout(AFTER_CLICK_MS)
        }
        alive(page)
        ofAnyClick += now.asked() - usual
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
        control.scrollIntoViewIfNeeded()
        now.shut()
        // The pointer may still stand on what was pressed before.
        page.mouse().move(0.0, 0.0)
        page.waitForTimeout(LOOK_EVERY_MS)
        alive(page)
        page.evaluate(BundledScripts.pressWatch, moving)
        page.evaluate("() => window.__petekPress.comes()")
        now.asked()
        control.hover()
        page.waitForTimeout(STILL_MS)
        alive(page)
        // Only what comes up counts: a row that is coloured under the pointer says nothing.
        if (page.evaluate("() => window.__petekPress.shown()") == true) return PressAnswer("something came up under the pointer")
        // A page fetched ahead under the pointer is not fetched again by the press.
        now.asked().firstOrNull { it !in usual && !isCount(it, page) }?.let { return requestOf(it) }
        val screen = ScreenChange(shot(page), page.also { it.waitForTimeout(STILL_MS) }.let(::shot))
        now.told.clear()
        page.evaluate("(selector) => window.__petekPress.begin(selector)", selector)
        val own = listOfNotNull(control.boundingBox()?.let { Area(it.x, it.y, it.width, it.height) })
        val aside = movingAreas(page)
        now.asked()
        control.click()
        answer(now, within)?.let { return it }
        if (screen.differs(shot(page), own, aside)) return PressAnswer(LOOKS_DIFFERENT)
        // A part of a page may open by two clicks, as a file in a list does.
        if (control.evaluate(NO_BUTTON) != true) return null
        control.dblclick()
        // Two clicks also mark the word they fall on.
        page.evaluate("() => getSelection() && getSelection().removeAllRanges()")
        return answer(now, TWICE) ?: PressAnswer(LOOKS_DIFFERENT).takeIf { screen.differs(shot(page), own, aside) }
    }

    /** The first thing that comes [within] that time. */
    private fun answer(
        now: Opened,
        within: Duration,
    ): PressAnswer? {
        var waited = 0L
        while (waited < within.inWholeMilliseconds) {
            now.page.waitForTimeout(LOOK_EVERY_MS)
            waited += LOOK_EVERY_MS.toLong()
            answer(now, atOnce = waited <= AT_ONCE_MS)?.let { return it }
        }
        return null
    }

    private fun movingAreas(page: Page): List<Area> =
        (page.evaluate("() => window.__petekPress.boxes()") as? List<*>).orEmpty().filterIsInstance<List<*>>().map { sides ->
            val (left, top, wide, high) = sides.map { (it as Number).toDouble() }
            Area(left, top, wide, high)
        }

    /** What the page asks for by itself too is an answer only right [atOnce]: a button may ask for the same news. */
    private fun answer(
        now: Opened,
        atOnce: Boolean,
    ): PressAnswer? {
        now.asked().firstOrNull { (atOnce || it !in usual) && !isCount(it, now.page) }?.let { return requestOf(it) }
        now.told.firstOrNull()?.let { return PressAnswer(it) }
        return try {
            alive(now.page)
            val said = now.page.evaluate("(left) => (window.__petekPress ? window.__petekPress.answer() : left)", LEFT) as? String
            said?.let { PressAnswer(it, leads = it == LEFT) }
        } catch (e: PlaywrightException) {
            if (!PlaywrightFailures.isNavigation(e.message.orEmpty())) throw e
            PressAnswer(LEFT, leads = true)
        }
    }

    /** One that asks for something would show it, had it been let; one that writes leads nowhere. */
    private fun requestOf(asked: Asked) = PressAnswer("a request", leads = asked.name.startsWith("GET "))

    /** A count of clicks may name what was clicked. */
    private fun isCount(
        asked: Asked,
        page: Page,
    ) = counts(asked.name, page) || asked in ofAnyClick || (asked.beacon && ofAnyClick.any { it.beacon && it.name == asked.name })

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

    override suspend fun close() {
        thread("throw the copy away") { leave() }
    }

    private companion object {
        /** What `press-watch.js` tells of another address too. */
        const val LEFT = "another address"
        const val LOOKS_DIFFERENT = "the screen looks different"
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
        const val BESIDE = "a call or a worker of its own"
        const val NO_BUTTON = "(el) => !el.matches('button, a, input, [role]')"

        /**
         * A call to another person goes past every proxy, and what a SharedWorker writes past every route, so both are only
         * noted. A page asks for leave to notify when nobody has said no yet.
         */
        const val BESIDE_THE_WAY =
            "(() => { for (const name of ['RTCPeerConnection', 'webkitRTCPeerConnection', 'WebTransport', 'WebSocketStream', " +
                "'SharedWorker']) if (window[name]) " +
                "window[name] = class { constructor() { window.__petekWanted = true; " +
                "throw new DOMException('not opened', 'SecurityError'); } }; " +
                "if (window.Notification) Object.defineProperty(Notification, 'permission', { get: () => 'default' }); })()"

        /** The sessionStorage of the page's origin, put in before the first script of a new tab runs. */
        const val SEED =
            "(all) => { try { const own = all[location.origin]; if (!own || window !== window.top || sessionStorage.length) return; " +
                "for (const [name, value] of own) sessionStorage.setItem(name, value); } catch (e) { /* none to put in */ } }"

        /** A place of the shown page with nothing to press or to type in, near its middle first. */
        const val NOTHING_THERE =
            "() => { for (const y of [0.5, 0.3, 0.7, 0.9, 0.1]) for (const x of [0.02, 0.98, 0.5, 0.25, 0.75]) { " +
                "const at = [innerWidth * x, innerHeight * y]; const el = document.elementFromPoint(...at); " +
                "if (el && getComputedStyle(el).cursor !== 'pointer' && " +
                "!el.closest('a, button, input, select, textarea, label, summary, iframe, [role], [onclick], [tabindex]')) return at; } return null; }"
    }
}
