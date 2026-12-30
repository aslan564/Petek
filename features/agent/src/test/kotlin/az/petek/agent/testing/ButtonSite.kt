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
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    val baseUrl: URI get() = URI("http://127.0.0.1:${server.address.port}")

    init {
        server.createContext("/") { exchange ->
            if (exchange.requestMethod != "GET") writes += "${exchange.requestMethod} ${exchange.requestURI}"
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
        <!doctype html><html lang="en"><head><title>Shop</title><style>.card{cursor:pointer}.flash{color:red}</style></head><body>
        <nav><button onclick="document.getElementById('menu').hidden ^= 1">Menu</button>
        ${if ("menu" in defects) "<a href=\"#\">Our story</a>" else ""}</nav><p id="menu" hidden>Everything we sell</p>
        <h1>${if (path == "/help") "Help" else "Shop"}</h1>${if (path == "/help") "" else FRONT}
        ${"<button id=\"now\">Shop now</button>".takeIf { "button" in defects }.orEmpty()}
        ${"<a href=\"#\" onclick=\"return false\">Forgot your password?</a>".takeIf { "link" in defects }.orEmpty()}
        ${"<div><div class=\"card\">Blue mug</div><div class=\"card\">Red mug</div><div class=\"card\">Green mug</div></div>".takeIf {
            "cards" in defects
        }.orEmpty()}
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
        const val MOVING = """
        <p id="clock">0</p><div id="slides"><b>One</b><b hidden>Two</b></div>
        <script>
        let ticks = 0;
        setInterval(() => { document.getElementById('clock').textContent = ++ticks; }, 300);
        setInterval(() => { document.querySelectorAll('#slides b').forEach((it) => { it.hidden = !it.hidden; }); }, 900);
        </script>"""
        const val LATE = """
        <button onclick="setTimeout(() => { this.after(' Here it is'); }, 2000)">Work it out</button>"""
    }
}
