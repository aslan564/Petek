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

package az.petek.explorer.support

import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.HttpProbeResult
import az.petek.browser.domain.NetworkObservation
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.PageHealth
import az.petek.browser.domain.PageSnapshot
import az.petek.browser.domain.RealtimeTransport
import az.petek.browser.domain.WaitOutcome
import az.petek.browser.testing.FakeBrowserSession
import az.petek.core.testing.FakeHarnessClock
import az.petek.core.time.HarnessTimestamp
import az.petek.explorer.domain.UrlPatterns
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * A scripted web site for explorer tests. Pages are defined per path (and optionally per viewpoint); each page's
 * element list and DOM are built together, so the DOM carries the same `data-petek-ref`s as the snapshot, exactly as
 * the real browser adapter produces them. Sessions record every call (via [FakeBrowserSession.actions]) and advance
 * the fake clock on each navigation by the page's load time.
 */
class FakeSite(
    val base: URI = URI("https://site.test"),
    val clock: FakeHarnessClock = FakeHarnessClock(),
) {
    class Page(
        val title: String,
        val elements: List<PageElement>,
        val html: String,
        val text: String,
        val loadTime: Duration,
        val transports: Set<RealtimeTransport>,
        /** What the browser reports for the page (script errors, failed requests to the site). */
        val health: PageHealth = PageHealth.NONE,
        /** How many pixels the page is wider than a phone's screen. */
        val overflow: Int = 0,
    )

    private val pages = HashMap<Pair<String, String?>, Page>()
    private val redirects = HashMap<Pair<String, String?>, String>()
    private val statuses = HashMap<Pair<String, String?>, Int>()
    private val laterRedirects = HashMap<String, String>()
    val sessions = CopyOnWriteArrayList<Session>()

    /** Selector of a submit button -> what submitting it creates: the page path it lands on, and whether others see it live. */
    val creates = HashMap<String, Pair<String, Boolean>>()

    /** Selector of a button -> the page as it is once the button is pressed ([page] of that path). */
    val opens = HashMap<String, String>()

    /** Selector of a button, or the words of a card -> the path of the page a press leads to. */
    val leads = HashMap<String, String>()

    /** Selectors of buttons that do nothing until the form before them is filled in. */
    val needs = HashSet<String>()

    /** Selectors of buttons that write to the site when they are pressed. */
    val writes = HashSet<String>()

    /** Selectors of delete buttons: clicking one removes what this session created from its page. */
    val deletes = HashSet<String>()

    /** Served on `GET /robots.txt` when set. */
    var robotsTxt: String? = null

    /** The path [robotsTxt] is served at, when `/robots.txt` only sends there. */
    var robotsAt: String = "/robots.txt"

    /** Paths whose request never gets an answer. */
    val silent = HashSet<String>()

    /** Called on every navigation (after the clock advanced), e.g. to cancel the exploring coroutine. */
    var onNavigate: (String) -> Unit = {}

    /** Called with the path of a page before it is read. */
    var onSnapshot: (String) -> Unit = {}

    fun page(
        path: String,
        title: String,
        view: String? = null,
        loadTime: Duration = 100.milliseconds,
        transports: Set<RealtimeTransport> = emptySet(),
        health: PageHealth = PageHealth.NONE,
        overflow: Int = 0,
        build: PageBuilder.() -> Unit = {},
    ) {
        val builder = PageBuilder().apply(build)
        pages[path to view] =
            Page(title, builder.elements, builder.html(title), builder.visibleText(title), loadTime, transports, health, overflow)
    }

    fun redirect(
        from: String,
        to: String,
        view: String? = null,
    ) {
        redirects[from to view] = to
    }

    fun status(
        path: String,
        status: Int,
        view: String? = null,
    ) {
        statuses[path to view] = status
    }

    /**
     * The page at [from] moves the browser to [to] only after it loaded (a delayed meta refresh or a script): the
     * address read right after the navigation is still [from], the first snapshot already shows [to].
     */
    fun laterRedirect(
        from: String,
        to: String,
    ) {
        laterRedirects[from] = to
    }

    /**
     * The page at [path] renders like a single-page application: its first [emptySnapshots] snapshots after every
     * navigation show no title, no elements and no text, only later ones show the page.
     */
    fun rendersLate(
        path: String,
        emptySnapshots: Int,
    ) {
        lateRenders[path] = emptySnapshots
    }

    /** The route [path] of a page built in the browser goes on showing the page before it for [looks] looks. */
    fun keepsShowing(
        path: String,
        looks: Int,
    ) {
        lateRoutes[path] = looks
    }

    private val lateRoutes = HashMap<String, Int>()

    /** The page at [path] stands behind a guard's bot check, which passes by itself after [looks] looks at it. */
    fun botCheck(
        path: String,
        looks: Int = Int.MAX_VALUE,
    ) {
        checks[path] = looks
    }

    private val checks = HashMap<String, Int>()
    private val lateRenders = HashMap<String, Int>()
    private val pendingEmptySnapshots = HashMap<String, Int>()

    fun session(view: String = "anonymous"): Session = Session(view).also { sessions += it }

    /** A factory whose sessions view the site anonymously. */
    fun factory(): BrowserSessionFactory = BrowserSessionFactory { session() }

    private fun <T> lookup(
        map: Map<Pair<String, String?>, T>,
        path: String,
        view: String,
    ): T? = map[path to view] ?: map[path to null]

    inner class Session(
        val view: String,
        val recorder: FakeBrowserSession = FakeBrowserSession(view, clock),
    ) : BrowserSession by recorder {
        var current: URI = URI("about:blank")
        private val typed = LinkedHashMap<String, String>()
        val liveTexts: MutableSet<String> =
            java.util.concurrent.ConcurrentHashMap
                .newKeySet()
        val requests = CopyOnWriteArrayList<String>()
        val navigations = CopyOnWriteArrayList<String>()

        val actions: List<String> get() = recorder.actions

        private fun resolve(pathOrUrl: String): URI = base.resolve(pathOrUrl)

        override suspend fun navigate(pathOrUrl: String) {
            recorder.navigate(pathOrUrl)
            navigations += pathOrUrl
            var target = resolve(pathOrUrl)
            var hops = 0
            while (hops++ < MAX_REDIRECTS) {
                val next = lookup(redirects, target.rawPath.orEmpty().ifEmpty { "/" }, view) ?: break
                target = resolve(next)
            }
            if (looksLeft <= 0) shownBefore = currentPage()
            looksLeft = lateRoutes[pathOf(target)] ?: 0
            current = target
            clock.advance(lookup(pages, pathOf(target), view)?.loadTime ?: 50.milliseconds)
            lateRenders[pathOf(target)]?.let { pendingEmptySnapshots[pathOf(target)] = it }
            onNavigate(pathOrUrl)
        }

        private fun pathOf(uri: URI): String = UrlPatterns.pathOf(uri)

        private var behind: String? = null
        private var shownBefore: Page? = null
        private var looksLeft = 0
        private val stopped = mutableListOf<String>()

        private fun currentPage(): Page? = lookup(pages, behind ?: pathOf(current), view)

        override suspend fun lookBehind(
            selector: String,
            typed: Map<String, String>,
        ) {
            recorder.lookBehind(selector, typed)
            if (selector in needs && typed.isEmpty()) return
            behind = opens[selector]
            val card =
                REF.matchEntire(selector)?.let { ref ->
                    snapshot().elements.firstOrNull { it.ref == ref.groupValues[1].toInt() }?.name
                }
            leads[card ?: selector]?.let { current = resolve(it) }
            if (selector in writes) stopped += "POST ${pathOf(current)}"
        }

        override suspend fun endLookBehind(): List<String> {
            behind = null
            current = URI("about:blank")
            return stopped.toList().also { stopped.clear() }
        }

        override suspend fun snapshot(): PageSnapshot {
            onSnapshot(pathOf(current))
            laterRedirects[pathOf(current)]?.takeIf { current.host == base.host }?.let { current = resolve(it) }
            val pending = pendingEmptySnapshots[pathOf(current)] ?: 0
            if (pending > 0) {
                pendingEmptySnapshots[pathOf(current)] = pending - 1
                recorder.actions += "empty snapshot"
                clock.advance(EMPTY_SNAPSHOT)
                return PageSnapshot(current.toString(), "", emptyList(), "")
            }
            checks[pathOf(current)]?.takeIf { it > 0 }?.let {
                checks[pathOf(current)] = it - 1
                return PageSnapshot(current.toString(), CHECK, emptyList(), "Please wait while your request is being verified...")
            }
            val page = if (looksLeft-- > 0) shownBefore else currentPage()
            val text = (listOf(page?.text ?: "Səhifə tapılmadı.") + liveTexts).joinToString("\n")
            return PageSnapshot(current.toString(), page?.title ?: "Not found", page?.elements.orEmpty(), text)
        }

        override suspend fun domSnapshot(): String = currentPage()?.html ?: "<html><body><p>Səhifə tapılmadı.</p></body></html>"

        override suspend fun currentUrl(): String = current.toString()

        override suspend fun request(
            method: String,
            path: String,
            body: String?,
        ): HttpProbeResult {
            recorder.actions += "request $method $path"
            requests += "$method $path"
            val uri = resolve(path)
            val key = pathOf(uri)
            if (key in silent) throw BrowserActionException("GET $path timed out")
            if (key == robotsAt) robotsTxt?.let { return HttpProbeResult(200, it) }
            if ((checks[key] ?: 0) > 0) return HttpProbeResult(403, "<!DOCTYPE html><title>$CHECK</title><body>Verify you are human</body>")
            lookup(statuses, key, view)?.let { return HttpProbeResult(it, "status $it for $key") }
            lookup(redirects, key, view)?.let { return HttpProbeResult(303, "", location = it) }
            val page = lookup(pages, key, view) ?: return HttpProbeResult(404, "Səhifə tapılmadı.")
            return HttpProbeResult(200, page.html)
        }

        override suspend fun health(
            since: HarnessTimestamp,
            slowAfter: Duration,
        ): PageHealth = currentPage()?.health ?: PageHealth.NONE

        override suspend fun horizontalOverflow(
            width: Int,
            height: Int,
        ): Int? = currentPage()?.overflow

        override suspend fun networkObservation(): NetworkObservation {
            val transports = currentPage()?.transports.orEmpty()
            return NetworkObservation(transports, transports.map { "${it.label()} ${base.resolve("/events")}" })
        }

        override suspend fun fillSelector(
            selector: String,
            text: String,
        ) {
            recorder.fillSelector(selector, text)
            typed[selector] = text
        }

        override suspend fun selectSelector(
            selector: String,
            option: String,
        ): String =
            recorder.selectSelector(selector, option).also {
                typed[selector] = option
            }

        override suspend fun click(ref: Int) {
            recorder.click(ref)
            val element = snapshot().elements.firstOrNull { it.ref == ref } ?: return
            if (element.testId?.let { "[data-testid=\"$it\"]" } in deletes) liveTexts.clear()
        }

        override suspend fun clickSelector(selector: String) {
            recorder.clickSelector(selector)
            if (selector in deletes) {
                liveTexts.clear()
                return
            }
            val (landing, live) = creates[selector] ?: return
            val created = typed.values.firstOrNull().orEmpty()
            current = resolve(landing)
            liveTexts += created
            if (live) sessions.filter { it !== this }.forEach { it.liveTexts += created }
            typed.clear()
        }

        override suspend fun waitForText(
            text: String,
            timeout: Duration,
            exact: Boolean,
        ): WaitOutcome {
            val shown = snapshot().visibleText.contains(text, ignoreCase = true)
            return WaitOutcome(shown, if (shown) clock.now() else null)
        }

        override suspend fun isSelectorVisible(selector: String): Boolean = true

        override suspend fun isTextVisible(
            text: String,
            exact: Boolean,
        ): Boolean = snapshot().visibleText.contains(text, ignoreCase = true)

        override suspend fun screenshot(): ByteArray = "png:$view:$current".toByteArray()
    }

    private fun RealtimeTransport.label(): String =
        when (this) {
            RealtimeTransport.WEBSOCKET -> "WebSocket"
            RealtimeTransport.SSE -> "SSE"
            RealtimeTransport.POLLING -> "Polling GET"
        }

    /** Builds one page's element list and matching DOM. */
    class PageBuilder {
        val elements = mutableListOf<PageElement>()
        private val body = StringBuilder()
        private val lines = mutableListOf<String>()

        private fun ref(
            role: String,
            name: String,
            tag: String,
            testId: String?,
            value: String? = null,
        ): Int {
            val ref = elements.size + 1
            elements += PageElement(ref, role, name, tag, testId, value, enabled = true)
            return ref
        }

        private fun attrs(
            ref: Int?,
            testId: String?,
        ): String = (ref?.let { " data-petek-ref=\"$it\"" } ?: "") + (testId?.let { " data-testid=\"$it\"" } ?: "")

        fun text(line: String) {
            lines += line
            body.append("<p>").append(escape(line)).append("</p>")
        }

        fun marker(testId: String) {
            body.append("<div data-testid=\"$testId\"></div>")
        }

        fun link(
            text: String,
            href: String,
            testId: String? = null,
        ) {
            val ref = ref("link", text, "a", testId)
            lines += text
            body.append("<a href=\"${escape(href)}\"${attrs(ref, testId)}>${escape(text)}</a>")
        }

        fun button(
            text: String,
            testId: String? = null,
        ) {
            val ref = ref("button", text, "button", testId)
            lines += text
            body.append("<button type=\"button\"${attrs(ref, testId)}>${escape(text)}</button>")
        }

        /** A text without a role that a script made to react to a click. */
        fun clickable(
            text: String,
            role: String = PageSnapshot.CLICKABLE,
        ) {
            val ref = ref(role, text, "span", null)
            lines += text
            body.append("<span${attrs(ref, null)}>${escape(text)}</span>")
        }

        fun form(
            action: String,
            method: String = "post",
            build: FormBuilder.() -> Unit,
        ) {
            body.append("<form action=\"${escape(action)}\" method=\"$method\">")
            FormBuilder().build()
            body.append("</form>")
        }

        /** Fields and a button without a `<form>` around them: a script sends what they hold. */
        fun formless(build: FormBuilder.() -> Unit) = FormBuilder().build()

        inner class FormBuilder {
            fun field(
                label: String,
                name: String,
                type: String = "text",
                testId: String? = null,
                required: Boolean = false,
                value: String = "",
            ) {
                val id = testId ?: "f-$name"
                val role = if (type == "checkbox") "checkbox" else "textbox"
                val shown = if (type == "password" && value.isNotEmpty()) "******" else value
                val ref = ref(role, label, "input", testId, shown)
                lines += label
                body.append("<label for=\"$id\">${escape(label)}</label>")
                body.append(
                    "<input type=\"$type\" id=\"$id\" name=\"$name\"${attrs(ref, testId)}" +
                        (if (required) " required" else "") + (if (value.isNotEmpty()) " value=\"${escape(value)}\"" else "") + ">",
                )
            }

            fun hidden(
                name: String,
                value: String,
            ) {
                body.append("<input type=\"hidden\" name=\"$name\" value=\"${escape(value)}\">")
            }

            fun textarea(
                label: String,
                name: String,
                testId: String? = null,
            ) {
                val id = testId ?: "f-$name"
                val ref = ref("textbox", label, "textarea", testId, "")
                lines += label
                body.append(
                    "<label for=\"$id\">${escape(label)}</label><textarea id=\"$id\" name=\"$name\"${attrs(ref, testId)}></textarea>",
                )
            }

            fun select(
                label: String,
                name: String,
                options: List<String>,
                testId: String? = null,
            ) {
                val id = testId ?: "f-$name"
                val ref = ref("combobox", label, "select", testId, "")
                lines += label
                body.append("<label for=\"$id\">${escape(label)}</label><select id=\"$id\" name=\"$name\"${attrs(ref, testId)}>")
                body.append("<option value=\"\">Seçin</option>")
                options.forEach { body.append("<option value=\"${escape(it)}\">${escape(it)}</option>") }
                body.append("</select>")
            }

            fun submit(
                text: String,
                testId: String? = null,
                formAction: String? = null,
                formMethod: String? = null,
                id: String? = null,
                look: String? = null,
            ) {
                val ref = ref("button", text, "button", testId)
                lines += text
                val overrides =
                    (id?.let { " id=\"$it\"" } ?: "") + (look?.let { " class=\"$it\"" } ?: "") +
                        (formAction?.let { " formaction=\"${escape(it)}\"" } ?: "") + (formMethod?.let { " formmethod=\"$it\"" } ?: "")
                body.append("<button type=\"submit\"${attrs(ref, testId)}$overrides>${escape(text)}</button>")
            }
        }

        fun html(title: String): String = "<!DOCTYPE html><html><head><title>${escape(title)}</title></head><body>$body</body></html>"

        fun visibleText(title: String): String = (listOf(title) + lines).joinToString("\n")

        private fun escape(text: String): String =
            text
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
    }

    private companion object {
        /** How much time each look at a page that has not drawn anything yet takes (the explorer's poll). */
        val EMPTY_SNAPSHOT = 250.milliseconds
        const val MAX_REDIRECTS = 5
        val REF = Regex("\\[data-petek-ref=\"(\\d+)\"]")
        const val CHECK = "Just a moment..."
    }
}
