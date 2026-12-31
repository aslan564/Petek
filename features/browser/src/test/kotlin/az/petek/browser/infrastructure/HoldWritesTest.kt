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
import az.petek.browser.domain.SessionOptions
import az.petek.core.time.SystemHarnessClock
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds

/** A list is worked while nothing the page writes gets out, in real Chromium. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HoldWritesTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory
    private val written = CopyOnWriteArrayList<String>()
    private val address get() = "http://127.0.0.1:${site.address.port}"

    private val site =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { exchange ->
                val body = exchange.requestBody.readBytes().decodeToString()
                val path = exchange.requestURI.path
                if (exchange.requestMethod != "GET") written += "$path $body"
                val worker = path == "/worker.js"
                val page =
                    (
                        if (worker) {
                            WORKER
                        } else if (path == "/frames") {
                            PAGE + FRAMES
                        } else {
                            PAGE
                        }
                    ).toByteArray()
                exchange.responseHeaders.add("Content-Type", if (worker) "text/javascript" else "text/html; charset=utf-8")
                exchange.sendResponseHeaders(200, page.size.toLong())
                exchange.responseBody.write(page)
                exchange.close()
            }
            start()
        }

    /** Answers a WebSocket's greeting and says nothing more. */
    private val sockets =
        ServerSocket(0).also { server ->
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    val asked = socket.getInputStream().bufferedReader()
                    val key = generateSequence { asked.readLine() }.first { it.startsWith("Sec-WebSocket-Key", ignoreCase = true) }
                    val digest = MessageDigest.getInstance("SHA-1").digest((key.substringAfter(':').trim() + GREETING).toByteArray())
                    val answer =
                        "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                            "Sec-WebSocket-Accept: ${Base64.getEncoder().encodeToString(digest)}\r\n\r\n"
                    socket.getOutputStream().apply { write(answer.toByteArray()) }.flush()
                }
            }
        }

    @BeforeAll
    fun startEngine() = runBlocking<Unit> { sessions = engine.start(BrowserEngineConfig(topology = BrowserTopology.SHARED_SERVER)) }

    @AfterAll
    fun stopEngine() {
        runBlocking { engine.stop() }
        site.stop(0)
        sockets.close()
    }

    private fun withPage(
        path: String,
        block: suspend (BrowserSession) -> Unit,
    ) = runBlocking<Unit> {
        written.clear()
        val session = sessions.open(SessionOptions("tester", URI(address), defaultTimeout = 5.seconds))
        try {
            session.navigate(path)
            session.waitForText("ready", 5.seconds).found shouldBe true
            block(session)
        } finally {
            session.close()
        }
    }

    private suspend fun BrowserSession.presses(button: String): List<String> {
        written.clear()
        clickSelector(button)
        waitForText("done $button", 5.seconds).found shouldBe true
        return stoppedWrites()
    }

    @Test
    fun `an address that was asked on opening passes only for the same question`() =
        withPage("/") { session ->
            session.holdWrites(setOf("POST /rpc", "POST /graphql")) shouldBe true

            session.presses("#page") shouldBe emptyList()
            written.toList() shouldBe listOf("""/rpc {"method":"list","params":{"page":2,"status":"open"}}""")

            session.presses("#remove") shouldBe listOf("POST $address/rpc")
            session.presses("#ask") shouldBe emptyList()
            session.clickSelector("#mutate")
            session.waitForText("done #mutate", 5.seconds).found shouldBe true
            session.stoppedRequests().single().let {
                it.name shouldBe "POST $address/graphql"
                it.byBody shouldBe true
            }
            session.presses("#mutate") shouldBe listOf("POST $address/graphql")
            session.clickSelector("#comment")
            session.waitForText("done #comment", 5.seconds).found shouldBe true
            session.stoppedRequests().map { it.makes to it.order } shouldBe listOf(true to "Say")
            // A text about a subscription is no GraphQL: whoever lets something out has to look at its address.
            session.clickSelector("#invite")
            session.waitForText("done #invite", 5.seconds).found shouldBe true
            session.stoppedRequests().map { it.name to it.byBody } shouldBe listOf("POST $address/invitations" to false)
            session.presses("#fragment") shouldBe listOf("POST $address/graphql")
            session.presses("#filter") shouldBe listOf("POST $address/filters")
            session.presses("#named") shouldBe listOf("POST $address/graphql")
            written.toList() shouldBe emptyList()

            session.releaseWrites()
            session.presses("#mutate") shouldBe emptyList()
            written.size shouldBe 1
        }

    @Test
    fun `only what a rule allows goes out while requests are held, and nothing once it is gone`() =
        withPage("/") { session ->
            session.holdWrites(emptySet()) shouldBe true
            val told = CopyOnWriteArrayList<Set<String>>()
            session.letThrough(setOf("REMOVE", "tea")) {
                told += it.says
                it.known && it.name.endsWith("/rpc") && it.ids == setOf("1")
            }

            session.presses("#remove") shouldBe emptyList()
            written.toList() shouldBe listOf("""/rpc {"method":"remove","params":{"page":1,"status":""}}""")
            told.toList() shouldBe listOf(setOf("REMOVE"))
            session.presses("#page") shouldBe listOf("POST $address/rpc")
            session.presses("#mutate") shouldBe listOf("POST $address/graphql")

            session.letThrough { error("a rule that fails") }
            session.presses("#remove") shouldBe listOf("POST $address/rpc")
            session.letThrough(rule = null)
            session.presses("#remove") shouldBe listOf("POST $address/rpc")
            written.toList() shouldBe emptyList()
        }

    @Test
    fun `a tab opened while requests are held does not send its own afterwards`() =
        withPage("/") { session ->
            session.holdWrites(emptySet()) shouldBe true
            session.presses("#tab")
            delay(1.seconds)

            session.reload()
            session.releaseWrites()
            delay(1.5.seconds)

            written.filter { it.startsWith("/again") } shouldBe emptyList()
        }

    @Test
    fun `a page that wants a socket while it is held gets none, also after it was opened anew, and gets one afterwards`() =
        withPage("/") { session ->
            session.holdWrites(emptySet()) shouldBe true
            session.presses("#socket") shouldBe listOf("WEBSOCKET ws://127.0.0.1:${sockets.localPort}/live")

            session.navigate("/")
            session.stoppedWrites()
            session.presses("#socket") shouldBe listOf("WEBSOCKET ws://127.0.0.1:${sockets.localPort}/live")
            session.waitForText("refused", 5.seconds).found shouldBe true
            session.stillHoldsWrites() shouldBe true

            session.releaseWrites()
            session.presses("#socket") shouldBe emptyList()
            session.waitForText("connected", 5.seconds).found shouldBe true
            // What goes through an open one is seen by nobody: the page is left for that, and opened anew without it.
            session.holdWrites(emptySet()) shouldBe true
            session.waitForText("ready", 5.seconds).found shouldBe true
            // What the page asks by being opened, which nobody let pass here.
            session.stoppedWrites() shouldBe listOf("POST $address/rpc", "POST $address/graphql")
            session.stillHoldsWrites() shouldBe true
            session.presses("#socket") shouldBe listOf("WEBSOCKET ws://127.0.0.1:${sockets.localPort}/live")
        }

    @Test
    fun `a page that opens a socket by itself is held without it`() =
        withPage("/live") { session ->
            session.waitForText("connected", 5.seconds).found shouldBe true

            session.holdWrites(setOf("POST /rpc")) shouldBe true
            session.waitForText("refused", 5.seconds).found shouldBe true
            session.waitForText("ready", 5.seconds).found shouldBe true
            session.stoppedWrites().filter { it.startsWith("WEBSOCKET") } shouldBe
                listOf("WEBSOCKET ws://127.0.0.1:${sockets.localPort}/live")
            session.stillHoldsWrites() shouldBe true

            session.presses("#page") shouldBe emptyList()
            session.presses("#remove") shouldBe listOf("POST $address/rpc")
            written.toList() shouldBe emptyList()

            session.releaseWrites()
            session.reload()
            session.waitForText("connected", 5.seconds).found shouldBe true
        }

    @Test
    fun `a frame whose page has not arrived does not keep the tester waiting`() =
        withPage("/frames") { session ->
            withTimeout(20.seconds) {
                session.holdWrites() shouldBe true
                session.presses("#remove") shouldBe listOf("POST $address/rpc")
                session.releaseWrites()
            }
            session.presses("#mutate") shouldBe emptyList()
        }

    @Test
    fun `a service worker that takes the page over while it is held is noticed`() =
        withPage("/") { session ->
            session.holdWrites(emptySet()) shouldBe true
            session.stillHoldsWrites() shouldBe true

            session.presses("#worker")
            session.navigate("/")

            session.stillHoldsWrites() shouldBe false
        }

    @Test
    fun `two bodies ask the same when only the page, the order, the search or the filter differ`() {
        fun alike(
            opening: String,
            body: String,
        ) = ReadingBodies.alike(opening, body)
        alike("""{"page":1}""", """{"page":2,"status":"open","filter":{"kind":"tea"}}""") shouldBe true
        alike("""{"page":1}""", """{"page":1,"ids":[4]}""") shouldBe false
        alike("""{"method":"list"}""", """{"method":"save"}""") shouldBe false
        alike("""{"q":""}""", """{"q":"delete all"}""") shouldBe false
        alike("draw=1&order[0][column]=0&search[value]=", "draw=2&order[0][column]=3&search[value]=lamp") shouldBe true
        alike("action=list&page=1", "action=erase&page=1") shouldBe false
        alike("x", "y") shouldBe false
        alike("", "") shouldBe true
    }

    private companion object {
        /** One further down that the browser only loads when somebody scrolls there, and one that shows a page. */
        const val FRAMES =
            "<iframe src='/shown'></iframe><div style='height:9000px'></div><iframe src='/later' loading='lazy'></iframe>"

        const val GREETING = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        const val WORKER =
            "self.addEventListener('install', () => self.skipWaiting());" +
                "self.addEventListener('activate', (e) => e.waitUntil(self.clients.claim()));" +
                "self.addEventListener('fetch', () => {});"
    }

    private val PAGE: String get() =
        """
        <!doctype html><h1>Orders</h1><p id=told></p><p id=live></p>
        <button id=page>Page</button><button id=remove>Remove</button><button id=ask>Ask</button><button id=mutate>Mutate</button>
        <button id=comment>Comment</button><button id=invite>Invite</button><button id=tab>Tab</button>
        <button id=named>Named</button><button id=fragment>Fragment</button>
        <button id=filter>Save the filter</button><button id=socket>Socket</button><button id=worker>Worker</button>
        <script>
        const say = (text) => { document.getElementById('told').textContent = text; };
        const send = (to, body) => fetch(to, { method: 'POST', body: JSON.stringify(body) }).catch(() => {});
        const rpc = (method, params) => send('/rpc', { method, params });
        const press = (id, act) => { document.getElementById(id).onclick = async () => { say(''); await act(); say('done #' + id); }; };
        press('page', () => rpc('list', { page: 2, status: 'open' }));
        press('remove', () => rpc('remove', { page: 1, status: '' }));
        press('ask', () => send('/graphql', { query: 'query Orders { orders { id } }' }));
        press('mutate', () => send('/graphql', { query: 'mutation Drop { drop { id } }' }));
        press('comment', () => send('/graphql', { query: 'mutation Say { createComment(on: 4) { createdAt } }' }));
        press('invite', () => send('/invitations', { userIds: [5], note: 'your subscription starts today' }));
        press('tab', () => { window.open('/again'); });
        if (location.pathname === '/again') setInterval(() => send('/again', {}), 200);
        press('fragment', () => send('/graphql', { query: 'fragment F on Card { id }\n\nmutation Drop { drop { ...F } }' }));
        press('filter', () => send('/filters', { name: 'Mine', query: JSON.stringify({ status: 'open' }) }));
        press('named', () => send('/graphql', { operationName: 'Orders', extensions: { persistedQuery: { version: 1 } } }));
        press('worker', async () => { await navigator.serviceWorker.register('/worker.js'); await navigator.serviceWorker.ready; });
        const connect = () => new Promise((done) => {
          const live = document.getElementById('live');
          live.textContent = '';
          try {
            const socket = new WebSocket('ws://127.0.0.1:${sockets.localPort}/live');
            window.kept = socket;
            socket.onopen = () => { live.textContent = 'connected'; done(); };
          } catch (e) { live.textContent = 'refused'; done(); }
        });
        press('socket', connect);
        if (location.pathname === '/live') connect();
        Promise.all([rpc('list', { page: 1, status: '' }),
          send('/graphql', { operationName: 'Orders', extensions: { persistedQuery: { version: 1 } } })])
          .then(() => say('ready'));
        </script>
        """.trimIndent()
}
