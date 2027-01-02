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

import az.petek.browser.domain.ErrorElsewhere
import az.petek.browser.domain.OwnNetwork
import az.petek.browser.domain.PageAnswer
import az.petek.browser.domain.PageHealth
import az.petek.browser.domain.SlowResponse
import az.petek.core.time.HarnessTimestamp
import kotlin.time.Duration

/**
 * What one session's page reported that a user would call broken, for [PlaywrightBrowserSession.health]: console
 * errors and uncaught exceptions, requests to the [site] (the target's origin and its declared API's) that failed
 * (status 400 or more, or no answer) and how long each of them took. Other origins (analytics, CDNs) never count.
 * Paths keep no query string (it may carry tokens). Only the latest [capacity] entries of each kind are kept.
 * Thread-safe.
 */
internal class HealthRecorder(
    private val site: SiteOrigins,
    private val capacity: Int = DEFAULT_CAPACITY,
) {
    private val lock = Any()
    private val console = ArrayDeque<Timed<String>>()
    private val failures = ArrayDeque<Timed<String>>()
    private val timings = ArrayDeque<Timed<SlowResponse>>()

    /** Requests whose hidden status was read before Playwright reported them as failed. */
    private val hidden = ArrayDeque<String>()

    private val pages = ArrayDeque<Timed<PageAnswer>>()

    /** When a request failed because the tester's own network was away ([OwnNetwork]). */
    private val ownNetwork = ArrayDeque<Timed<Unit>>()

    /** Addresses the tester's own proxy let nobody through to; the page is as good as it can be here without them. */
    private val keptAway = LinkedHashSet<String>()

    /** The session is opening an address itself. Session thread only, like the browser's own events. */
    private var opening = false

    /** Whether the page in the tab answered a form that was posted: loading it again would post it once more. */
    var answersPost = false
        private set

    private data class Timed<T>(
        val at: HarnessTimestamp,
        val value: T,
    )

    /**
     * A console error of the page. [source] is where the browser says it came from; a resource that failed to load names
     * no address in its text, so the address is added (scheme, host and path only: a query may carry tokens).
     */
    fun consoleError(
        message: String,
        at: HarnessTimestamp,
        source: String? = null,
    ) {
        if (message.startsWith(FAILED_RESOURCE) && OwnNetwork.failed(message)) {
            add(ownNetwork, Timed(at, Unit))
            return
        }
        // The tester's own way out (its proxy) refused the address: nothing the site did or can mend.
        if (message.startsWith(FAILED_RESOURCE) && OwnNetwork.keptAway(message)) return
        val address = source?.takeIf { message.startsWith(FAILED_RESOURCE) }?.let(SiteOrigins::addressOf)
        add(console, Timed(at, (message + address?.let { " ($it)" }.orEmpty()).take(MAX_TEXT)))
    }

    /** Runs [open], which opens an address: the page answered meanwhile was asked for by the session, not by the site. */
    fun openedByAddress(open: () -> Unit) {
        opening = true
        try {
            open()
        } finally {
            opening = false
        }
    }

    /**
     * The answer to a page the browser loads in the tab itself; a redirect is only the way to the next one, and after an answer
     * that does not replace the page (nothing to show, or a file to save) the one before stays.
     */
    fun pageAnswered(
        method: String,
        url: String,
        status: Int,
        at: HarnessTimestamp,
        isFile: Boolean = false,
    ) {
        if (status in REDIRECTS) return
        if (!isFile && status !in NOTHING_TO_SHOW) answersPost = !method.equals("GET", ignoreCase = true)
        val place = site.place(url) ?: return
        add(pages, Timed(at, PageAnswer(method.uppercase(), place.address, status, byAddress = opening)))
    }

    fun answered(
        method: String,
        url: String,
        status: Int,
        at: HarnessTimestamp,
    ) {
        val request = requestOnSite(method, url) ?: return
        if (status >= FIRST_ERROR) add(failures, Timed(at, "$request -> $status"))
    }

    /**
     * The status of an answer the browser hid from the page (see [HiddenAnswers]). The same request is also reported as
     * [failed], without a status, before or after this; an error status takes that entry's place, so it counts once. A
     * hidden good answer stays a failure: the page could not use it.
     */
    fun answeredHidden(
        method: String,
        url: String,
        status: Int,
        at: HarnessTimestamp,
    ) {
        val request = requestOnSite(method, url) ?: return
        if (status < FIRST_ERROR) return
        synchronized(lock) {
            val unnamed = failures.indexOfLast { it.value == "$request -> $HIDDEN_FAILURE" }
            if (unnamed >= 0) failures.removeAt(unnamed) else hidden.addLast(request)
            while (hidden.size > capacity) hidden.removeFirst()
        }
        add(failures, Timed(at, "$request -> $status"))
    }

    /**
     * A request that ended without a whole answer. [answered] is the status that came before it broke off (the page went
     * on without reading the body, or the connection was cut): an error status is recorded by [answered] already.
     */
    fun failed(
        method: String,
        url: String,
        error: String?,
        at: HarnessTimestamp,
        answered: Int? = null,
    ) {
        if (answered != null && answered >= FIRST_ERROR) return
        // The browser or the page itself called the request off, mostly because another page was opened: no fault of the site.
        if (error == CALLED_OFF) return
        if (OwnNetwork.failed(error.orEmpty())) {
            add(ownNetwork, Timed(at, Unit))
            return
        }
        if (OwnNetwork.keptAway(error.orEmpty())) {
            synchronized(lock) { if (keptAway.size < capacity && url.length <= MAX_ADDRESS) keptAway += url }
        }
        val request = requestOnSite(method, url) ?: return
        if (error == HIDDEN_FAILURE && synchronized(lock) { hidden.remove(request) }) return
        add(failures, Timed(at, "$request -> ${error?.take(MAX_TEXT) ?: "no answer"}"))
    }

    fun finished(
        method: String,
        url: String,
        millis: Long,
        at: HarnessTimestamp,
    ) {
        val place = site.place(url) ?: return
        if (millis >= 0) add(timings, Timed(at, SlowResponse(method.uppercase(), place.address, millis)))
    }

    fun since(
        since: HarnessTimestamp,
        slowAfter: Duration,
        errorsElsewhere: List<ErrorElsewhere> = emptyList(),
        redact: (String) -> String,
    ): PageHealth =
        synchronized(lock) {
            fun <T> ArrayDeque<Timed<T>>.after() = filter { it.at.monotonicNanos >= since.monotonicNanos }.map { it.value }
            // The page's own words for a call that did not get through: with the tester's network away, they are about that.
            val cutOff = ownNetwork.after().isNotEmpty()
            PageHealth(
                consoleErrors = console.after().filterNot { cutOff && UNREACHED.containsMatchIn(it) }.map(redact),
                failedRequests = failures.after().map(redact),
                slowResponses = timings.after().filter { it.millis >= slowAfter.inWholeMilliseconds },
                errorsElsewhere = errorsElsewhere.map { it.copy(address = redact(it.address)) },
                lastPage = pages.after().lastOrNull()?.let { it.copy(address = redact(it.address)) },
                keptAway = keptAway.toSet(),
            )
        }

    private fun <T> add(
        queue: ArrayDeque<Timed<T>>,
        entry: Timed<T>,
    ) = synchronized(lock) {
        queue.addLast(entry)
        while (queue.size > capacity) queue.removeFirst()
    }

    /** `POST /login`, or `POST https://api.example.com/login` on the API; null for a request that left the site. */
    private fun requestOnSite(
        method: String,
        url: String,
    ): String? = site.place(url)?.let { "${method.uppercase()} ${it.address}" }

    private companion object {
        const val DEFAULT_CAPACITY = 500
        const val FIRST_ERROR = 400
        private val NOTHING_TO_SHOW = setOf(204, 205)
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
        const val CALLED_OFF = "net::ERR_ABORTED"
        const val MAX_TEXT = 300

        val UNREACHED = Regex("Failed to fetch|NetworkError|Network Error|Load failed|Loading (CSS )?chunk|dynamically imported module")

        const val MAX_ADDRESS = 4_000

        /** How Chromium starts the console error of a resource that did not load. */
        const val FAILED_RESOURCE = "Failed to load resource"

        /** What Playwright calls a request whose answer the browser did not show to the page. */
        const val HIDDEN_FAILURE = "net::ERR_FAILED"
    }
}
