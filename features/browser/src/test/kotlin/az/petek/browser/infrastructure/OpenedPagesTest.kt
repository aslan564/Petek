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
import az.petek.browser.domain.OpenedPage
import az.petek.browser.domain.SessionOptions
import az.petek.core.time.SystemHarnessClock
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.longs.shouldBeInRange
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The pages a session opens, timed by themselves, and the whole text of a long one, in real Chromium. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OpenedPagesTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory

    private val site =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/api/trickle") { exchange ->
                exchange.sendResponseHeaders(200, 0)
                exchange.responseBody.write("begin".toByteArray())
                exchange.responseBody.flush()
                Thread.sleep(TRICKLE_MS)
                exchange.close()
            }
            createContext("/") { exchange ->
                val path = exchange.requestURI.path
                val (status, body) =
                    when {
                        path == "/api/slow" -> 200.also { Thread.sleep(API_MS) } to "row"
                        path == "/api/poll" -> 200.also { Thread.sleep(20_000) } to ""
                        path == "/broken" -> 500 to "<h1>Broken</h1>"
                        path == "/app" -> 200 to APP
                        path == "/long" -> 200 to LONG
                        else -> 200 to "<!doctype html><h1>Page $path</h1><a href=\"/linked\">Next</a>"
                    }
                exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                val bytes = body.toByteArray()
                exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                if (bytes.isNotEmpty()) exchange.responseBody.write(bytes)
                exchange.close()
            }
            start()
        }
    private val siteUrl = URI("http://127.0.0.1:${site.address.port}")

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

    private fun inSession(check: suspend (BrowserSession) -> Unit) =
        runBlocking<Unit> {
            val session = sessions.open(SessionOptions("tester", siteUrl, defaultTimeout = 5.seconds))
            try {
                check(session)
            } finally {
                session.close()
            }
        }

    private fun List<OpenedPage>.paths() = map { it.url.removePrefix(siteUrl.toString()) }

    /** Asks until the session gives a page, as the harness does after every step. */
    private suspend fun BrowserSession.nextOpened(): OpenedPage {
        repeat(40) {
            takeOpenedPages().firstOrNull()?.let { return it }
            delay(50.milliseconds)
        }
        error("no page was given within 2 s")
    }

    @Test
    fun `every document the tester opens is given once, with the browser's own time`() =
        inSession { session ->
            session.takeOpenedPages().shouldBeEmpty()

            session.navigate("/one")
            // Nobody asked before the next page opened: the first one is kept all the same.
            session.navigate("/two")
            session.clickSelector("a")
            session.waitForText("Page /linked", 5.seconds).found shouldBe true

            val opened = session.takeOpenedPages().toMutableList()
            if (opened.size < 3) opened += session.nextOpened()

            opened.paths() shouldContainExactly listOf("/one", "/two", "/linked")
            opened.forEach {
                it
                    .shouldBeInstanceOf<OpenedPage.Loaded>()
                    .timing.loadMs
                    .shouldNotBeNull() shouldBeGreaterThan 0L
            }
            session.takeOpenedPages().shouldBeEmpty()
        }

    @Test
    fun `a page that answers with an error is no page speed`() =
        inSession { session ->
            session.navigate("/broken")

            session.takeOpenedPages().shouldBeEmpty()
        }

    @Test
    fun `another screen of a single-page application is timed apart, until its content came`() =
        inSession { session ->
            session.navigate("/app")
            session.takeOpenedPages().paths() shouldContainExactly listOf("/app")

            session.clickSelector("#orders")
            session.waitForText("Order row", 5.seconds).found shouldBe true

            val screen = session.nextOpened().shouldBeInstanceOf<OpenedPage.ScreenChanged>()
            screen.url shouldBe "$siteUrl/app/orders"
            screen.settledMs shouldBeInRange API_MS..2_000L
        }

    @Test
    fun `what the page does later, a clock or a long poll opened before, does not lengthen the screen change`() =
        inSession { session ->
            session.navigate("/app")
            session.takeOpenedPages()
            session.clickSelector("#live")
            session.waitForText("tick", 5.seconds).found shouldBe true
            delay(1.seconds)

            session.clickSelector("#live")

            session.nextOpened().shouldBeInstanceOf<OpenedPage.ScreenChanged>().settledMs shouldBeInRange 0L..700L
        }

    @Test
    fun `a screen left while its data was still on the way is not given`() =
        inSession { session ->
            session.navigate("/app")
            session.takeOpenedPages()

            session.clickSelector("#orders")
            session.clickSelector("#plain")

            val first = session.nextOpened()
            first.url shouldBe "$siteUrl/app/plain"
        }

    @Test
    fun `a screen acted on as soon as it shows is given, though its answer is only just ending`() =
        inSession { session ->
            session.navigate("/app")
            session.takeOpenedPages()

            session.clickSelector("#report")
            session.waitForText("Report ready", 5.seconds).found shouldBe true
            session.clickSelector("#plain")

            val screen = session.nextOpened().shouldBeInstanceOf<OpenedPage.ScreenChanged>()
            screen.url shouldBe "$siteUrl/app/report"
        }

    @Test
    fun `a change of the query alone is not another screen`() =
        inSession { session ->
            session.navigate("/app")
            session.takeOpenedPages()

            session.clickSelector("#filter")
            session.waitForText("Filtered", 5.seconds).found shouldBe true
            delay(700.milliseconds)

            session.takeOpenedPages().shouldBeEmpty()
        }

    @Test
    fun `the text of a long page is read to its end, so its true length and a change below are known`() =
        inSession { session ->
            session.navigate("/long")
            val before = session.snapshot()

            before.visibleText.length shouldBeGreaterThan 19_000
            before.visibleText shouldContain "Error: the last line"
            before.render() shouldContain "of ${before.visibleText.length} characters shown"

            session.clickSelector("#change")

            session.snapshot().visibleText shouldNotBe before.visibleText
        }

    @Test
    fun `the back button works between pages a site draws without loading them, and says so`() =
        inSession { session ->
            session.goBack() shouldBe false
            session.navigate("/app")
            session.clickSelector("#plain")
            session.currentUrl() shouldBe "$siteUrl/app/plain"

            session.goBack() shouldBe true

            session.currentUrl() shouldBe "$siteUrl/app"
        }

    private companion object {
        const val API_MS = 400L
        const val TRICKLE_MS = 60L

        /** `#report` draws as soon as the answer begins; `#orders` fetches its data, `#live` long-polls and ticks every second, `#plain` only draws, `#filter` changes the query. */
        val APP =
            """
            <!doctype html><body><nav>
            <button id="orders">Orders</button><button id="live">Live</button><button id="report">Report</button>
            <button id="plain">Plain</button><button id="filter">Filter</button></nav><main>Start</main>
            <script>
            const show = (text) => { document.querySelector('main').textContent = text; };
            const on = (id, act) => { document.getElementById(id).onclick = act; };
            on('orders', () => {
              history.pushState({}, '', '/app/orders');
              show('Loading');
              fetch('/api/slow').then((r) => r.text()).then((t) => show('Order ' + t));
            });
            on('report', () => {
              history.pushState({}, '', '/app/report');
              show('Loading');
              fetch('/api/trickle').then(() => show('Report ready'));
            });
            on('live', () => {
              fetch('/api/poll');
              history.pushState({}, '', '/app/live');
              show('Live');
              setInterval(() => show('tick ' + Date.now()), 900);
            });
            on('plain', () => { history.pushState({}, '', '/app/plain'); show('Plain'); });
            on('filter', () => { history.pushState({}, '', '/app?status=open'); show('Filtered'); });
            </script></body>
            """.trimIndent()

        val LONG =
            "<!doctype html><button id=\"change\" onclick=\"document.getElementById('end').textContent += ' again'\">Change</button>" +
                (1..400).joinToString("") { "<p>Line number $it of a long page, with some words.</p>" } +
                "<p id=\"end\">Error: the last line</p>"
    }
}
