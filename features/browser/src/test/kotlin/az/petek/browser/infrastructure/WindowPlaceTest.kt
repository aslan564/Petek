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
import az.petek.browser.domain.SessionOptions
import az.petek.browser.domain.Viewport
import az.petek.browser.domain.WindowPlace
import az.petek.core.time.SystemHarnessClock
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.net.InetSocketAddress
import java.net.URI
import kotlin.time.Duration.Companion.seconds

/** Where elements and texts stand in the window, in real Chromium. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WindowPlaceTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var session: BrowserSession
    private val html =
        """
        <!doctype html><meta charset=utf-8><style>body{margin:0} .wide{position:absolute;left:600px;top:10px;width:120px}
        .bar{position:fixed;left:0;right:0;bottom:0;height:80px;background:#fff;z-index:9}</style>
        <button id=top style="position:absolute;left:10px;top:10px">Əlavə et</button>
        <button id=wide class=wide>Wide</button>
        <button id=under style="position:fixed;left:10px;bottom:20px">Pay now</button><div class=bar>We use cookies</div>
        <label for=box style="position:absolute;left:10px;top:60px">Agree</label>
        <p id=long style="position:absolute;top:100px;left:10px">first words<br><span style="display:inline-block;height:3000px"></span><br>last words</p>
        <i id=hidden style="display:none">gone</i>
        <p style="position:absolute;top:150px;left:10px;height:3000px;text-transform:uppercase">Çıxış qapısı</p>
        <iframe title=Card srcdoc="Card number" style="position:absolute;top:200px;left:300px;width:200px;height:100px"></iframe>
        """.trimIndent().toByteArray()

    private val site =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                exchange.sendResponseHeaders(200, html.size.toLong())
                exchange.responseBody.write(html)
                exchange.close()
            }
            start()
        }

    @BeforeAll
    fun openPage() =
        runBlocking<Unit> {
            val url = URI("http://127.0.0.1:${site.address.port}")
            session = engine.start(BrowserEngineConfig()).open(SessionOptions("tester", url, defaultTimeout = 5.seconds))
            session.navigate("/")
        }

    @AfterAll
    fun stop() {
        runBlocking { engine.stop() }
        site.stop(0)
    }

    @Test
    fun `an element or a text wholly in the window is seen, whatever the case of its words`() =
        runBlocking<Unit> {
            session.windowPlace("#top", null) shouldBe WindowPlace(true, inside = true)
            session.windowPlace("role=button[name=\"Əlavə et\"]", null) shouldBe WindowPlace(true, inside = true)
            session.windowPlace(null, "əlavə ET")!!.seen shouldBe true
            // The paragraph is longer than the window, its first words are not.
            session.windowPlace(null, "first words")!!.seen shouldBe true
        }

    @Test
    fun `one below the fold, hidden or under a fixed bar is not`() =
        runBlocking<Unit> {
            session.windowPlace(null, "last words") shouldBe WindowPlace(true)
            session.windowPlace("#hidden", null) shouldBe WindowPlace(false)
            session.windowPlace("#nothing", null) shouldBe WindowPlace(false)
            session.windowPlace("#under", null)!!.coveredBy shouldBe "<div> \"We use cookies\""
        }

    @Test
    fun `a button beside a phone's screen is out of the window there and in it on a desk`() =
        runBlocking<Unit> {
            val own = session.resizeViewport(390, 844)
            session.windowPlace("#wide", null) shouldBe WindowPlace(true)
            session.resizeViewport(own!!.width, own.height) shouldBe Viewport(390, 844)
            session.windowPlace("#wide", null)!!.seen shouldBe true
        }

    @Test
    fun `words a style shows in capitals are found as they were written, and in capitals`() =
        runBlocking<Unit> {
            // Their paragraph is longer than the window: only the words themselves are wholly in it.
            for (words in listOf("Çıxış qapısı", "ÇIXIŞ QAPISI", "çixiş")) session.windowPlace(null, words)!!.seen shouldBe true
        }

    @Test
    fun `where a text of a frame stands is not told, and one that is nowhere is not on the page`() =
        runBlocking<Unit> {
            session.waitForText("Card number", 5.seconds).found shouldBe true
            session.windowPlace(null, "Card number") shouldBe null
            session.windowPlace(null, "Card holder") shouldBe WindowPlace(false)
        }
}
