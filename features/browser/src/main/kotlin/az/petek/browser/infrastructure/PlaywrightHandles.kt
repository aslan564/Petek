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

import az.petek.browser.domain.SessionOptions
import az.petek.core.security.ProductionHosts
import az.petek.core.time.HarnessClock
import az.petek.core.time.HarnessTimestamp
import com.google.gson.JsonObject
import com.microsoft.playwright.Browser
import com.microsoft.playwright.BrowserContext
import com.microsoft.playwright.Page
import com.microsoft.playwright.Playwright
import com.microsoft.playwright.PlaywrightException
import com.microsoft.playwright.Request
import com.microsoft.playwright.Response
import com.microsoft.playwright.Route
import com.microsoft.playwright.options.Proxy
import com.microsoft.playwright.options.ServiceWorkerPolicy
import com.microsoft.playwright.options.ViewportSize
import io.github.oshai.kotlinlogging.KotlinLogging
import java.net.URI
import java.net.URISyntaxException
import kotlin.time.Duration

private val logger = KotlinLogging.logger {}

/**
 * This duration as a Playwright timeout in milliseconds: at least 1 ms, because Playwright reads 0 as "never time
 * out", and at most [Int.MAX_VALUE] ms, because the Node.js driver's timers fire at once for longer delays (so a
 * [Duration.INFINITE] wait would otherwise end immediately).
 */
internal fun Duration.toPlaywrightTimeout(): Double = inWholeMilliseconds.coerceIn(1L, Int.MAX_VALUE.toLong()).toDouble()

/**
 * The Playwright objects owned by one session: its own [Playwright] instance (driver process), the browser it got
 * from a [BrowserConnector], one isolated context and one page. Created and released on the session thread only.
 */
