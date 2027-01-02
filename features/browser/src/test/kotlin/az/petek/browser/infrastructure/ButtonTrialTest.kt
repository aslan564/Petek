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
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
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

    /** How often a script was asked for that comes only once. */
    private val onceAsked = AtomicInteger()

    /** And how often one that comes only the second time. */
    private val secondAsked = AtomicInteger()
    private val laterAsked = AtomicInteger()
    private val site =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { exchange ->
                val path = exchange.requestURI.path
                if (path == "/stream") {
                    exchange.responseHeaders.add("Content-Type", "text/event-stream")
                    exchange.sendResponseHeaders(200, 0)
                    exchange.responseBody.flush()
                    Thread.sleep(8_000)
                    return@createContext exchange.close()
                }
                val body = PAGES[path] ?: SCRIPTS[path] ?: "[]"
                if (path !in PAGES && path !in SCRIPTS && path != "/favicon.ico") reached += "${exchange.requestMethod} $path"
                exchange.responseHeaders.add("Content-Type", if (path in SCRIPTS) "text/javascript" else "text/html; charset=utf-8")
                exchange.sendResponseHeaders(
                    if ((path == "/later.js" && laterAsked.incrementAndGet() != 2) ||
                        (path == "/once.js" && onceAsked.incrementAndGet() > 1) ||
                        exchange.requestURI.query
                            .orEmpty()
                            .startsWith("part=count") ||
                        (exchange.requestURI.query == "part=menu" && secondAsked.incrementAndGet() != 2)
                    ) {
                        429
                    } else {
                        200
                    },
                    body.toByteArray().size.toLong(),
                )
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
            val trial = session.buttonTrial().shouldNotBeNull()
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

    /** Pressed again, as `control_checks` does, while the page may have answered by itself just then. */
    private suspend fun ButtonTrial.pressSurely(
        name: String,
        address: String,
        within: Duration,
    ): PressAnswer? {
        repeat(5) { press(name, address, within).let { if (it?.sure != false) return it } }
        return PressAnswer("never sure", sure = false)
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
    fun `what the page asks for by itself says nothing about a button that asks for it too, another question does`() =
        runBlocking<Unit> {
            on("/polls") { trial, address ->
                trial.open(address, watched = 2.seconds)
                trial.press("Any news", address)?.sure shouldBe false
                trial.press("Look it up", address) shouldBe PressAnswer("a request")
                // Once is chance: the page may ask for its news at that very moment.
                List(3) { trial.press("Nothing at all", address) }.let {
                    withClue(it) {
                        it.none { one ->
                            one?.sure == true
                        } shouldBe true
                    }
                }
            }
            // News since the last time are the same question, whatever it says.
            on("/polls-since") { trial, address ->
                trial.open(address, watched = 1.seconds)
                (trial.press("Nothing at all", address)?.sure ?: false) shouldBe false
            }
        }

    @Test
    fun `what opens under the pointer is an answer however it was hidden`() =
        runBlocking<Unit> {
            on("/under-the-pointer") { trial, address ->
                trial.open(address, watched = 500.milliseconds)
                for (name in listOf("Folded", "Flat", "Beside", "Warranty")) {
                    withClue(name) { trial.press(name, address)?.sure shouldBe true }
                }
                withClue("a menu cut out of sight") { trial.press("Cut", address)?.sure shouldBe false }
                withClue("a line under the name") { trial.press("Underlined", address).shouldBeNull() }
            }
        }

    @Test
    fun `the button of something that also moves by itself is neither fine nor dead`() =
        runBlocking<Unit> {
            on("/slides") { trial, address ->
                trial.open(address, watched = 3.seconds)
                trial.press("Slide 3", address)?.sure shouldBe false
                // Only held down: it looks as before once it is let go.
                trial.press("Pushed", address).let { withClue(it) { (it?.sure ?: false) shouldBe false } }
            }
        }

    @Test
    fun `a page that says it lost its news says nothing about a button`() =
        runBlocking<Unit> {
            on("/loses-news") { trial, address ->
                trial.open(address, watched = 1.seconds)
                trial.press("Dead", address, within = 1200.milliseconds).let { withClue(it) { (it?.sure ?: false) shouldBe false } }
            }
        }

    @Test
    fun `what a page writes as it opens is sent by the tester's own page alone, a question is asked again`() =
        runBlocking<Unit> {
            on("/drafts") { trial, address -> trial.open(address).stopped shouldHaveSize 1 }
            reached.count { it == "POST /api/drafts" } shouldBe 1
            on("/listed") { trial, address -> trial.open(address).stopped.shouldBeEmpty() }
            reached.count { it == "POST /api/list" } shouldBe 2
        }

    @Test
    fun `a page that opens a worker or a window by itself sends nothing through them`() =
        runBlocking<Unit> {
            on("/works-at-once") { trial, address -> trial.open(address).stopped shouldHaveSize 1 }
            on("/window-at-once") { trial, address -> trial.open(address) }
            delay(300.milliseconds)
            // The tester's own page did both.
            reached.filter { "/once/" in it } shouldBe listOf("GET /once/socket", "GET /once/window")
        }

    @Test
    fun `a script that comes to the tester alone is told`() =
        runBlocking<Unit> {
            on("/needs-once") { trial, address -> trial.open(address).missing shouldHaveSize 1 }
        }

    @Test
    fun `a page that never comes to rest under the pointer is given up, and so is the session`() =
        runBlocking<Unit> {
            withTimeout(60.seconds) {
                on("/hangs-under-the-pointer") { trial, address ->
                    shouldThrow<BrowserActionException> { trial.press("Go", address) }
                }
            }
        }

    @Test
    fun `a copy is kept off a closed page like the tester`() =
        runBlocking<Unit> {
            val base = URI("http://127.0.0.1:${site.address.port}")
            val session = sessions.open(SessionOptions("tester", base, defaultTimeout = 5.seconds))
            try {
                session.keepOff("127.0.0.1") { "/closed" in it }
                session.navigate("/narrow")
                val trial = session.buttonTrial().shouldNotBeNull()
                runCatching { trial.open("$base/closed/page") }
                trial.close()
                reached.filter { "/closed" in it }.shouldBeEmpty()
            } finally {
                session.close()
            }
        }

    @Test
    fun `what comes as the pointer arrives, a notice among others, two clicks and a leave to notify are answers`() =
        runBlocking<Unit> {
            on("/quiet") { trial, address ->
                // Longer than two notices: a slow machine still finds a moment without one to press in.
                trial.open(address, watched = 4.seconds)
                trial.press("Fetched ahead", address).shouldNotBeNull()
                trial.press("Keep it", address).shouldNotBeNull()
                trial.press("report.txt", address, within = 300.milliseconds).shouldNotBeNull()
                trial.press("Tell me", address).shouldNotBeNull()
                trial.pressSurely("Dead", address, within = 300.milliseconds).shouldBeNull()
                trial.pressSurely("a card of nothing", address, within = 300.milliseconds).shouldBeNull()
            }
        }

    @Test
    fun `a script the tester got in the end is still told when the copy has to do without it`() =
        runBlocking<Unit> {
            val session = sessions.open(SessionOptions("tester", URI("http://127.0.0.1:${site.address.port}"), defaultTimeout = 5.seconds))
            try {
                // Turned away first, then served; another script of the same address says nothing about it.
                repeat(2) { session.navigate("/needs-second") }
                val trial = session.buttonTrial().shouldNotBeNull()
                trial.open(session.currentUrl()).missing shouldHaveSize 1
                trial.close()
                repeat(2) {
                    session.navigate("/needs-later")
                    delay(300.milliseconds)
                }
                delay(300.milliseconds)
                val later = session.buttonTrial().shouldNotBeNull()
                later.open(session.currentUrl()).missing shouldHaveSize 1
                later.close()
                session.navigate("/counts")
                delay(300.milliseconds)
                val counting = session.buttonTrial().shouldNotBeNull()
                counting.open(session.currentUrl()).missing shouldBe emptyList()
                counting.close()
            } finally {
                session.close()
            }
        }

    @Test
    fun `a button at the head of the page's own content is none of a menu`() =
        runBlocking<Unit> {
            on("/heads") { trial, address ->
                trial.open(address).controls.associate { it.name to it.inMenu } shouldBe
                    mapOf(
                        "Demo" to true,
                        "Stories" to true,
                        "Brand" to true,
                        "Export" to false,
                        "Print" to false,
                        "Copy" to true,
                        "Frame" to true,
                        "Soup" to true,
                    )
            }
        }

    @Test
    fun `a page of another site is not copied`() =
        runBlocking<Unit> {
            val session =
                sessions.open(SessionOptions("tester", URI("http://127.0.0.1:${site.address.port}"), defaultTimeout = 5.seconds))
            try {
                session.navigate("http://localhost:${site.address.port}/narrow")
                session.buttonTrial() shouldBe null
            } finally {
                session.close()
            }
        }

    @Test
    fun `scripts that come only once the visitor moves the pointer or scrolls are there before a button is pressed`() =
        runBlocking<Unit> {
            on("/wakes-on-move") { trial, address -> trial.press("Menu", address)?.sure shouldBe true }
            on("/wakes-on-scroll") { trial, address -> trial.press("Open", address)?.sure shouldBe true }
        }

    @Test
    fun `a page whose script is asked for too late to come says nothing about its buttons`() =
        runBlocking<Unit> {
            on("/wakes-late") { trial, address ->
                trial.open(address)
                trial.press("button", within = 300.milliseconds)?.sure shouldBe false
            }
        }

    @Test
    fun `a page with a WebSocket keeps working, but silence there proves nothing`() =
        runBlocking<Unit> {
            on("/live") { trial, address ->
                trial.press("Help", address) shouldBe PressAnswer("the page changed")
                trial.press("Send", address).shouldNotBeNull()
                trial.press("Dead", address)?.sure shouldBe false
            }
        }

    @Test
    fun `a button that leads to the page it stands on is neither fine nor dead, a link to nowhere is dead`() =
        runBlocking<Unit> {
            on("/same") { trial, address ->
                trial.press("Demo Portal", address)?.sure shouldBe false
                trial.press("Nowhere", address).shouldBeNull()
            }
        }

    @Test
    fun `what may be a counter or the site's own list of events is not taken for silence`() =
        runBlocking<Unit> {
            on("/calendar") { trial, address ->
                trial.open(address, watched = 300.milliseconds)
                trial.press("Add it", address)?.sure shouldBe false
                trial.press("Dead", address).shouldBeNull()
            }
        }

    @Test
    fun `an icon that is swapped is an answer, a ring around the pointer is none`() =
        runBlocking<Unit> {
            on("/icons") { trial, address ->
                trial.press("Favourite", address)?.sure shouldBe true
                trial.press("Rings", address).shouldBeNull()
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
            on("/hangs") { trial, address ->
                trial.open(address, watched = 2.seconds)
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
        const val LOADS =
            "const load = () => { const s = document.createElement('script'); s.src = '/menu.js'; document.head.append(s); }; "
        const val SOCKET = "location.origin.replace('http', 'ws')"

        /** What a press may do that no page shows. */
        val UNSEEN = setOf("later", "ahead", "frame socket", "as it goes")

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
                "/menu.js" to "document.querySelector('button').onclick = () => document.body.append('Mugs')",
                "/once.js" to "document.querySelector('button').onclick = () => document.body.append('Here')",
                "/socket-at-once.js" to "new WebSocket($SOCKET + '/once/socket')",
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
                "/hangs" to
                    "<!doctype html><title>Hangs</title><p><button onclick='for (;;) {}'>Hang</button></p>" +
                    "<p><button onclick='out.textContent = 1'>Keep it</button></p><p id=out></p>",
                "/quiet" to
                    """
                    <!doctype html><title>Quiet</title><p><button id=ahead>Fetched ahead</button></p>
                    <p><button id=keep>Keep it</button></p>
                    <p><span id=file style='cursor:pointer'>report.txt</span></p>
                    <p><button id=tell>Tell me</button></p>
                    <p><button>Dead</button></p>
                    <div style='cursor:pointer'>a card of nothing</div>
                    <p id=out></p>
                    <div id=notices style='position:fixed;inset:0;pointer-events:none'></div>
                    <script>
                    const say = (words, stays) => {
                      const it = document.createElement('div');
                      it.textContent = words;
                      notices.append(it);
                      setTimeout(() => it.remove(), stays);
                    };
                    setInterval(() => say('Somebody bought a mug', 200), 1600);
                    ahead.onmouseenter = () => fetch('/hit-not/next').catch(() => {});
                    keep.onclick = () => say('Kept', 400);
                    file.ondblclick = () => { out.textContent = 'Opened'; };
                    tell.onclick = () => { if (Notification.permission === 'default') Notification.requestPermission(); };
                    </script>
                    """,
                "/wakes-on-move" to
                    "<!doctype html><title>Wakes</title><p style='height:200px'></p><button>Menu</button><script>$LOADS" +
                    "addEventListener('mousemove', load, {once: true})</script>",
                "/wakes-on-scroll" to
                    "<!doctype html><title>Wakes</title><p style='height:3000px'></p><button>Open</button><script>$LOADS" +
                    "new IntersectionObserver((all) => { if (all[0].isIntersecting) load(); })" +
                    ".observe(document.querySelector('button'))</script>",
                "/wakes-late" to
                    "<!doctype html><title>Wakes</title><button>Open</button><script>$LOADS" +
                    "const news = new EventSource('/stream'); news.onerror = () => { news.close(); load(); };</script>",
                "/live" to
                    """
                    <!doctype html><title>Live</title><p><button id=help>Help</button></p><p><button id=send>Send</button></p>
                    <p><button>Dead</button></p><p id=box hidden>Ask us</p>
                    <script>
                    const ws = new WebSocket(location.origin.replace('http', 'ws') + '/live-socket');
                    ws.addEventListener('close', () => {});
                    help.onclick = () => { box.hidden = false; };
                    send.onclick = () => ws.send('hello');
                    </script>""",
                "/same" to
                    """
                    <!doctype html><title>Same</title><div><button id=logo>Demo Portal</button></div><p><a href="#">Nowhere</a></p>
                    <script>logo.onclick = () => history.pushState({}, '', location.pathname);</script>""",
                "/calendar" to
                    """
                    <!doctype html><title>Calendar</title><p><button id=add>Add it</button></p><p><button>Dead</button></p>
                    <script>add.onclick = () => fetch('/api/events', {method: 'POST', body: '{}'}).catch(() => {});</script>""",
                "/icons" to
                    """
                    <!doctype html><title>Icons</title><style>i{display:inline-block;width:20px;height:20px;background:#ccc}</style>
                    <p><button id=heart aria-label="Favourite"><i class="far"></i></button></p><p><button id=rings>Rings</button></p>
                    <script>
                    heart.onclick = () => { const it = document.createElement('i'); it.className = 'fas'; heart.firstChild.replaceWith(it); };
                    rings.onclick = () => { const it = document.createElement('span'); rings.append(it); setTimeout(() => it.remove(), 200); };
                    </script>""",
                "/narrow" to
                    """
                    <!doctype html><title>Narrow</title><button id=open>Open</button><p id=out></p>
                    <script>
                    document.getElementById('open').onclick = () => { if (innerWidth < 600) out.textContent = 'Opened'; };
                    </script>
                    """,
                "/polls-since" to
                    "<!doctype html><title>Polls</title><button>Nothing at all</button>" +
                    "<script>setInterval(() => fetch('/api/news?since=' + Date.now()).catch(() => {}), 400)</script>",
                "/under-the-pointer" to
                    """
                    <!doctype html><title>Under the pointer</title><style>
                    div{height:60px} .on{position:absolute;margin:0;background:#eee;pointer-events:none}
                    .folded{max-height:0;overflow:hidden} div:hover>.folded{max-height:300px}
                    .flat{transform:scaleY(0)} div:hover>.flat{transform:none}
                    .beside{left:-9999px} div:hover>.beside{left:40px}
                    .cut{clip-path:inset(100%)} div:hover>.cut{clip-path:none}
                    [data-tip]:hover::after{content:attr(data-tip);position:absolute}
                    .line{position:relative} .line::after{content:'';position:absolute;left:0;bottom:0;height:2px;width:0;background:red}
                    .line:hover::after{width:100%}
                    </style>
                    <div><button>Folded</button><p class="on folded">Mugs and plates</p></div>
                    <div><button>Flat</button><p class="on flat">Mugs and plates</p></div>
                    <div><button>Beside</button><p class="on beside">Mugs and plates</p></div>
                    <div><button>Cut</button><p class="on cut" style="margin-top:60px">Mugs<br>plates<br>bowls</p></div>
                    <div><button data-tip="Two years">Warranty</button></div>
                    <div><button class="line">Underlined</button></div>""",
                "/slides" to
                    """
                    <!doctype html><title>Slides</title><style>.slide{display:none} .slide.now{display:block} .held{color:red}</style>
                    <section><p class="slide now">One</p><p class="slide">Two</p><p class="slide">Three</p></section>
                    <nav><button>Slide 1</button> <button>Slide 2</button> <button>Slide 3</button></nav>
                    <p><button id=pushed>Pushed</button></p>
                    <script>
                    let at = 0; const slides = document.querySelectorAll('.slide');
                    const go = (to) => { slides[at].classList.remove('now'); at = to; slides[at].classList.add('now'); };
                    setInterval(() => go((at + 1) % 3), 900);
                    document.querySelectorAll('nav button').forEach((it, to) => { it.onclick = () => go(to); });
                    pushed.onmousedown = () => pushed.classList.add('held'); onmouseup = () => pushed.classList.remove('held');
                    </script>""",
                "/loses-news" to
                    """
                    <!doctype html><title>News</title><p><button>Dead</button></p><p id=lost hidden>Connection lost</p>
                    <script>setInterval(() => fetch('/api/news').catch(() => { lost.hidden = false; }), 700);</script>""",
                "/drafts" to
                    "<!doctype html><title>Draft</title><button>Go</button>" +
                    "<script>fetch('/api/drafts', {method: 'POST', body: '{}'}).catch(() => {})</script>",
                "/listed" to
                    "<!doctype html><title>List</title><button>Go</button>" +
                    "<script>fetch('/api/list', {method: 'POST', body: '{\"page\":1,\"sort\":\"name\"}'}).catch(() => {})</script>",
                "/works-at-once" to
                    "<!doctype html><title>Works</title><button>Go</button><script>if (window.name !== 'x') new Worker('/socket-at-once.js')</script>",
                "/window-at-once" to "<!doctype html><title>Window</title><button>Go</button><script>window.open('/once/window')</script>",
                "/needs-once" to "<!doctype html><title>Once</title><button>Go</button><script src='/once.js'></script>",
                "/needs-later" to
                    "<!doctype html><title>Later</title><button>Go</button><script>const s = document.createElement('script'); " +
                    "s.src = '/later.js?_=' + Date.now(); document.head.append(s);</script>",
                "/counts" to
                    "<!doctype html><title>Counts</title><button>Go</button><script>const s = document.createElement('script'); " +
                    "s.src = '/gone.js?part=count&_=' + Date.now(); document.head.append(s);</script>",
                "/needs-second" to
                    "<!doctype html><title>Second</title><button>Go</button><script src='/menu.js?part=menu'></script>" +
                    "<script src='/menu.js?part=count'></script>",
                "/heads" to
                    """
                    <!doctype html><title>Heads</title>
                    <div class="header"><button class="logo">Demo</button><div class="navbar-links main-menu"><button>Stories</button></div></div>
                    <div class="site-header"><b class="site-logo"><button>Brand</button></b></div>
                    <header class="page-header"><h1>Invoices</h1><button>Export</button></header>
                    <main><header class="top"><h1>Bills</h1><button>Print</button></header><header><nav></nav><button>Frame</button></header><div class="page-header"><button>Copy</button></div></main>
                    <div class="menu"><button>Soup</button></div>""",
                "/hangs-under-the-pointer" to
                    "<!doctype html><title>Hangs</title><p style='height:300px'></p><button>Go</button>" +
                    "<script>onmousemove = () => { for (;;) {} };</script>",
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
