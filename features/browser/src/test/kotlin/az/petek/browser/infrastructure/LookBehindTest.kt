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
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.BrowserTopology
import az.petek.browser.domain.SessionOptions
import az.petek.core.time.SystemHarnessClock
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.seconds

/** Pressing a button only to see what it opens, in real Chromium: the site must not get anything that writes. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LookBehindTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory
    private val written = CopyOnWriteArrayList<String>()
    private val asked = CopyOnWriteArrayList<String>()

    private val site =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { exchange ->
                asked += exchange.requestURI.path
                if (exchange.requestMethod != "GET") written += "${exchange.requestMethod} ${exchange.requestURI.path}"
                val page = PAGE.toByteArray()
                exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                exchange.sendResponseHeaders(200, page.size.toLong())
                exchange.responseBody.write(page)
                exchange.close()
            }
            start()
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
    }

    @Test
    fun `what a button opens is shown while everything it writes is stopped, and later requests go through again`() =
        runBlocking<Unit> {
            val address = "http://127.0.0.1:${site.address.port}"
            val session = sessions.open(SessionOptions("tester", URI(address), defaultTimeout = 5.seconds))
            try {
                session.navigate("/")
                session.lookBehind("#open")
                session.waitForText("Amount to pay", 5.seconds).found shouldBe true
                session.waitForText("draft refused", 5.seconds).found shouldBe true
                session.endLookBehind() shouldBe listOf("PUT $address/draft", "POST $address/beacon")

                session.navigate("/")
                session.lookBehind("#post")
                session.currentUrl() shouldBe "$address/"
                session.endLookBehind() shouldBe listOf("POST $address/sent")
                written.toList() shouldBe emptyList()

                session.navigate("/")
                session.clickSelector("#post")
                written.toList() shouldBe listOf("POST /sent")
                session.endLookBehind() shouldBe emptyList()
            } finally {
                session.close()
            }
        }

    @Test
    fun `what the site keeps in the browser is after a look what it was before`() =
        runBlocking<Unit> {
            val address = "http://127.0.0.1:${site.address.port}"
            val session = sessions.open(SessionOptions("tester", URI(address), defaultTimeout = 5.seconds))
            try {
                session.navigate("/")
                session.waitForText("kept: az none none", 5.seconds).found shouldBe true
                session.lookBehind("#spanish")
                session.waitForText("kept: es open es", 5.seconds).found shouldBe true
                session.endLookBehind() shouldBe emptyList()

                session.navigate("/")
                session.waitForText("kept: az none none", 5.seconds).found shouldBe true
            } finally {
                session.close()
            }
        }

    @Test
    fun `a look opens no socket and leaves no tab behind`() =
        runBlocking<Unit> {
            val address = "http://127.0.0.1:${site.address.port}"
            val session = sessions.open(SessionOptions("tester", URI(address), defaultTimeout = 5.seconds))
            try {
                session.navigate("/")
                session.lookBehind("#live")
                session.waitForText("socket refused", 5.seconds).found shouldBe true
                session.endLookBehind() shouldBe listOf("WEBSOCKET /live")
            } finally {
                session.close()
            }
        }

    @Test
    fun `a page that is closed is not asked for, whatever leads there`() =
        runBlocking<Unit> {
            val address = "http://127.0.0.1:${site.address.port}"
            val session = sessions.open(SessionOptions("tester", URI(address), defaultTimeout = 5.seconds))
            try {
                session.keepOff("127.0.0.1") { it.startsWith("/closed") }
                session.navigate("/")
                asked.clear()
                session.clickSelector("#closed")
                session.takeKeptOff() shouldBe "/closed/page"
                session.takeKeptOff() shouldBe null
                session.currentUrl() shouldBe "$address/"
                asked.none { it.startsWith("/closed") } shouldBe true

                session.clickSelector("#fetch")
                session.waitForText("fetched", 5.seconds).found shouldBe true
                session.takeKeptOff() shouldBe null
            } finally {
                session.close()
            }
        }

    @Test
    fun `a frame of the page, and an address oddly written, are kept off as well`() =
        runBlocking<Unit> {
            val address = "http://127.0.0.1:${site.address.port}"
            val session = sessions.open(SessionOptions("tester", URI(address), defaultTimeout = 5.seconds))
            try {
                session.keepOff("127.0.0.1", frames = true) { it.startsWith("/closed") }
                session.navigate("/")
                asked.clear()
                session.clickSelector("#framed")
                session.takeKeptOff() shouldBe null
                for (link in listOf("#bar", "#percent")) {
                    session.clickSelector(link)
                    session.takeKeptOff() shouldBe "/closed/page"
                }
                asked.none { it.startsWith("/closed") } shouldBe true
            } finally {
                session.close()
            }
        }

    @Test
    fun `a page goes on with its requests while the tester pauses`() =
        runBlocking<Unit> {
            val address = "http://127.0.0.1:${site.address.port}"
            val session = sessions.open(SessionOptions("tester", URI(address), defaultTimeout = 5.seconds))
            try {
                session.keepOff("127.0.0.1") { it.startsWith("/closed") }
                session.navigate("/")
                asked.clear()
                session.clickSelector("#chain")
                delay(2.seconds)
                asked.filter { it.startsWith("/part") } shouldBe listOf("/part/1", "/part/2", "/part/3")
            } finally {
                session.close()
            }
        }

    @Test
    fun `a GraphQL query only reads, a mutation beside it does not`() {
        HeldWrites.isGraphQlQuery("""{"operationName":"Vouchers","query":"query Vouchers { vouchers { id } }"}""") shouldBe true
        HeldWrites.isGraphQlQuery("""{"query":"{ me { name } }"}""") shouldBe true
        HeldWrites.isGraphQlQuery("""[{"query":"query A { a }"},{"query":"mutation B { b }"}]""") shouldBe false
        HeldWrites.isGraphQlQuery("""{"title":"New ticket"}""") shouldBe false
        HeldWrites.isGraphQlQuery("""{"name":"x","query":"shoes"}""") shouldBe false
        HeldWrites.isGraphQlQuery("""{"name":"x","query":"query for shoes"}""") shouldBe false
    }

    private companion object {
        val PAGE =
            """
            <!doctype html><h1>Bills</h1><button id=open>Pay</button><div id=behind></div>
            <form method=post action=/sent><button id=post>Send</button></form>
            <button id=live>Live</button><p id=socket></p><a id=closed href="/closed/page?a=1">Closed</a>
            <iframe name=part srcdoc="<p>Part</p>"></iframe><a id=framed href="/closed/page" target=part>In the frame</a>
            <a id=bar href="/closed/page?next=a|b">Bar</a><a id=percent href="/closed/page?note=50%">Percent</a>
            <button id=fetch onclick="fetch('/closed/part').then(() => { document.getElementById('socket').textContent = 'fetched' })">Part</button>
            <button id=chain onclick="fetch('/part/1').then(() => fetch('/part/2')).then(() => fetch('/part/3'))">Chain</button>
            <button id=spanish>Español</button><p id=kept></p>
            <script>
            const told = () => {
              const cookie = /lang=(\w+)/.exec(document.cookie);
              document.getElementById('kept').textContent =
                'kept: ' + [localStorage.lang, sessionStorage.guide || 'none', cookie ? cookie[1] : 'none'].join(' ');
            };
            localStorage.lang ||= 'az';
            told();
            document.getElementById('live').onclick = () => {
              window.open('/other');
              try { new WebSocket('/live') } catch (e) { document.getElementById('socket').textContent = 'socket refused' }
            };
            document.getElementById('spanish').onclick = () => {
              localStorage.lang = 'es';
              sessionStorage.guide = 'open';
              document.cookie = 'lang=es';
              told();
            };
            document.getElementById('open').onclick = async () => {
              document.getElementById('behind').innerHTML = '<label>Amount to pay <input></label>';
              const draft = fetch('/draft', {method: 'PUT', body: 'x'});
              navigator.sendBeacon('/beacon', 'opened');
              try { await draft } catch (e) { document.getElementById('behind').append('draft refused') }
            };
            </script>
            """.trimIndent()
    }

    @Test
    fun `a very long GraphQL request is read like a short one`() {
        val fields = "field\\n".repeat(50_000)

        HeldWrites.isGraphQlQuery("""{"query": "query All { $fields }"}""") shouldBe true
        HeldWrites.isGraphQlQuery("""{"query": "mutation Add { $fields }"}""") shouldBe false
    }
}