internal class PlaywrightHandles private constructor(
    val playwright: Playwright,
    val browser: Browser,
    val context: BrowserContext,
    val page: Page,
    private val another: (state: String, shown: ViewportSize?, way: OnlyWayOut) -> BrowserContext,
    private val sockets: ProxiedSockets,
    /** The scripts that stayed away from this session's own pages. */
    val missing: MissingScripts,
) {
    /** The ways out of the copies made so far, so that none outlives the session. */
    private val ways = mutableListOf<OnlyWayOut>()

    /**
     * A new context like this one, with what the site keeps in this one now and the page as large as it is shown here. It gets
     * out through [OnlyWayOut] alone, and [closings] keep it off what this one is kept off; the caller closes both.
     */
    fun copy(closings: List<(BrowserContext) -> Unit>): Pair<BrowserContext, OnlyWayOut> {
        val way = OnlyWayOut(connect = sockets::connect)
        ways.removeIf { it.isClosed }
        ways += way
        var copy: BrowserContext? = null
        try {
            copy = another(context.storageState(), page.viewportSize(), way)
            closings.forEach { it(copy) }
            return copy to way
        } catch (e: PlaywrightException) {
            way.close()
            runCatching { copy?.close() }
            throw e
        }
    }

    /** Closes in dependency order and keeps going when a step fails, so the driver process always ends. */
    fun release() {
        ways.forEach { it.close() }
        listOf<Pair<String, () -> Unit>>(
            "context" to { context.close() },
            "browser" to { browser.close() },
            "playwright" to { playwright.close() },
        ).forEach { (what, close) ->
            runCatching(close).onFailure { logger.debug { "closing the $what failed: ${it.message}" } }
        }
    }

    companion object {
        /** Every context lives in the target's time zone, whatever the machine running Pətək uses. */
        const val TIMEZONE = "Asia/Baku"

        private const val EVENT_STREAM = "text/event-stream"
        private const val BLOCKED_BY_CLIENT = "blockedbyclient"
        private const val NO_CONTENT = 204
        private val WRITING_METHODS = setOf("POST", "PUT", "PATCH", "DELETE")
        private val LINE_COLUMN = Regex(":\\d+:\\d+$")
        private val FETCH_TYPES = setOf("xhr", "fetch")

        /** Must run on the session thread. Releases whatever was created when a later step fails. */
        fun create(
            options: SessionOptions,
            connector: BrowserConnector,
            traffic: RealtimeTrafficRecorder,
            dialogs: DialogRecorder,
            mutations: MutationRecorder,
            clock: HarnessClock,
            health: HealthRecorder? = null,
            credentials: PageCredentials? = null,
            others: OtherOriginRecorder? = null,
            pending: PendingCalls? = null,
            downloads: DownloadRecorder? = null,
            writes: PageWrites? = null,
        ): PlaywrightHandles {
            val playwright = Playwright.create()
            try {
                val browser = connector.connect(playwright)
                val wanted = contextOptions(options, connector.ignoreTlsErrors, connector.locale)
                val context = browser.newContext(wanted.apply { options.storageState?.let { setStorageStatePath(it) } })
                context.setDefaultTimeout(options.defaultTimeout.toPlaywrightTimeout())
                if (options.blockedHosts.isNotEmpty()) blockHosts(context, options.blockedHosts)
                LocalStorageSeed.script(options)?.let(context::addInitScript)
                context.addInitScript(BundledScripts.pageWatch)
                // Before the first page, so that a file opened in a tab of its own is noted too.
                downloads?.let { files -> context.onPage { tab -> tab.onDownload { files.started(it, clock.now()) } } }
                val missing = MissingScripts().also { it.watch(context) }
                val page = context.newPage()
                observeRealtimeTraffic(page, traffic, clock)
                observeMutations(page, mutations, clock)
                acceptDialogs(page, dialogs, clock)
                if (health != null) observeHealth(page, health, clock)
                if (others != null) observeOtherOrigins(page, others, clock)
                if (writes != null) {
                    page.onRequest(writes::sent)
                    page.onWebSocket(writes::opened)
                }
                if (pending != null) {
                    page.onRequest(pending::sent)
                    page.onRequestFinished(pending::ended)
                    page.onRequestFailed(pending::ended)
                    page.onFrameNavigated { frame -> if (frame.parentFrame() == null) pending.addressChanged(frame.url()) }
                }
                observeHiddenAnswers(context, page, clock) { method, url, status, at ->
                    mutations.responded(method, url, status, at)
                    health?.answeredHidden(method, url, status, at)
                    others?.answered(method, url, status, at)
                }
                if (credentials !=
                    null
                ) {
                    page.onRequest { request -> credentials.sent(request.url(), request.resourceType(), request.headers()) }
                }
                val another = { state: String, shown: ViewportSize?, way: OnlyWayOut ->
                    val like = contextOptions(options, connector.ignoreTlsErrors, connector.locale).setStorageState(state)
                    if (shown != null) like.setViewportSize(shown.width, shown.height)
                    // Without the mark the browser goes past the proxy to a site on this machine.
                    like.setProxy(Proxy(way.address).setBypass("<-loopback>"))
                    // Its own service worker would answer and send where nobody looks.
                    browser.newContext(like.setServiceWorkers(ServiceWorkerPolicy.BLOCK)).also { copy ->
                        copy.setDefaultTimeout(options.defaultTimeout.toPlaywrightTimeout())
                        if (options.blockedHosts.isNotEmpty()) blockHosts(copy, options.blockedHosts)
                        copy.addInitScript(BundledScripts.pageWatch)
                    }
                }
                return PlaywrightHandles(
                    playwright,
                    browser,
                    context,
                    page,
                    another,
                    ProxiedSockets(options.proxy, options.baseUrl),
                    missing,
                )
            } catch (e: Exception) {
                runCatching { playwright.close() }
                throw e
            }
        }

        /**
         * Keeps the session off [hosts] (the owner's production hosts, AGENTS.md rule 8) whatever a page links to or
         * redirects to: a page or frame of such a host never loads (answered `204 No Content` by the session itself, so
         * the tab stays where it was instead of showing an error page) and nothing is written to it (the request fails);
         * other requests there, such as an image or a script a staging page loads, pass. Hosts are compared as
         * [ProductionHosts] does, and a web address whose host cannot be read counts as production (fail closed). The
         * handler runs on the session thread like every other one.
         */
        private fun blockHosts(
            context: BrowserContext,
            hosts: Set<String>,
        ) {
            val blocked = ProductionHosts(hosts)
            context.route({ url -> blocked.covers(url) }) { route ->
                val request = route.request()
                when {
                    request.isNavigationRequest -> {
                        logger.info { "blocked opening ${hostOf(request.url())}: a production host" }
                        route.fulfill(Route.FulfillOptions().setStatus(NO_CONTENT))
                    }

                    request.method().uppercase() in WRITING_METHODS -> {
                        logger.info { "blocked ${request.method()} to ${hostOf(request.url())}: a production host" }
                        route.abort(BLOCKED_BY_CLIENT)
                    }

                    else -> {
                        route.resume()
                    }
                }
            }
        }

        private fun hostOf(url: String): String = ProductionHosts.hostOf(url) ?: "an address whose host cannot be read"

        /**
         * Accepts every dialog the page opens and records it. Without a handler Playwright dismisses dialogs, which
         * turns a `confirm("Delete?")` into a silent "no" the agent never hears about. Accepting follows what a
         * tester clicking OK would do; a prompt gets its default text. The handler runs on the session thread,
         * while one of the session's own calls waits, so answering here is the documented Playwright pattern.
         */
        private fun acceptDialogs(
            page: Page,
            dialogs: DialogRecorder,
            clock: HarnessClock,
        ) {
            page.onDialog { dialog ->
                dialogs.record(dialog.type(), dialog.message(), clock.now())
                runCatching { if (dialog.type() == "prompt") dialog.accept(dialog.defaultValue()) else dialog.accept() }
                    .onFailure { logger.debug { "accepting a ${dialog.type()} dialog failed: ${it.message}" } }
            }
        }

        private fun contextOptions(
            options: SessionOptions,
            ignoreTlsErrors: Boolean,
            locale: String,
        ): Browser.NewContextOptions =
            Browser
                .NewContextOptions()
                .setBaseURL(options.baseUrl.toString())
                .setViewportSize(options.viewport.width, options.viewport.height)
                .setLocale(locale)
                .setTimezoneId(TIMEZONE)
                .setIgnoreHTTPSErrors(ignoreTlsErrors)
                .apply {
                    val system = if (options.proxy == null) EnvironmentProxy.forSite(options.baseUrl) else null
                    (options.proxy ?: system?.proxy)?.let { proxy ->
                        setProxy(
                            Proxy(proxy.server).apply {
                                system?.let { setBypass(it.bypass) }
                                proxy.username?.let(::setUsername)
                                proxy.password?.let { setPassword(it.reveal()) }
                            },
                        )
                    }
                }

        /** Console errors, failed and finished requests for [HealthRecorder]; the handlers run on the session thread. */
        private fun observeHealth(
            page: Page,
            health: HealthRecorder,
            clock: HarnessClock,
        ) {
            page.onConsoleMessage { message ->
                // `location()` is `url:line:column`; a resource that failed to load is named by its url only there.
                if (message.type() ==
                    "error"
                ) {
                    health.consoleError(message.text(), clock.now(), message.location().replace(LINE_COLUMN, ""))
                }
            }
            page.onPageError { error -> health.consoleError("uncaught: $error", clock.now()) }
            page.onResponse { response ->
                val request = response.request()
                health.answered(request.method(), response.url(), response.status(), clock.now())
                if (request.isNavigationRequest && isTabItself(page, response)) {
                    val file = response.headers()["content-disposition"].orEmpty().startsWith("attachment", ignoreCase = true)
                    health.pageAnswered(request.method(), response.url(), response.status(), clock.now(), file)
                }
            }
            page.onRequestFailed { request ->
                val answered = request.existingResponse()?.status()
                health.failed(request.method(), request.url(), request.failure(), clock.now(), answered)
            }
            page.onRequestFinished { request ->
                val end = request.timing().responseEnd
                health.finished(request.method(), request.url(), if (end >= 0) end.toLong() else -1, clock.now())
            }
        }

        /** Whether [response] is the page in the tab, not one in a frame of it. */
        private fun isTabItself(
            page: Page,
            response: Response,
        ): Boolean = runCatching { response.frame() == page.mainFrame() }.getOrDefault(false)

        /** The page's own calls to origins that are not the site's; the handlers run on the session thread. */
        private fun observeOtherOrigins(
            page: Page,
            others: OtherOriginRecorder,
            clock: HarnessClock,
        ) {
            page.onRequest { request -> if (request.resourceType() in FETCH_TYPES) others.called(request.url()) }
            page.onResponse { response ->
                val request = response.request()
                if (request.resourceType() in FETCH_TYPES) {
                    others.answered(request.method(), request.url(), response.status(), clock.now())
                }
            }
        }

        /**
         * Reads the browser's own network log for the answers it hid from the page (see [HiddenAnswers]). The log keeps no
         * bodies here, so it costs no memory next to Playwright's own. A browser without it (not Chromium) only loses this.
         */
        private fun observeHiddenAnswers(
            context: BrowserContext,
            page: Page,
            clock: HarnessClock,
            found: (method: String, url: String, status: Int, at: HarnessTimestamp) -> Unit,
        ) {
            try {
                val log = context.newCDPSession(page)
                val answers = HiddenAnswers { method, url, status -> found(method, url, status, clock.now()) }
                log.on("Network.requestWillBeSent") { event ->
                    val request = event.getAsJsonObject("request")
                    answers.sent(
                        event.id(),
                        request.get("method").asString,
                        request.get("url").asString,
                        event.get("type")?.asString,
                    )
                }
                log.on("Network.responseReceivedExtraInfo") { event -> answers.answered(event.id(), event.get("statusCode").asInt) }
                log.on("Network.loadingFailed") { event -> answers.failed(event.id(), byCors = event.has("corsErrorStatus")) }
                log.on("Network.loadingFinished") { event -> answers.finished(event.id()) }
                val noBodies =
                    JsonObject().apply {
                        addProperty("maxTotalBufferSize", 0)
                        addProperty("maxResourceBufferSize", 0)
                    }
                log.send("Network.enable", noBodies)
            } catch (e: PlaywrightException) {
                logger.debug { "answers hidden from the page cannot be read: ${e.message}" }
            }
        }

        private fun JsonObject.id(): String = get("requestId").asString

        /** Registered at page creation; Playwright invokes the handlers on the session thread as well. */
        private fun observeRealtimeTraffic(
            page: Page,
            traffic: RealtimeTrafficRecorder,
            clock: HarnessClock,
        ) {
            page.onWebSocket { socket -> traffic.webSocketOpened(socket.url()) }
            page.onRequest { request -> if (request.resourceType() == "eventsource") traffic.eventStreamSeen(request.url()) }
            page.onResponse { response -> recordResponse(response, traffic, clock) }
        }

        /**
         * Every answer the page gets goes to [mutations], which keeps the mutating ones sent to the target. The harness
         * time is taken as the handler runs on the session thread, i.e. when Playwright dispatches the answer.
         */
        private fun observeMutations(
            page: Page,
            mutations: MutationRecorder,
            clock: HarnessClock,
        ) {
            page.onResponse { response ->
                val request = response.request()
                mutations.responded(request.method(), request.url(), response.status(), clock.now())
            }
        }

        private fun recordResponse(
            response: Response,
            traffic: RealtimeTrafficRecorder,
            clock: HarnessClock,
        ) {
            val request = response.request()
            if (response.headers()["content-type"]?.startsWith(EVENT_STREAM) == true) traffic.eventStreamSeen(response.url())
            if (request.resourceType() in FETCH_TYPES) traffic.fetchCompleted(request.method(), request.url(), startedAt(request, clock))
        }

        /** The browser-side start time; the harness clock only when the browser did not report one. */
        private fun startedAt(
            request: Request,
            clock: HarnessClock,
        ): Double {
            val browserStart = request.timing().startTime
            if (browserStart > 0) return browserStart
            val harnessWall = clock.now().wall
            return harnessWall.toEpochMilli().toDouble()
        }
    }
}
