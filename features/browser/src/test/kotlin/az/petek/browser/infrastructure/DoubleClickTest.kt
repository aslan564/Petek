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
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

/** A double click on forms of a site that answers at once and shows another page, in real Chromium. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DoubleClickTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory
    private val saved = ConcurrentHashMap<String, AtomicInteger>()

    private val site =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { exchange ->
                val path = exchange.requestURI.path
                if (exchange.requestMethod == "POST") {
                    saved.computeIfAbsent(path) { AtomicInteger() }.incrementAndGet()
                    exchange.responseHeaders.add("Location", "/done")
                    exchange.sendResponseHeaders(303, -1)
                } else {
                    val guard = if (path == "/guarded") "onclick=\"setTimeout(() => this.disabled = true)\"" else ""
                    val page =
                        when (path) {
                            "/shop" -> SHOP
                            "/covered" -> "<!doctype html><button id=send>Send</button><div style='position:fixed;inset:0'></div>"
                            else -> "<!doctype html><h1>Page $path</h1><form method=post><button id=send $guard>Send</button></form>"
                        }
                    exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                    exchange.sendResponseHeaders(200, page.length.toLong())
                    exchange.responseBody.write(page.toByteArray())
                }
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

    private fun timesSaved(path: String): Int =
        runBlocking {
            val url = URI("http://127.0.0.1:${site.address.port}")
            val session = sessions.open(SessionOptions("tester", url, defaultTimeout = 5.seconds))
            try {
                session.navigate(path)
                session.doubleClickSelector("#send")
                session.waitForText("Page /done", 5.seconds).found shouldBe true
            } finally {
                session.close()
            }
            saved.getValue(path).get()
        }

    @Test
    fun `a form without a guard is sent twice, though the site answers at once`() {
        timesSaved("/plain") shouldBe 2
    }

    @Test
    fun `one of several equally named buttons is pressed twice where it stands`() =
        runBlocking<Unit> {
            val url = URI("http://127.0.0.1:${site.address.port}")
            val session = sessions.open(SessionOptions("tester", url, defaultTimeout = 5.seconds))
            try {
                session.navigate("/shop")
                session.doubleClickSelector("role=button[name=\"Add to cart\"]")
                session.waitForText("pressed tea tea", 2.seconds).found shouldBe true

                // Under a cover it can not be pressed, and that is told without sitting out the timeout.
                session.navigate("/covered")
                val (failure, took) = measureTimedValue { runCatching { session.doubleClickSelector("#send") }.exceptionOrNull() }
                failure?.message.orEmpty() shouldContain "intercepts pointer events"
                took shouldBeLessThan 4.seconds
            } finally {
                session.close()
            }
        }

    @Test
    fun `a button that is disabled by the first press is pressed once, and the next page's button is left alone`() {
        timesSaved("/guarded") shouldBe 1
        saved["/done"] shouldBe null
    }

    private companion object {
        const val SHOP =
            "<!doctype html><style>div{margin:60px}</style><p id=said>pressed</p><main></main><script>" +
                "const draw = () => { document.querySelector('main').innerHTML = ['tea', 'salt', 'rice', 'soap'].map((name) => " +
                "`<div><b>${'$'}{name}</b> <button onclick=\"press('${'$'}{name}')\">Add to cart</button></div>`).join('') };" +
                "const press = (name) => { said.textContent += ' ' + name }; draw()</script>"
    }
}
