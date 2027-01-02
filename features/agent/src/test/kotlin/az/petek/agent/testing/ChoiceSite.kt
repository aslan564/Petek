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

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * A page made in the browser that keeps its choices in the address: a table of jobs with a status to choose, a least cost, a
 * search, a total and a count. [defects] plants what a tester should suspect and code should confirm.
 */
class ChoiceSite : AutoCloseable {
    @Volatile
    var defects: Set<String> = emptySet()
    val writes = AtomicInteger()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val workers = Executors.newFixedThreadPool(4)
    val baseUrl: URI get() = URI("http://127.0.0.1:${server.address.port}")

    init {
        server.createContext("/", ::answer)
        server.executor = workers
        server.start()
    }

    private fun answer(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        val (status, type, body) =
            when {
                exchange.requestMethod != "GET" -> {
                    writes.incrementAndGet()
                    Triple(200, "application/json", "{}")
                }

                path == "/jobs" -> {
                    Triple(200, "text/html", page())
                }

                path == "/api/report" -> {
                    if ("breaks" in defects) Triple(500, "text/plain", "boom") else Triple(200, "text/plain", "fine")
                }

                else -> {
                    Triple(404, "text/plain", "")
                }
            }
        val bytes = body.toByteArray()
        exchange.responseHeaders.add("Content-Type", "$type; charset=utf-8")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun page(): String =
        """
        <!doctype html><html lang="en"><head><title>Jobs</title></head><body><h1>Jobs</h1>
        <label>Status <select id="status"><option value="">Any</option><option>Failed</option><option>Done</option></select></label>
        <label>Least cost <input id="least" type="text"></label>
        <label>Search <input id="q" type="search"></label>
        <label>Your name for the newsletter <input id="letter" type="text"></label>
        <button id="report" type="button">Show report</button>
        <button id="rename" type="button">Rename first</button>
        <button id="remove" type="button">Delete all</button>
        <p id="count"></p>
        <table><thead><tr><th>Name</th><th>Status</th><th>Cost</th></tr></thead><tbody id="rows"></tbody></table>
        <p id="total"></p>
        <script>
        const bad = ${defects.joinToString(",", "new Set([", "])") { "'$it'" }};
        const jobs = [["Nightly backup","Failed",120.5],["Send letters","Done",80],["Weekly report","Done",1200],
          ["Clean cache","Failed",40],["Anna Petrova","Done",15.25]];
        const at = id => document.getElementById(id);
        const asked = () => new URLSearchParams(location.search);
        function draw(typed) {
          const a = asked();
          if (!(bad.has('back') && typed === 'back')) at('status').value = a.get('status') || '';
          const status = bad.has('reload') && typed === 'open' ? '' : a.get('status');
          if (!status && bad.has('reload')) at('status').value = '';
          at('least').value = a.get('least') || '';
          at('q').value = a.get('q') || '';
          let shown = jobs.filter(j => !status || j[1] === status);
          const least = a.get('least');
          if (least) shown = shown.filter(j => bad.has('least') ? String(j[2]) >= least : j[2] >= Number(least));
          const q = (a.get('q') || '').toLowerCase();
          if (q) shown = shown.filter(j => bad.has('search') ? !q.includes(' ') && j[0].toLowerCase().includes(q)
            : j[0].toLowerCase().includes(q));
          at('rows').innerHTML = shown.map(j => `<tr><td>${'$'}{j[0]}</td><td>${'$'}{j[1]}</td><td>${'$'}{j[2].toFixed(2)}</td></tr>`).join('')
            || '<tr><td colspan="3">No results</td></tr>';
          at('count').textContent = (bad.has('count') ? jobs.length : shown.length) + ' results';
          const sum = shown.reduce((s, j) => s + j[2], 0);
          at('total').textContent = 'Total: ' + (bad.has('sum') ? Math.floor(sum / 2) : sum).toFixed(2);
        }
        function choose(key, value) {
          const a = asked();
          if (value) a.set(key, value); else a.delete(key);
          history.pushState(null, '', '?' + a);
          draw('choose');
        }
        at('status').onchange = e => choose('status', e.target.value);
        at('least').onkeydown = e => { if (e.key === 'Enter') choose('least', e.target.value); };
        at('q').onkeydown = e => { if (e.key === 'Enter') choose('q', e.target.value); };
        at('report').onclick = () => fetch('/api/report');
        at('rename').onclick = () => fetch('/api/jobs/1', {method: 'POST', body: 'x'}).catch(() => 0);
        at('remove').onclick = () => fetch('/api/jobs', {method: 'DELETE'}).catch(() => 0);
        addEventListener('popstate', () => draw('back'));
        draw('open');
        </script></body></html>
        """.trimIndent()

    override fun close() {
        server.stop(0)
        workers.shutdownNow()
    }
}
