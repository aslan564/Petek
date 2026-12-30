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

import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.BrowserTopology
import az.petek.browser.domain.ErrorElsewhere
import az.petek.browser.domain.SessionOptions
import az.petek.core.time.HarnessTimestamp
import az.petek.core.time.SystemHarnessClock
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * A site whose API is on its own host, in real Chromium: the page (`site`) calls a second server (`api`). How the API
 * answers is in the address: `/cors/429` allows the page to read the answer, `/plain/429` sends no CORS headers, so the
 * browser hides it, `/preflight/429` refuses the question the browser asks first, and `/cut/429` breaks off in the middle
 * of its body.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SeparateApiTest {
    private val clock = SystemHarnessClock()
    private val threads = Executors.newCachedThreadPool()
    private val engine = PlaywrightBrowserEngine(clock)
    private lateinit var sessions: BrowserSessionFactory

    /** Holds the answers of `/slow/…` until a test lets them go. */
    private val held = CountDownLatch(1)

    /** Holds the answers of `/farewell/…`, the call of a page that is being left. */
    private val left = CountDownLatch(1)

    private val site = server { answer(it, 200, if (it.requestURI.path == "/leaving") LEAVING else PAGE) }
    private val api =
        server { exchange ->
            val (how, status) =
                exchange.requestURI.path
                    .trim('/')
                    .split('/')
            val preflight = exchange.requestMethod == "OPTIONS"
            if (how == "slow") held.await(PATIENCE.inWholeSeconds, TimeUnit.SECONDS)
            // Longer than a test waits, so a call that still counts is seen.
            if (how == "farewell") left.await(2 * PATIENCE.inWholeSeconds, TimeUnit.SECONDS)
            if (how == "cors" || how == "cut" || (preflight && how == "plain")) {
                listOf("Origin", "Headers", "Methods").forEach { exchange.responseHeaders.add("Access-Control-Allow-$it", "*") }
            }
            if (how == "cut" && !preflight) {
                exchange.sendResponseHeaders(status.toInt(), 1_000)
                exchange.responseBody.write("half".toByteArray())
                exchange.responseBody.flush()
                exchange.close()
                return@server
            }
            answer(exchange, if (preflight && how != "preflight") 204 else status.toInt(), "")
        }
    private val siteUrl = URI("http://127.0.0.1:${site.address.port}")
    private val apiUrl = URI("http://127.0.0.1:${api.address.port}")

    private fun server(handler: (HttpExchange) -> Unit): HttpServer =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { handler(it) }
            // An answer that is held back must not hold the others.
            executor = threads
            start()
        }

    private fun answer(
        exchange: HttpExchange,
        status: Int,
        body: String,
    ) {
        exchange.responseHeaders.add("Content-Type", "text/html")
        val bytes = body.toByteArray()
        exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) exchange.responseBody.write(bytes)
        exchange.close()
    }

    @BeforeAll
    fun startEngine() =
        runBlocking<Unit> {
            sessions = engine.start(BrowserEngineConfig(topology = BrowserTopology.SHARED_SERVER))
        }

    @AfterAll
    fun stopEngine() {
        runBlocking { engine.stop() }
        site.stop(0)
        api.stop(0)
        threads.shutdownNow()
    }

    /** Opens the page, which posts to [path] of the API (its query is a token nobody may see), and waits for its end. */
    private fun afterPosting(
        path: String,
        declared: Boolean = true,
        check: suspend (BrowserSession, HarnessTimestamp) -> Unit,
    ) = runBlocking<Unit> {
        val options = SessionOptions("tester", siteUrl, defaultTimeout = PATIENCE, observedApi = apiUrl.takeIf { declared })
        val session = sessions.open(options)
        try {
            val since = clock.now()
            session.navigate("/?to=$apiUrl$path")
            session.waitForText("finished", PATIENCE).found shouldBe true
            check(session, since)
        } finally {
            session.close()
        }
    }

    /**
     * Reads until [read] gives [expected], and is told at the end what it gives. The browser reports a call in events apart from
     * the page's own end of it, a moment later on a busy machine; what it reports in the end must be exactly this.
     */
    private suspend fun <T> comesTo(
        expected: T,
        read: suspend () -> T,
    ) {
        withTimeoutOrNull(PATIENCE) { while (read() != expected) delay(POLL) }
        read() shouldBe expected
    }

    private suspend fun BrowserSession.failed(since: HarnessTimestamp) = health(since, Duration.INFINITE).failedRequests

    private suspend fun BrowserSession.written(since: HarnessTimestamp) = mutations(since).map { it.describe() }

    @Test
    fun `an answer of the declared API counts as the site's own`() =
        afterPosting("/cors/429") { session, since ->
            comesTo(listOf("POST $apiUrl/cors/429 -> 429")) { session.failed(since) }
            comesTo(listOf("POST $apiUrl/cors/429 -> 429")) { session.written(since) }
            session.mutations(since).single().let { it.origin to it.path } shouldBe (apiUrl.toString() to "/cors/429")
        }

    @Test
    fun `an answer the browser hides for its missing CORS headers is still read, once`() =
        afterPosting("/plain/429") { session, since ->
            comesTo(listOf("POST $apiUrl/plain/429 -> 429")) { session.failed(since) }
            comesTo(listOf("POST $apiUrl/plain/429 -> 429")) { session.written(since) }
        }

    @Test
    fun `a refused preflight is read, and the write that was never sent is no write`() =
        afterPosting("/preflight/429") { session, since ->
            comesTo(true) { "OPTIONS $apiUrl/preflight/429 -> 429" in session.failed(since) }
            session.written(since).shouldBeEmpty()
        }

    @Test
    fun `a write the API accepted counts although the page could not read the answer`() =
        afterPosting("/plain/200") { session, since ->
            comesTo(listOf("POST $apiUrl/plain/200 -> 200")) { session.written(since) }
            // For the page the call failed all the same.
            comesTo(listOf("POST $apiUrl/plain/200 -> net::ERR_FAILED")) { session.failed(since) }
        }

    @Test
    fun `another origin that nobody declared is named but never counts as the site`() {
        for (path in listOf("/cors/500", "/plain/500")) {
            afterPosting(path, declared = false) { session, since ->
                comesTo(listOf(ErrorElsewhere("POST", "$apiUrl$path", 500))) { session.health(since, Duration.INFINITE).errorsElsewhere }
                comesTo(listOf(apiUrl.toString())) { session.networkObservation().otherOrigins.toList() }
                session.failed(since).shouldBeEmpty()
                session.written(since).shouldBeEmpty()
            }
        }
    }

    @Test
    fun `an error whose body broke off after its status is one failed request, a good answer cut short is a failure`() {
        suspend fun BrowserSession.ended() = withTimeout(PATIENCE) { while (networkObservation().pendingCalls > 0) delay(POLL) }

        afterPosting("/cut/429") { session, since ->
            session.ended()
            comesTo(listOf("POST $apiUrl/cut/429 -> 429")) { session.failed(since) }
        }
        afterPosting("/cut/200") { session, since ->
            session.ended()
            session.failed(since).single() shouldStartWith "POST $apiUrl/cut/200 -> net::ERR_"
        }
    }

    @Test
    fun `the declared API is no other origin`() =
        afterPosting("/cors/500") { session, since ->
            comesTo(listOf("POST $apiUrl/cors/500 -> 500")) { session.failed(since) }
            session.networkObservation().otherOrigins.shouldBeEmpty()
            session.health(since, Duration.INFINITE).errorsElsewhere.shouldBeEmpty()
        }

    @Test
    fun `a call without an answer yet is pending, and no longer once it is answered`() =
        runBlocking<Unit> {
            val session = sessions.open(SessionOptions("tester", siteUrl, defaultTimeout = PATIENCE))
            try {
                session.navigate("/?to=$apiUrl/slow/200")
                comesTo(1) { session.networkObservation().pendingCalls }
                held.countDown()
                session.waitForText("finished", PATIENCE).found shouldBe true
                comesTo(0) { session.networkObservation().pendingCalls }
            } finally {
                session.close()
            }
        }

    @Test
    fun `a call the page sent on its way out is not waited for on the next page`() =
        runBlocking<Unit> {
            val session = sessions.open(SessionOptions("tester", siteUrl, defaultTimeout = PATIENCE))
            try {
                session.navigate("/leaving?to=$apiUrl/farewell/200")
                session.navigate("/?to=$apiUrl/cors/200")
                session.waitForText("finished", PATIENCE).found shouldBe true
                comesTo(0) { session.networkObservation().pendingCalls }
            } finally {
                left.countDown()
                session.close()
            }
        }

    private companion object {
        /** What a loaded machine may take; only a call that never comes is waited for this long. */
        val PATIENCE = 30.seconds
        val POLL = 20.milliseconds

        /** Reports its end to the address in `to`, as a visitor counter does. */
        val LEAVING =
            """
            <!doctype html><html><head><title>Leaving</title><link rel="icon" href="data:,"></head><body><script>
              addEventListener('beforeunload', () => {
                fetch(new URLSearchParams(location.search).get('to'), { method: 'POST', keepalive: true, mode: 'no-cors', body: 'bye' });
              });
            </script></body></html>
            """.trimIndent()
        val PAGE =
            """
            <!doctype html><html><head><title>Site</title><link rel="icon" href="data:,"></head><body><p id="state">...</p><script>
              const headers = { 'Content-Type': 'application/json', 'X-Token': 'x' };
              fetch(new URLSearchParams(location.search).get('to') + '?token=secret', { method: 'POST', headers, body: '{}' })
                .catch(() => null)
                .then(() => { document.getElementById('state').textContent = 'finished'; });
            </script></body></html>
            """.trimIndent()
    }
}
