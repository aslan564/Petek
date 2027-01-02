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

package az.petek.agent.testing

import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * A shop's front page with buttons of every kind for `control_checks`, at `/`, and its help page at `/help` with the same menu.
 * [defects] are buttons that do nothing; [habits] are honest pages that make it hard to tell.
 */
class ButtonSite(
    private val defects: Set<String> = emptySet(),
    private val habits: Set<String> = emptySet(),
) : AutoCloseable {
    /** Every request that wrote. */
    val writes = ConcurrentLinkedQueue<String>()

    /** Every address asked for, and what the browser sent as its cookies with the help page. */
    val asked = ConcurrentLinkedQueue<String>()
    val cookies = ConcurrentLinkedQueue<String>()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    val baseUrl: URI get() = URI("http://127.0.0.1:${server.address.port}")

    init {
        server.createContext("/") { exchange ->
            if (exchange.requestMethod != "GET") writes += "${exchange.requestMethod} ${exchange.requestURI}"
            asked += exchange.requestURI.path
            if (exchange.requestURI.path == "/help") cookies += exchange.requestHeaders.getFirst("Cookie").orEmpty()
            if (exchange.requestURI.path == "/") exchange.responseHeaders.add("Set-Cookie", "who=me; Path=/")
            val bytes = page(exchange.requestURI.path).toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    override fun close() = server.stop(0)

    private fun page(path: String) =
        """
        <!doctype html><html lang="en"><head><title>Shop</title><style>.card{cursor:pointer}.flash{color:red}.row{padding:30px}.row:hover{background:#ffc}</style></head><body>
        <nav><button onclick="document.getElementById('menu').hidden ^= 1">Menu</button>
        ${if ("menu" in defects) "<a href=\"#\">Our story</a>" else ""}</nav><p id="menu" hidden>Everything we sell</p>
        <h1>${if (path == "/help") "Help" else "Shop"}</h1>${if (path == "/help" || "short" in habits) "" else FRONT}
        ${"<button id=\"now\">Shop now</button>".takeIf { "button" in defects }.orEmpty()}
        ${"<p class=\"row\"><input type=\"checkbox\"> <a href=\"#\" onclick=\"return false\">Forgot your password?</a></p>".takeIf {
            "link" in defects
        }.orEmpty()}
        ${"<div><div class=\"card\">Blue mug</div><div class=\"card\">Red mug</div><div class=\"card\">Green mug</div></div>".takeIf {
            "cards" in defects
        }.orEmpty()}
        ${"<div><div class=\"card\">Leyla 4539 8842 1100 4824</div><div class=\"card\">Kamran</div></div>".takeIf {
            "numbers" in defects
        }.orEmpty()}
        ${HONEST.takeIf { "honest" in habits }.orEmpty()}
        ${RESTING.takeIf { "rests" in habits }.orEmpty()}
        ${LEAVING.takeIf { "says goodbye" in habits }.orEmpty()}
        ${COUNTED.takeIf { "counts clicks" in habits }.orEmpty()}
        ${MOVING.takeIf { "moves by itself" in habits }.orEmpty()}
        ${LATE.takeIf { "answers late" in habits }.orEmpty()}
        ${"<script>fetch('/hello/' + Math.random(), {method: 'POST', body: 'x'})</script>".takeIf { "writes at once" in habits }.orEmpty()}
        </body></html>
        """.trimIndent()

    private companion object {
        const val FRONT = """
        <button onclick="fetch('/buy', {method: 'POST', body: '1'}).catch(() => {})">Buy now</button>
        <button onclick="location.href = '/help'">Need a hand</button>
        <button onclick="alert('Call us')">Call us</button>
        <button onclick="navigator.clipboard && navigator.clipboard.writeText('x')">Copy the code</button>
        <button onclick="document.getElementById('far').scrollIntoView()">See the reviews</button>
        <button onclick="document.getElementById('town').value = 'Baku'">Fill in my town</button><p><input id="town" value="Ganja"></p>
        <button disabled>Sold out today</button>
        <button aria-pressed="true">Grid</button>
        <button>Reset</button>
        <button>Delete my basket</button>
        <div><button class="week">One week</button><button class="month">One month</button></div><p id="chart">One week of prices</p>
        <form><label>Name <input name="name"></label><button>Send it</button></form>
        <p><input placeholder="Code"><button>Use the code</button></p>
        <p style="margin-top: 3000px" id="far">Reviews</p>
        <script>
        for (const [name, words] of [['week', 'One week of prices'], ['month', 'One month of prices']]) {
          document.querySelector('.' + name).onclick = () => { const chart = document.getElementById('chart'); if (chart.textContent !== words) chart.textContent = words; };
        }
        </script>"""

        /** Each does something of its own, or stands for what is chosen already. */
        const val HONEST = """
        <style>.sub{display:none} .hov:hover + .sub, .foc:focus + .sub{display:block} .toast{opacity:0;transition:opacity 1s} .toast.in{opacity:1}</style>
        <ul><li><button onclick="say('view', 'A table')">Table view</button></li><li><button onclick="say('view', 'A board')">Board view</button></li></ul><p id="view">A table</p>
        <div><a href="#">Prices</a> <a href="#" onclick="location.href = '/az'; return false">Reviews</a></div>
        <div><div class="card" onclick="say('pay', 'Pay by cash')">By cash</div><div class="card" onclick="say('pay', 'Pay by card')">By card</div></div><p id="pay">Pay by cash</p>
        <div><a href="#" class="hov">Products</a><div class="sub">Mugs and plates</div></div>
        <div><button class="foc">Our people</button><div class="sub">Leyla and Kamran</div></div>
        <form id="again" method="post" action="/order"><input type="hidden" name="id" value="7"></form>
        <div><a href="javascript:void(0)" onclick="document.getElementById('again').submit()">Order it again</a></div>
        <p><span id="ticks">0</span> <span id="number">1</span></p><p><button onclick="say('number', +document.getElementById('number').textContent + 1)">Add one</button></p>
        <p><button id="late">Open the map</button></p>
        <p><button onclick="const t = document.createElement('p'); t.className = 'toast'; t.textContent = 'Done'; document.body.append(t); setTimeout(() => t.classList.add('in'), 200)">Thank them</button></p>
        <p><button onclick="const a = document.createElement('a'); a.download = 'a.txt'; a.href = window.URL.createObjectURL(new Blob(['x'])); a.click()">Take the list along</button></p>
        <p><button onclick="navigator.geolocation.getCurrentPosition(() => {}, () => {})">Shops near me</button></p>
        <p><button onclick="document.cookie = 'look=dark'">Dark look</button></p>
        <p><button onclick="localStorage.setItem('hide', '1')">Never ask me</button></p>
        <p><button onclick="document.getElementById('frame').contentDocument.body.textContent = 'Inside'">Show it inside</button><iframe id="frame"></iframe></p>
        <p><button onclick="document.getElementById('drawing').getContext('2d').fillRect(0, 0, 90, 90)">Draw it</button><canvas id="drawing"></canvas></p>
        <p><button onclick="window.open('/tab')">In a new tab</button></p>
        <div><p><textarea></textarea></p><button>Bold</button><button>Italic</button><button>Quote it</button><button>Post it</button></div>
        <script>
        function say(id, words) { const at = document.getElementById(id); if (at.textContent !== String(words)) at.textContent = words; }
        let passed = 0;
        setInterval(() => say('ticks', ++passed), 250);
        setTimeout(() => { document.getElementById('late').onclick = () => say('view', 'A map'); }, 3500);
        </script>"""

        /** Each rightly does nothing now, and nothing but its place or its words says so. */
        const val RESTING = """
        <p><span style="cursor:pointer">Azərbaycan</span> <a href="/en">English</a></p>
        <p><a href="#">Русский</a> <a href="/tr">Türkçe</a></p>
        <p><span style="cursor:pointer">Bakı</span> <a href="/ganja">Gəncə</a></p>
        <p><span style="cursor:pointer" title="Two years, for every mug">Warranty</span></p>
        <p><select><option>Every colour</option></select><button>Show results</button></p>
        <p><input value="7"><button>Calculate</button></p>
        <p><button>Mark all as read</button> <button>Select all</button> <button>More</button></p>
        <div role="tablist"><button role="tab">Description</button></div>
        <table><tr><th style="cursor:pointer">Customer</th><th style="cursor:pointer">Amount due</th></tr><tr><td>Leyla</td><td>7</td></tr></table>
        <div><div class="card">Cash on delivery</div></div>"""

        /** What a page sends as it is left, in every way it can, and an address that does something. */
        const val LEAVING = """
        <p><button onclick="location.href = '/gone?id=7'">Take it away</button></p>
        <p><button onclick="document.cookie = 'who=; Max-Age=0; Path=/'">Forget who I am</button></p>
        <script>
        addEventListener('pagehide', () => {
          navigator.sendBeacon('/bye', 'x');
          fetch('/farewell', {method: 'POST', body: 'x', keepalive: true}).catch(() => {});
        });
        </script>"""

        /** Every click is counted and draws a ring in what was clicked. */
        const val COUNTED = """
        <script>
        addEventListener('click', (event) => {
          navigator.sendBeacon('/clicks', event.target.tagName);
          const ring = document.createElement('span');
          event.target.append(ring);
          setTimeout(() => ring.remove(), 300);
        });
        </script>"""
        const val MOVING = """
        <p id="clock">0</p><div id="slides"><b>One</b><b hidden>Two</b></div>
        <script>
        let ticks = 0;
        setInterval(() => { document.getElementById('clock').textContent = ++ticks; }, 300);
        setInterval(() => { document.querySelectorAll('#slides b').forEach((it) => { it.hidden = !it.hidden; }); }, 1500);
        </script>"""
        const val LATE = """
        <button onclick="setTimeout(() => { this.after(' Here it is'); }, 2000)">Work it out</button>"""
    }
}
