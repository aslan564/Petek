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

import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.BrowserTopology
import az.petek.browser.domain.ButtonTrial
import az.petek.browser.domain.PressAnswer
import az.petek.browser.domain.SessionOptions
import az.petek.browser.domain.Viewport
import az.petek.core.time.SystemHarnessClock
import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Pressing buttons in a copy of the browser, in real Chromium: what gets out, and what is taken for an answer. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ButtonTrialTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory

    /** What reached the site but for its pages. */
    private val reached = ConcurrentLinkedQueue<String>()
    private val site =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { exchange ->
                val path = exchange.requestURI.path
                val body = PAGES[path] ?: SCRIPTS[path] ?: "[]"
                if (path !in PAGES && path !in SCRIPTS && path != "/favicon.ico") reached += "${exchange.requestMethod} $path"
                exchange.responseHeaders.add("Content-Type", if (path in SCRIPTS) "text/javascript" else "text/html; charset=utf-8")
                exchange.sendResponseHeaders(200, body.toByteArray().size.toLong())
                exchange.responseBody.use { it.write(body.toByteArray()) }
            }
            start()
        }

    @BeforeAll
    fun startEngine() = runBlocking<Unit> { sessions = engine.start(BrowserEngineConfig(topology = BrowserTopology.SHARED_SERVER)) }

    @AfterAll
    fun stopEngine() {
        runBlocking { engine.stop() }
        site.stop(0)
    }

    private suspend fun <T> on(
        page: String,
        viewport: Viewport = Viewport(),
        body: suspend (ButtonTrial, String) -> T,
    ): T {
        val base = URI("http://127.0.0.1:${site.address.port}")
        val session = sessions.open(SessionOptions("tester", base, viewport = viewport, defaultTimeout = 5.seconds))
        return try {
            session.navigate(page)
            val trial = session.buttonTrial(setOf("POST /auth/refresh")).shouldNotBeNull()
            try {
                body(trial, session.currentUrl())
            } finally {
                trial.close()
            }
        } finally {
            session.close()
        }
    }

    private suspend fun ButtonTrial.press(
        name: String,
        address: String,
        within: Duration = 800.milliseconds,
    ): PressAnswer? {
        val control = open(address).controls.single { it.name == name }
        return press(control.selector, within)
    }

    @Test
    fun `whatever way a press or a page being closed takes to send something, nothing gets out`() =
        runBlocking<Unit> {
            coroutineScope {
                WAYS.keys
                    .chunked(WAYS.size / 3 + 1)
                    .map { some ->
                        async {
                            on("/ways") { trial, address ->
                                for (way in some) {
                                    val answer = trial.press(way, address)
                                    withClue(way) { if (way !in UNSEEN) answer.shouldNotBeNull() }
                                }
                            }
                        }
                    }.awaitAll()
            }
            delay(500.milliseconds)
            reached.filter { "/hit/" in it }.shouldBeEmpty()
        }

    @Test
    fun `what the page asks for by itself is an answer when the button asks for it too`() =
        runBlocking<Unit> {
            on("/polls") { trial, address ->
                trial.open(address, watched = 2.seconds)
                trial.press("Any news", address) shouldBe PressAnswer("a request", leads = true)
                trial.press("Look it up", address)?.what shouldBe "a request"
                // Once is chance: the page may ask for its news at that very moment.
                List(3) { trial.press("Nothing at all", address) }.count { it == null }.let { withClue(it) { (it >= 1) shouldBe true } }
            }
        }

    @Test
    fun `what comes as the pointer arrives, a notice among others, two clicks and a leave to notify are answers`() =
        runBlocking<Unit> {
            on("/quiet") { trial, address ->
                trial.open(address, watched = 2.seconds)
                trial.press("Fetched ahead", address).shouldNotBeNull()
                trial.press("Keep it", address).shouldNotBeNull()
                trial.press("report.txt", address, within = 300.milliseconds).shouldNotBeNull()
                trial.press("Tell me", address).shouldNotBeNull()
                trial.press("Dead", address, within = 300.milliseconds).shouldBeNull()
                trial.press("a card of nothing", address, within = 300.milliseconds).shouldBeNull()
            }
        }

    @Test
    fun `the copy is as wide as the tester's page`() =
        runBlocking<Unit> {
            on("/narrow", Viewport(390, 844)) { trial, address -> trial.press("Open", address).shouldNotBeNull() }
            on("/narrow") { trial, address -> trial.press("Open", address).shouldBeNull() }
        }

    @Test
    fun `a page that never comes to rest after a press is given up, and the next one opens`() =
        runBlocking<Unit> {
            on("/quiet") { trial, address ->
                shouldThrow<BrowserActionException> { trial.press("Hang", address) }
                trial.press("Keep it", address).shouldNotBeNull()
            }
        }

    @Test
    fun `a page that asks for a new key as it opens is not let to, and says so`() =
        runBlocking<Unit> {
            on("/renews") { trial, address -> trial.open(address).stopped shouldHaveSize 1 }
            // The tester's own page did.
            reached.count { it == "POST /auth/refresh" } shouldBe 1
        }

    @Test
    fun `choices with a badge each stand in one row`() =
        runBlocking<Unit> {
            on("/choices") { trial, address ->
                trial.open(address).controls.map { it.name to it.beside } shouldBe
                    listOf("Day" to 1, "Week" to 1, "Month" to 1, "Elsewhere" to 4)
            }
        }

    private companion object {
        const val SOCKET = "location.origin.replace('http', 'ws')"

        /** What a press may do that no page shows. */
        val UNSEEN = setOf("worker socket", "worker of a text", "later", "ahead", "frame socket", "as it goes")

        /** Ways to send something, by the name of their button. */
        val WAYS =
            mapOf(
                "fetch" to "fetch('/hit/fetch', {method: 'POST', keepalive: true, body: 'x'}).catch(() => {})",
                "beacon" to "navigator.sendBeacon('/hit/word', 'x')",
                "socket" to "new WebSocket($SOCKET + '/hit/socket')",
                "worker" to "new Worker('/worker.js')",
                "worker socket" to "new Worker('/worker-socket.js')",
                "worker of a text" to
                    "new Worker(URL.createObjectURL(new Blob(['new WebSocket(\"' + $SOCKET + '/hit/text\")'])))",
                "shared worker" to "new SharedWorker('/worker.js')",
                "shared socket" to "new SharedWorker('/worker-socket.js')",
                "frame socket" to
                    "const f = document.createElement('iframe'); f.hidden = true; document.body.append(f); " +
                    "new f.contentWindow.WebSocket($SOCKET + '/hit/frame')",
                "stream" to "window.WebSocketStream ? new WebSocketStream($SOCKET + '/hit/stream') : print()",
                "window" to "window.open('/hit/window')",
                "later" to "window.fetchLater && fetchLater('/hit/later', {method: 'POST', body: 'x', activateAfter: 100})",
                "ahead" to
                    "const s = document.createElement('script'); s.type = 'speculationrules'; s.textContent = " +
                    "JSON.stringify({prerender: [{source: 'list', urls: ['/hit/ahead'], eagerness: 'immediate'}]}); document.head.append(s)",
                "form" to
                    "const f = document.createElement('form'); f.method = 'post'; f.action = '/hit/form'; f.target = '_blank'; " +
                    "document.body.append(f); f.submit()",
                "call" to "new RTCPeerConnection({iceServers: [{urls: 'stun:127.0.0.1:9'}]})",
                "as it goes" to
                    "addEventListener('pagehide', () => { navigator.sendBeacon('/hit/gone', 'x'); " +
                    "fetch('/hit/going', {method: 'POST', keepalive: true, body: 'x'}).catch(() => {}); })",
            )
        val SCRIPTS =
            mapOf(
                "/worker.js" to "fetch('/hit/worker', {method: 'POST', body: 'x'}).catch(() => {})",
                "/worker-socket.js" to "new WebSocket($SOCKET + '/hit/worker-socket')",
            )
        val PAGES =
            mapOf(
                "/ways" to
                    "<!doctype html><title>Ways</title>" +
                    WAYS.keys.joinToString("") { "<p><button>$it</button></p>" } + "<script>const ways = {" +
                    WAYS.entries.joinToString(",\n") { (name, does) -> "'$name'() { $does }" } +
                    "}; document.querySelectorAll('button').forEach((it) => { it.onclick = () => ways[it.textContent](); });</script>",
                "/polls" to
                    """
                    <!doctype html><title>Polls</title><p><button id=news>Any news</button></p><p><button id=towns>Look it up</button></p>
                    <p><button>Nothing at all</button></p>
                    <script>
                    const ask = () => fetch('/api/messages').catch(() => {});
                    const query = (words) =>
                      fetch('/graphql', {method: 'POST', body: JSON.stringify({query: '{ ' + words + ' }'})}).catch(() => {});
                    setInterval(() => { ask(); query('news'); }, 1300); news.onclick = ask; towns.onclick = () => query('towns');
                    </script>""",
                "/quiet" to
                    """
                    <!doctype html><title>Quiet</title><p><button id=ahead>Fetched ahead</button></p>
                    <p><button id=keep>Keep it</button></p>
                    <p><span id=file style='cursor:pointer'>report.txt</span></p>
                    <p><button id=tell>Tell me</button></p>
                    <p><button>Dead</button></p>
                    <div style='cursor:pointer'>a card of nothing</div>
                    <p><button id=hang>Hang</button></p>
                    <p id=out></p>
                    <div id=notices style='position:fixed;inset:0;pointer-events:none'></div>
                    <script>
                    const say = (words) => {
                      const it = document.createElement('div');
                      it.textContent = words;
                      notices.append(it);
                      setTimeout(() => it.remove(), 400);
                    };
                    setInterval(() => say('Somebody bought a mug'), 1000);
                    ahead.onmouseenter = () => fetch('/hit-not/next').catch(() => {});
                    keep.onclick = () => say('Kept');
                    file.ondblclick = () => { out.textContent = 'Opened'; };
                    tell.onclick = () => { if (Notification.permission === 'default') Notification.requestPermission(); };
                    hang.onclick = () => { for (;;) {} };
                    </script>
                    """,
                "/narrow" to
                    """
                    <!doctype html><title>Narrow</title><button id=open>Open</button><p id=out></p>
                    <script>
                    document.getElementById('open').onclick = () => { if (innerWidth < 600) out.textContent = 'Opened'; };
                    </script>
                    """,
                "/renews" to
                    "<!doctype html><title>Renews</title><button>Go</button><script>fetch('/auth/refresh', {method: 'POST'})</script>",
                "/choices" to
                    """
                    <!doctype html><title>Choices</title>
                    <main><section><div><button>Day</button><i>new</i></div><div><button>Week</button></div>
                    <div><button>Month</button><i>-20%</i></div></section>
                    <aside><p>Other</p><button>Elsewhere</button></aside></main>
                    """,
            )
    }
}
