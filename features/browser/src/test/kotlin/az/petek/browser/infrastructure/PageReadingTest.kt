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

/** What a list entry says, buttons nobody can press and the names of choices, in real Chromium. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PageReadingTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory

    private val site =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { exchange ->
                val body = PAGES.getValue(exchange.requestURI.path).toByteArray()
                exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.write(body)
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
    fun `a link carries what its list entry says`() =
        opened("/list") { session ->
            session.pageFacts()!!.links.map { it.text to it.row.lines().filter(String::isNotEmpty) } shouldBe
                listOf("Home" to emptyList(), "Tea" to listOf("Tea", "3 AZN"))
        }

    @Test
    fun `a button under something fixed to the screen is told, and one that can be scrolled free is not`() =
        opened("/covered") { session ->
            session.pageFacts()!!.coveredButtons shouldBe listOf("Buy")

            session.navigate("/bar")
            session.pageFacts()!!.coveredButtons shouldBe emptyList()
            session.navigate("/dialog")
            session.pageFacts()!!.coveredButtons shouldBe emptyList()
        }

    @Test
    fun `a field tells what stands in it, and a choice how the page names it`() =
        opened("/fields") { session ->
            val (kind, count, secret) = session.formFields("#send")!!

            kind.label shouldBe "Kind"
            kind.options shouldBe listOf("l", "w")
            kind.optionLabels shouldBe listOf("Light", "Wood")
            kind.value shouldBe "w"
            count.value shouldBe "2"
            secret.value shouldBe ""
        }

    private companion object {
        val PAGES =
            mapOf(
                "/list" to "<a href=/>Home</a><ul><li><a href=/items/1>Tea</a><p>3 AZN</p></li></ul>",
                "/covered" to "<button>Buy</button><div style='position:fixed;top:0;left:0;right:0;height:60%;background:red'></div>",
                "/bar" to
                    "<button>Buy</button><p style='height:3000px'></p><button style='margin-bottom:120px'>End</button>" +
                    "<div style='position:fixed;bottom:0;left:0;right:0;height:90px;background:red'></div>",
                "/dialog" to
                    "<button>Buy</button><div role=dialog style='position:fixed;top:0;left:0;right:0;height:60%;background:red'>Hi</div>",
                "/fields" to
                    "<form><label>Kind <select name=k><option value=''>All" +
                    "<option value=l>Light<option value=w selected>Wood</select></label>" +
                    "<input name=n type=number value=2><input name=p type=password value=secret><button id=send>Send</button></form>",
            )
    }
}
