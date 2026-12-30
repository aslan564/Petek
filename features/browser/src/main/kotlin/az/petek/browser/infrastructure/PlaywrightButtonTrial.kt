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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * [ButtonTrial] on contexts of their own, each a [copy] of the session's with its [sessions] (sessionStorage by origin), and
 * with every request passing through [hold]. What came of a press is told by whoever sees it first: `press-watch.js` in the page,
 * the requests that were stopped, the browser itself (a dialog, a file, a tab), and last the look of the screen ([ScreenChange]):
 * a menu drawn by a style, a drawing or a part no script may look into is seen there only.
 */
internal class PlaywrightButtonTrial(
    private val copy: () -> BrowserContext,
    private val sessions: Map<String, List<List<String>>>,
    private val hold: (BrowserContext) -> HeldWrites,
    private val redact: (String) -> String,
    /** Runs what it is given on the session's thread. */
    private val thread: suspend (String, () -> Any?) -> Any?,
) : ButtonTrial {
    /** One copy with its page. */
    private inner class Opened(
        val context: BrowserContext,
    ) {
        val writes = hold(context)
        val told = mutableListOf<String>()
        val page: Page

        init {
            writes.hold()
            context.addInitScript("($SEED)(${Gson().toJson(sessions)})")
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

        /** What the page sends as it goes must not get out either, and no route sees that: the network goes first. */
        fun leave() {
            runCatching { context.setOffline(true) }
            runCatching { context.close() }
        }
    }

    private var opened: Opened? = null

    /** Requests the page sends by itself: a counter, news asked for every few seconds. */
    private val usual = mutableSetOf<String>()

    override suspend fun open(
        address: String,
        watched: Duration,
    ): PageControls =
        thread("open $address to press its buttons") {
            leave()
            val now = Opened(copy())
            opened = now
            now.page.navigate(address)
            settle(now.page)
            val stopped = now.writes.take()
            usual += stopped
            val moving = if (watched.isPositive()) learn(now, watched) else emptySet()
            PageControls(
                read(now.page),
                moving,
                now.page.url().substringBefore('?'),
                stopped.filterNot {
                    WEBSOCKET in it ||
                        counts(it, now.page)
                },
            )
        } as PageControls

    private fun settle(page: Page) {
        // A page that keeps asking never gets quiet; it had its time then.
        runCatching { page.waitForLoadState(LoadState.NETWORKIDLE, Page.WaitForLoadStateOptions().setTimeout(QUIET_MS)) }
        page.waitForTimeout(DRAWN_MS)
    }

    /** What moves within [watched], and what follows a click on nothing in particular (a counter of clicks, a kept time). */
    private fun learn(
        now: Opened,
        watched: Duration,
    ): Set<String> {
        val page = now.page
        page.evaluate(BundledScripts.pressWatch)
        page.waitForTimeout(watched.inWholeMilliseconds.toDouble())
        now.writes.everything = true
        val spot = page.evaluate(NOTHING_THERE) as? List<*>
        if (spot != null) {
            page.mouse().click((spot[0] as Number).toDouble(), (spot[1] as Number).toDouble())
            page.waitForTimeout(AFTER_CLICK_MS)
        }
        usual += now.writes.take()
        now.told.clear()
        return (page.evaluate("() => window.__petekPress ? window.__petekPress.moving() : []") as? List<*>)
            .orEmpty()
            .filterIsInstance<String>()
            .toSet()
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
        moving: Set<String>,
        within: Duration,
    ): PressAnswer? = thread("press $selector and watch") { press(current(), selector, moving, within) } as PressAnswer?

    private fun press(
        now: Opened,
        selector: String,
        moving: Set<String>,
        within: Duration,
    ): PressAnswer? {
        val page = now.page
        val control: Locator = page.locator(selector).first()
        control.scrollIntoViewIfNeeded()
        now.writes.everything = true
        // The pointer may still stand on what was pressed before.
        page.mouse().move(0.0, 0.0)
        page.waitForTimeout(LOOK_EVERY_MS)
        page.evaluate(BundledScripts.pressWatch, moving.toList())
        page.evaluate("() => window.__petekPress.comes()")
        control.hover()
        page.waitForTimeout(STILL_MS)
        // Only what comes up counts: a row that is coloured under the pointer says nothing.
        if (page.evaluate("() => window.__petekPress.shown()") == true) return PressAnswer("something came up under the pointer")
        val screen = ScreenChange(shot(page), page.also { it.waitForTimeout(STILL_MS) }.let(::shot))
        now.writes.take().filterTo(usual) { !counts(it, page) }
        now.told.clear()
        page.evaluate("(selector) => window.__petekPress.begin(selector)", selector)
        val own = listOfNotNull(control.boundingBox()?.let { Area(it.x, it.y, it.width, it.height) }) + movingAreas(page)
        control.click()
        var left = within.inWholeMilliseconds
        while (left > 0) {
            page.waitForTimeout(LOOK_EVERY_MS)
            left -= LOOK_EVERY_MS.toLong()
            answer(now)?.let { return it }
        }
        return if (screen.differs(shot(page), own)) PressAnswer("the screen looks different") else null
    }

    private fun movingAreas(page: Page): List<Area> =
        (page.evaluate("() => window.__petekPress.boxes()") as? List<*>).orEmpty().filterIsInstance<List<*>>().map { sides ->
            val (left, top, wide, high) = sides.map { (it as Number).toDouble() }
            Area(left, top, wide, high)
        }

    private fun answer(now: Opened): PressAnswer? {
        val asked = now.writes.take().firstOrNull { it !in usual && WEBSOCKET !in it && !counts(it, now.page) }
        // One that asks for something would show it, had it been let; one that writes leads nowhere.
        if (asked != null) return PressAnswer("a request", leads = asked.startsWith("GET "))
        now.told.firstOrNull()?.let { return PressAnswer(it) }
        return try {
            val said = now.page.evaluate("(left) => (window.__petekPress ? window.__petekPress.answer() : left)", LEFT) as? String
            said?.let { PressAnswer(it, leads = it == LEFT) }
        } catch (e: PlaywrightException) {
            if (!PlaywrightFailures.isNavigation(e.message.orEmpty())) throw e
            PressAnswer(LEFT, leads = true)
        }
    }

    private fun counts(
        sent: String,
        page: Page,
    ) = VisitCounters.probablyCovers(sent, page.url())

    private fun shot(page: Page): ByteArray = page.screenshot()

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
        const val WEBSOCKET = "WEBSOCKET "
        const val QUIET_MS = 3_000.0
        const val DRAWN_MS = 700.0
        const val AFTER_CLICK_MS = 700.0
        const val STILL_MS = 300.0
        const val LOOK_EVERY_MS = 100.0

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
