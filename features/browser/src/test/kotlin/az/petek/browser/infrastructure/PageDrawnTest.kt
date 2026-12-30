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
import az.petek.browser.domain.awaitDrawn
import az.petek.core.time.SystemHarnessClock
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

/** Waiting for a page that is built in the browser, in real Chromium. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PageDrawnTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory

    private val site =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { exchange ->
                val body =
                    when (val path = exchange.requestURI.path) {
                        "/api/items" -> "Items".also { Thread.sleep(600) }
                        "/api/poll" -> "".also { Thread.sleep(20_000) }
                        "/loading" -> LOADING
                        "/cargando" -> LOADING.replace("Loading...", "Cargando productos&hellip;")
                        "/empty" -> "<!doctype html><title>Empty</title>"
                        else -> "<!doctype html><nav><a href=/>Menu</a></nav><main></main>" + if (path == "/poll") POLLING else BUILT
                    }
                exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                exchange.sendResponseHeaders(200, if (body.isEmpty()) -1 else body.length.toLong())
                if (body.isNotEmpty()) exchange.responseBody.write(body.toByteArray())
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

    private fun opened(
        path: String,
        check: suspend (BrowserSession) -> Unit,
    ) = runBlocking<Unit> {
        val url = URI("http://127.0.0.1:${site.address.port}")
        val session = sessions.open(SessionOptions("tester", url, defaultTimeout = 5.seconds))
        try {
            session.navigate(path)
            check(session)
        } finally {
            session.close()
        }
    }

    @Test
    fun `a page with a menu is ready once its own calls are answered and drawn`() =
        opened("/built") { session ->
            session.pageFacts()?.headings.orEmpty() shouldBe emptyList()

            session.awaitDrawn() shouldBe true

            session.pageFacts()?.headings shouldBe listOf("Items")
        }

    @Test
    fun `a page that keeps a call open is ready once it stands still`() =
        opened("/poll") { session ->
            val (shown, took) = measureTimedValue { session.awaitDrawn(timeout = 10.seconds) }

            shown shouldBe true
            took shouldBeLessThan 5.seconds
        }

    @Test
    fun `a page that shows nothing is told apart`() =
        opened("/empty") { session ->
            session.awaitDrawn() shouldBe false
        }

    @Test
    fun `a page that says it is loading is not there yet, though it asks nothing of the site`() =
        opened("/loading") { session ->
            session.awaitDrawn() shouldBe true

            session.pageFacts()?.headings shouldBe listOf("Balance")
        }

    @Test
    fun `a page that says so in another language, and what it loads, is not there yet either`() =
        opened("/cargando") { session ->
            session.awaitDrawn() shouldBe true

            session.pageFacts()?.headings shouldBe listOf("Balance")
        }

    private companion object {
        const val LOADING =
            "<!doctype html><nav><a href=/>Menu</a></nav><main><p>Loading...</p></main>" +
                "<script>setTimeout(() => { document.querySelector('main').innerHTML = '<h1>Balance</h1>' }, 1500)</script>"
        const val BUILT =
            "<script>fetch('/api/items').then(r => r.text()).then(t => { document.querySelector('main').innerHTML = '<h1>' + t + '</h1>' })</script>"
        const val POLLING = "<script>fetch('/api/poll')</script>"
    }
}
