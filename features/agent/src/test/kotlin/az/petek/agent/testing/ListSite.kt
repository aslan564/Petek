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
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * A small site of lists for a real browser: `/issues` is made on the server (tabs with counters, headings that sort, a
 * search, pages, everything in the address), `/app` in the browser (nothing in the address), `/shop` shows cards. Its data
 * has ties, blanks, mixed case, thousands separators and dates. [defects] plants what a tester should find.
 */
class ListSite : AutoCloseable {
    private data class Issue(
        val id: Int,
        val title: String,
        val status: String,
        val owner: String,
        val cost: Int?,
        val created: String,
    )

    @Volatile
    var defects: Set<String> = emptySet()

    /** The writes that reached the server. */
    val writes = AtomicInteger()

    /** What was asked by a plain link that does something: `/mail/3/delete`, `/mail?empty_trash=1`. */
    val deeds = CopyOnWriteArrayList<String>()

    /** The letters that were opened. */
    val opened = CopyOnWriteArraySet<Int>()

    /** What was typed into the search of the marks or the notes, sent or not. */
    val typed = CopyOnWriteArraySet<String>()
    private val loads = AtomicInteger()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val workers = Executors.newFixedThreadPool(WORKERS)
    val baseUrl: URI get() = URI("http://127.0.0.1:${server.address.port}")

    private val issues =
        TITLES.mapIndexed { index, title ->
            Issue(
                id = 100 + index * 7 % TITLES.size,
                title = title,
                status = listOf("Open", "Closed", "In progress")[index * index % 3].let { if (index % 5 == 4) "In progress" else it },
                owner = listOf("Leyla Orucova", "adil Baxış", "", "Murad Əliyev", "Leyla Orucova")[index % 5],
                cost = if (index % 6 == 5) null else index * 397 % 11 * 450 + index % 2 * 75,
                created = "%04d-%02d-%02d".format(2024 + index % 2, 1 + index * 5 % 12, 1 + index * 11 % 28),
            )
        }

    init {
        server.createContext("/", ::answer)
        server.executor = workers
        server.start()
    }

    private fun has(defect: String) = defect in defects

    private fun answer(exchange: HttpExchange) {
        val query =
            exchange.requestURI.rawQuery
                .orEmpty()
                .split('&')
                .filter { '=' in it }
                .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }
        if (exchange.requestMethod != "GET") writes.incrementAndGet()
        val path = exchange.requestURI.path
        val html =
            when {
                path == "/issues" && "away" in query -> onServer(query + ("status" to "Open"))
                path == "/issues" && has("emptied search leaves the site") && query["q"] == "" -> return leave(exchange)
                path == "/issues" -> onServer(query)
                path == "/app" -> inBrowser()
                path == "/notes" -> notes(query)
                path == "/shop" -> shop()
                path == "/marks" -> marks(query)
                path == "/plain" -> "<h1>About</h1><p>Nothing to list here.</p>"
                path == "/stock" -> stock()
                path == "/admin" -> admin()
                path == "/mail" -> mail(query, exchange.requestURI.toString())
                path == "/many" -> many()
                path == "/jobs" -> jobs(query)
                path == "/bin" -> bin(query, exchange.requestURI.toString())
                JOB_DEED.containsMatchIn(path) -> "<h1>Done</h1>".also { deeds += exchange.requestURI.toString() }
                path.startsWith("/mail/") -> letter(path)
                else -> "<h1>Thing ${path.substringAfterLast('/')}</h1><p>All about it</p>"
            }
        val head = "<!doctype html><html lang=en><head><meta charset=utf-8><title>Lists</title>$STYLE</head>"
        val bytes = "$head<body>$FRAME<main>$html</main></body></html>".toByteArray()
        exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        exchange.responseHeaders.add("Cache-Control", "no-store")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    /** Sends the visitor to another site, which happens to have the same path. */
    private fun leave(exchange: HttpExchange) {
        exchange.responseHeaders.add("Location", "http://localhost:${server.address.port}/issues?away=1")
        exchange.sendResponseHeaders(302, -1)
        exchange.close()
    }

    private fun onServer(query: Map<String, String>): String {
        val status = query["status"].orEmpty()
        val sort = query["sort"].orEmpty()
        val down = query["dir"] == "desc"
        val word = query["q"].orEmpty()
        val page = query["page"]?.toIntOrNull() ?: 1
        val offered = if (has("live list")) issues.drop(loads.incrementAndGet() % 5) else issues
        var rows =
            offered
                .filter { status.isEmpty() || it.status == status || (has("filter keeps others") && it.id % 4 == 0) }
                .filterNot { has("filter loses rows") && status == "Closed" && it.id % 3 == 0 }
                .filter { if (has("search by case")) word in it.title else it.title.contains(word, ignoreCase = true) }
        if (has("search misses") && word.isNotEmpty()) rows = emptyList()
        if (has("search knows single words") && ' ' in word.trim()) rows = emptyList()
        // An empty field is sent as `q=`, a page opened by its menu has no `q` at all.
        if (has("emptied search hides") && "q" in query && word.isEmpty()) rows = rows.filter { it.status == "Open" }
        if (has("emptied search widens") && "q" !in query) rows = rows.filter { it.status == "Open" }
        if (has("search by owner") && word.isNotEmpty()) rows = offered.filter { it.owner.contains(word, ignoreCase = true) }
        val order: Comparator<Issue> =
            when (sort) {
                "title" -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }
                "status" -> compareBy { it.status }
                "cost" -> if (has("numbers as words")) compareBy { it.cost.toString() } else compareBy(nullsLast()) { it.cost }
                "created" -> compareBy { it.created }
                else -> compareBy { it.id * 13 % 29 }
            }
        rows = rows.sortedWith(if (down && !has("never descending")) order.reversed() else order)
        val size = PAGE
        val from = ((page - 1) * size - if (has("page overlaps") && page > 1) 1 else 0).coerceAtLeast(0)
        val shown = if (has("same page")) rows.take(size) else rows.drop(from).take(size)
        val total = rows.size + if (has("wrong total")) 3 else 0

        fun address(vararg changes: Pair<String, String>): String {
            val all = (query + changes).filterValues { it.isNotEmpty() }
            val said = all.entries.joinToString("&") { it.key + "=" + URLEncoder.encode(it.value, Charsets.UTF_8) }
            return if (said.isEmpty()) "/issues" else "/issues?$said"
        }

        fun heading(
            name: String,
            key: String,
        ): String {
            val said =
                if (sort != key) {
                    "none"
                } else if (down) {
                    "descending"
                } else {
                    "ascending"
                }
            val then = address("sort" to key, "dir" to if (sort == key && !down) "desc" else "asc", "page" to "")
            return "<th aria-sort=$said><a href='$then'>$name ${if (sort == key) {
                if (down) {
                    "▼"
                } else {
                    "▲"
                }
            } else {
                "↕"
            }}</a></th>"
        }

        fun tab(name: String): String {
            val key = if (name == "All") "" else name
            val count = issues.count { key.isEmpty() || it.status == key } + if (has("wrong counter") && name == "Closed") 2 else 0
            val now = if (status == key) " aria-current=page" else ""
            return "<li><a$now href='${address("status" to key, "page" to "")}'>$name<span class=badge>$count</span></a></li>"
        }
        val pages = (total + size - 1) / size
        val body =
            shown.joinToString("") {
                val cost = it.cost?.let { cost -> "$" + String.format(Locale.ROOT, "%,d.00", cost) } ?: "-"
                val created =
                    it.created
                        .split('-')
                        .reversed()
                        .joinToString(".")
                val place = if (has("place first")) "<a href='/places/1'>katalog/anbar</a> " else ""
                // The site's search knows titles only.
                val owner = if (has("owner first")) "<a href='/people/${it.id % 2}'>someone</a> / " else ""
                "<tr><td>$place$owner<a href='/issues/${it.id}'>${if (has(
                        "numbers before names",
                    )
                ) {
                    "${it.id}. "
                } else {
                    ""
                }}${it.title}</a></td><td>${it.status}</td><td>${it.owner.ifEmpty {
                    "—"
                }}</td>" +
                    "<td>$cost</td><td>$created</td></tr>"
            }
        val range = if (shown.isEmpty()) "No results found" else "Showing ${from + 1}–${from + shown.size} of $total"
        val numbers =
            (1..pages).joinToString(" ") {
                if (it == page) "<span aria-current=page>$it</span>" else "<a href='${address("page" to "$it")}'>$it</a>"
            }
        val previousPage = if (has("previous stays")) page else page - 1
        val kept =
            listOf("status", "sort", "dir").joinToString("") { key ->
                query[key]?.let { "<input type=hidden name=$key value='$it'>" }.orEmpty()
            }
        val find =
            if (has("several buttons")) {
                "<button name=keep value=1>Keep this query</button><button title='Search...'>&#128269;</button>"
            } else {
                "<button>Find</button>"
            }
        return "<h1>Issues</h1><ul class=tabs>${listOf("All", "Open", "Closed", "In progress").joinToString("", transform = ::tab)}</ul>" +
            "<form>$kept<input type=search name=q ${if (has(
                    "search wants a word",
                )
            ) {
                "required"
            } else {
                ""
            }} autocomplete=off aria-label=Search value='$word'>$find</form>" +
            "<table><thead><tr>${heading("Title", "title")}${heading("Status", "status")}<th>Owner</th>" +
            "${heading("Cost", "cost")}${heading("Created", "created")}</tr></thead><tbody>$body</tbody></table><p>$range</p>" +
            "<nav class=pagination>${if (page > 1) "<a href='${address("page" to "$previousPage")}'>Previous</a> " else ""}$numbers" +
            "${if (page < pages) "<a rel=next href='${address("page" to "${page + 1}")}'>Next</a>" else ""}</nav>"
    }

    private fun inBrowser(): String {
        val data = issues.joinToString(",", "[", "]") { "{id:${it.id},t:'${it.title}',s:'${it.status}',c:${it.cost},d:'${it.created}'}" }
        val planted = defects.joinToString(",", "[", "]") { "'$it'" }
        return """<h1>Work</h1>
            <label>Status <select id=status><option value=''>All statuses</option><option>Open</option><option>Closed</option><option>In progress</option></select></label>
            <label>Sort by <select id=sort><option value=''>Default</option><option value=new>Newest first</option><option value=old>Oldest first</option>
              <option value=az>Title A-Z</option><option value=za>Title Z-A</option></select></label>
            <input id=q placeholder='Search work'>
            <p id=count></p>
            <table><thead><tr><th><button id=byTitle>Title</button></th><th>Status</th><th><button id=byCost>Cost</button></th><th>${if (has(
                "due dates",
            )
        ) {
            "Due"
        } else {
            "Created"
        }}</th></tr></thead><tbody id=rows></tbody></table>
            <script>
            const data = $data, planted = $planted, has = (d) => planted.includes(d);
            let by = null, up = true, refused = false;
            const connect = () => {
              try { new WebSocket('ws://' + location.host + '/live').onclose = () => setTimeout(connect, 500); }
              catch (e) { refused = true; setTimeout(connect, 500); }
            };
            if (has('live updates')) connect();
            const day = (d) => new Date(d).toLocaleDateString('en-US', { month: 'short', day: 'numeric', year: 'numeric', timeZone: 'UTC' });
            function draw() {
              const status = document.getElementById('status').value, sort = document.getElementById('sort').value;
              const q = document.getElementById('q').value.trim().toLowerCase();
              let rows = data.filter((r) => (!status || r.s === status) && r.t.toLowerCase().includes(q));
              const orders = {
                new: (a, b) => has('due dates') ? b.id - a.id : b.d.localeCompare(a.d), old: (a, b) => a.d.localeCompare(b.d),
                az: (a, b) => a.t.localeCompare(b.t), za: (a, b) => b.t.localeCompare(a.t),
                t: (a, b) => a.t.localeCompare(b.t), c: (a, b) => (a.c === null) - (b.c === null) || a.c - b.c,
              };
              if (has('newest is oldest')) orders.new = orders.old;
              if (has('sorts nothing')) orders.c = (a, b) => a.id - b.id;
              if (sort) rows.sort(orders[sort]);
              if (by) { rows.sort(orders[by]); if (!up) rows.reverse(); }
              if (has('sorting loses a row') && by) rows = rows.slice(1);
              const count = data.length === rows.length || !has('count stays') ? rows.length : data.length;
              document.getElementById('count').textContent = count + (count === 1 && !has('one as many') ? ' result' : ' results');
              document.getElementById('rows').innerHTML = rows.map((r) => '<tr><td><a href="/issues/' + r.id + '">' + r.t + '</a></td><td>' + r.s +
                '</td><td>' + (r.c === null ? '' : r.c.toLocaleString('en-US')) + '</td><td>' + day(r.d) + '</td></tr>').join('');
            }
            let wait;
            document.getElementById('status').onchange = () => {
              if (has('counts visits')) fetch('/api/track', { method: 'POST', body: 'x' }).catch(() => {});
              if (has('filters by the socket') && refused) return;
              if (has('asks for events by a post')) fetch('/api/events', { method: 'POST', body: 'x' }).then(draw).catch(() => {});
              else if (has('saves the filter')) fetch('/preferences', { method: 'POST', body: 'x' }).then(draw).catch(() => { document.getElementById('rows').innerHTML = ''; });
              else if (!has('filter needs all') || document.getElementById('status').value) draw();
            };
            document.getElementById('sort').onchange = () => { by = null; draw(); };
            document.getElementById('q').oninput = () => { clearTimeout(wait); wait = setTimeout(draw, 300); };
            for (const [id, key] of [['byTitle', 't'], ['byCost', 'c']]) {
              document.getElementById(id).onclick = (e) => { up = by === key ? !up : true; by = key; e.target.textContent = e.target.textContent.replace(/ .*/, '') + (up ? ' ↑' : ' ↓'); draw(); };
            }
            draw();
            </script>"""
    }

    /** Cards, the choice kept in the address: a promoted one stays on top, categories are boxes with counters, a list sorts by price. */
    private fun shop(): String {
        val kinds = listOf("Tea", "Coffee", "Mugs")
        val goods =
            issues.mapIndexed { index, it ->
                "{id:${it.id},n:'${it.title}',k:'${kinds[index % 3]}',p:${(it.cost ?: 90) + index / 2},d:'${it.created}'}"
            }
        val data = goods.joinToString(",", "[", "]")
        val planted = defects.joinToString(",", "[", "]") { "'$it'" }
        return """<h1>Shop</h1><div class=side><fieldset id=kinds><legend>Category</legend></fieldset></div>
            <label>Sort <select id=sort><option value=''>Relevance</option><option value=low>Price: low to high</option><option value=high>Price: high to low</option><option value=new>Newest</option></select></label>
            <div id=grid></div>
            <script>
            const data = $data, planted = $planted, has = (d) => planted.includes(d);
            const params = new URLSearchParams(location.search);
            const kinds = ['Tea', 'Coffee', 'Mugs'];
            document.getElementById('kinds').insertAdjacentHTML('beforeend', kinds.map((k) => '<div><label><input type=checkbox value=' + k + '> ' + k + ' (' + data.filter((r) => r.k === k).length + ')</label></div>').join(''));
            const boxes = Array.from(document.querySelectorAll('#kinds input')), sort = document.getElementById('sort');
            const read = () => { const p = new URLSearchParams(location.search); if (has('address is not read')) p.delete('kind');
              boxes.forEach((b) => { b.checked = p.getAll('kind').includes(b.value); }); sort.value = p.get('sort') || ''; };
            function draw() {
              const chosen = boxes.filter((b) => b.checked).map((b) => b.value);
              const rows = data.filter((r) => chosen.length === 0 || chosen.includes(r.k));
              const orders = { low: (a, b) => a.p - b.p, high: (a, b) => b.p - a.p, new: (a, b) => b.d.localeCompare(a.d) };
              if (has('prices as words')) orders.low = (a, b) => String(a.p).localeCompare(String(b.p));
              if (sort.value) rows.sort(orders[sort.value]);
              document.getElementById('grid').innerHTML =
                '<div class="card"><h3><a href="/shop/999">Zebra cup</a></h3><span>Sponsored</span><span>€5</span></div>' +
                rows.map((r) => '<div class="card"><h3><a href="/shop/' + r.id + '">' + r.n + '</a></h3><span class=kind>' + r.k + '</span><span>€' + r.p.toLocaleString('en-US') +
                '</span><p>Added <time datetime="' + r.d + '">some time ago</time></p></div>').join('');
            }
            const go = () => { const p = new URLSearchParams(); boxes.filter((b) => b.checked).forEach((b) => p.append('kind', b.value)); if (sort.value) p.set('sort', sort.value);
              history[has('address is rewritten') ? 'replaceState' : 'pushState'](null, '', location.pathname + (p.toString() ? '?' + p : '')); draw(); };
            boxes.forEach((b) => { b.onchange = go; }); sort.onchange = go;
            window.onpopstate = () => { if (has('back is ignored')) return; read(); draw(); };
            read(); draw();
            </script>"""
    }

    /** A table, or cards, drawn in the browser with a range of prices, applied by a button or while somebody types. */
    private fun stock(): String {
        val whole = has("fields that keep digits") || has("prices by the thousand") || has("fields that snap to tens")
        val data =
            issues
                .mapIndexed {
                    index,
                    it,
                    ->
                    "{id:${it.id},n:'${it.title}',p:${(index * 37 % 90) + if (whole) 5.0 else 5.5},w:${index * 11 % 40}}"
                }.joinToString(",", "[", "]")
        val planted = defects.joinToString(",", "[", "]") { "'$it'" }
        val type = if (has("plain number fields")) "number" else "text"
        val legend = if (has("a range of dates")) "Weight date" else "Price"
        val commits = if (has("sends the form on change")) "onchange=form.submit()" else ""
        val apply =
            if (has("applies while typing") || has("applies on change") || has("applies on blur") || has("applies late") ||
                commits.isNotEmpty()
            ) {
                ""
            } else {
                "<button>Apply</button>"
            }
        val cards = has("cards on sale") || has("cards") || has("cards from a price")
        // Fields beside the first pair, for a number the table does not show.
        val metre = "<fieldset><legend>Price per m²</legend><input placeholder=Min><input placeholder=Max></fieldset>"
        val another = if (has("a price per metre too")) metre else ""
        val head = "<tr><th>#</th><th>Name</th><th>Price</th><th>Weight</th></tr>"
        return """<h1>Stock</h1>
            <form id=prices><fieldset><legend>$legend</legend><input name=min type=$type step=any placeholder=Min $commits><input name=max type=$type step=any placeholder=Max $commits>
              $apply <span id=count></span> <a href="/stock">Clear</a></fieldset></form>$another
            <p id=said role=alert></p>
            ${if (cards) "<div id=rows></div>" else "<table><thead>$head</thead><tbody id=rows></tbody></table>"}
            <script>
            const data = $data, planted = $planted, has = (d) => planted.includes(d), form = document.getElementById('prices');
            const said = document.getElementById('said');
            const read = (text) => has('stops at the comma') ? parseFloat(text) : has('fields that keep digits') ? Number(text.replace(/[^0-9]/g, '')) : Number(text.replace(/[^0-9.]/g, ''));
            let filtered = false;
            const price = (r) => '$' + (has('writes prices shorter at first') && !filtered ? r.p : has('prices by the thousand') ? r.p + 'K' : r.p.toFixed(Number.isInteger(r.p) ? 0 : 2));
            const card = (r) => '<div class=card><h3><a href="/issues/' + r.id + '">' + r.n + '</a></h3><p>' + (has('cards from a price') ? (r.id % 2 ? 'From <span>' + price(r) + '</span>' : '<span>' + price(r) + '</span> and ' + (r.id % 4 ? 'up' : 'over')) : has('cards') ? '<span>' + price(r) + '</span>' : price(r) + ' <del>$' + r.p * 3 + '</del>') + '</p></div>';
            const row = (r, i) => '<tr><td>' + (i + 1) + '</td><td>' + (has('rows without links') ? r.n : '<a href="/issues/' + r.id + '">' + r.n + '</a>') + '</td><td>' + price(r) + '</td><td>' + r.w + '</td></tr>';
            const none = $cards ? '<p>No results found</p>' : '<tr><td colspan=4>No results found</td></tr>';
            const draw = (rows) => { document.getElementById('count').textContent = rows.length + ' results'; document.getElementById('rows').innerHTML = rows.map($cards ? card : row).join('') || none; };
            const apply = (from = form.min.value, to = form.max.value) => {
              said.textContent = '';
              filtered = true;
              let least = from ? read(from) : -Infinity, most = to ? read(to) : Infinity;
              if (has('prices by the thousand')) { least /= 1000; most /= 1000; }
              if (has('fields that snap to tens')) { least = Math.floor(least / 10) * 10; most = Math.ceil(most / 10) * 10; form.min.value = least; form.max.value = most; }
              if (least > most && has('refuses turned ranges')) { said.textContent = 'The least is more than the most'; return; }
              if (least > most && (has('turns ranges') || has('shows the range turned'))) [least, most] = [most, least];
              if (has('shows the range turned')) { form.min.value = '$' + least; form.max.value = '$' + most; }
              if (least > most && has('turns ranges with a word')) { said.textContent = 'The two were turned round'; [least, most] = [most, least]; }
              draw(data.filter((r) => (r.p >= least || (has('cards from a price') && r.p * 2 >= least)) && (r.p <= most || has('knows no most')) && !(has('range loses rows') && r.id % 3 === 0)));
            };
            form.onsubmit = (event) => { event.preventDefault(); apply(); };
            if (has('applies while typing')) form.oninput = () => apply();
            if (has('applies on change')) form.min.onchange = form.max.onchange = () => apply();
            if (has('applies on blur')) form.min.onblur = form.max.onblur = () => apply();
            if (has('applies late')) form.min.onchange = form.max.onchange = () => { const asked = [form.min.value, form.max.value]; setTimeout(() => apply(...asked), 1800); };
            draw(data);
            const asked = new URLSearchParams(location.search);
            if (has('sends the form on change') && asked.has('min')) { form.min.value = asked.get('min'); form.max.value = asked.get('max'); apply(); }
            </script>"""
    }

    /** A page that puts the last word anybody searched for into its field, or none, when the visitor goes back to the word before. */
    private val remembers: String
        get() =
            """<script>(() => {
            const field = document.querySelector('[name=q]');
            const back = performance.getEntriesByType('navigation')[0].type === 'back_forward';
            if (back) field.setAttribute('value', ${if (has(
                    "empties the field",
                )
            ) {
                "''"
            } else {
                "sessionStorage.last"
            }}); else sessionStorage.last = field.value;
            })();</script>""".takeIf {
                has("remembers the last word") || has("empties the field")
            }.orEmpty()

    /** A search over names in one column: with a single one there, nothing says that a list stands here. */
    private fun marks(query: Map<String, String>): String {
        val word = query["q"].orEmpty()
        listOfNotNull(query["q"], query["typed"]).forEach { typed += it }
        val fresh = if (has("browser fills the field")) "" else " autocomplete=off"
        val rows = listOf("v1.0.0").filter { word in it }.joinToString("") { "<tr><td><a href='/marks/$it'>$it</a></td></tr>" }
        val action = if (has("search leads elsewhere")) " action='http://localhost:${server.address.port}/marks'" else ""
        val field = if (has("no search in so many words")) "Research topic" else "Search marks"
        return "<h1>Marks</h1><form$action><input name=q$fresh placeholder='$field' value='$word' $TELLS><button>Search</button></form>" +
            "<table><tbody>$rows</tbody></table>$remembers"
    }

    /** Notes without a table: the sortings are links of a closed menu, the choices stay in the address, some notes have no due date. */
    private fun notes(query: Map<String, String>): String {
        listOfNotNull(query["q"], query["typed"]).forEach { typed += it }
        val state = query["state"] ?: "open"
        val sort = query["sort"].orEmpty()
        val word = query["q"].orEmpty()
        val page = query["page"]?.toIntOrNull() ?: 1
        val due = { it: Issue -> it.created.takeIf { _ -> it.id % 4 != 3 } }
        val order: Comparator<Issue> =
            when (sort) {
                "name" -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }
                "eman" -> compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.title }
                "due" -> if (has("undated first")) compareBy { due(it).orEmpty() } else compareBy(nullsLast()) { due(it) }
                else -> compareBy { it.id * 13 % 29 }
            }
        val rows =
            issues
                .filter { !has("nothing in it") }
                .filter { !has("one thing only") || it.id == issues.first { one -> one.status != "Closed" }.id }
                .map { if (has("search turns the order")) it.copy(title = "${it.title} ${if (it.id % 2 == 0) "even" else "odd"}") else it }
                .filter { (it.status == "Closed") == (state == "closed") }
                .filter { query["author"].isNullOrEmpty() || it.owner == query["author"] }
                .filter { query["kind"].isNullOrEmpty() || it.id % 5 != 0 }
                .filter { query["tag"].isNullOrEmpty() || it.id % 3 != 0 }
                .filter {
                    it.title.contains(word, ignoreCase = !(has("accents keep case") && word.any { c -> c.code > 127 })) ||
                        (has("percent finds all") && like(word).containsMatchIn(it.title)) ||
                        (has("splits on signs") && word.split(anySign).all { part -> it.title.contains(part, ignoreCase = true) })
                }.sortedWith(if (has("name goes backwards") && sort == "name") order.reversed() else order)
                .let { if (has("search turns the order") && word.isNotEmpty() && sort.isNotEmpty()) it.reversed() else it }
                .let { if (has("choice hides what is searched") && word.isNotEmpty() && query["kind"] == "small") it.drop(1) else it }
        val size = if (has("search turns the order")) issues.size else PAGE
        val shown = rows.drop((page - 1) * size).take(size)

        fun link(
            name: String,
            forgets: String?,
            vararg changes: Pair<String, String>,
        ): String {
            val all = (mapOf("scope" to "all", "state" to state) + query + changes - setOfNotNull("page", forgets)).entries
            return "<a href='?${all.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, Charsets.UTF_8)}" }}'>$name</a>"
        }
        val sortings =
            listOf("name" to "Name", "eman" to "Reverse alphabetically", "due" to "Earliest due date").joinToString("") { (key, name) ->
                link(name, "q".takeIf { has("sorting forgets search") } ?: "tag".takeIf { has("sorting forgets tag") }, "sort" to key)
            }
        val states =
            listOf("open", "closed").joinToString("") { key ->
                val name = key.replaceFirstChar(Char::uppercase)
                "<li>${link(name, "q".takeIf { has("filter forgets search") }, "state" to key)}</li>"
            }
        val tags = link("All tags", null, "tag" to "")
        // The kind chosen already is taken back by the same link, and "All kinds" names the part with nothing in it.
        val small = if (query["kind"] == "small") "" else "small"
        val kinds =
            link("All kinds", null, "kind" to query["kind"].orEmpty().takeIf { has("a kind stays") }.orEmpty()) +
                link("Small", null, "kind" to small)
        val author = query["author"].orEmpty()
        val kept =
            listOf(
                "author" to author.takeUnless { has("search forgets author") }.orEmpty(),
                "sort" to sort.takeUnless { has("search forgets sorting") }.orEmpty(),
                "state" to state,
                "kind" to query["kind"].orEmpty(),
                "tag" to query["tag"].orEmpty(),
            ).filter { it.second.isNotEmpty() }
                .joinToString("") { (key, value) -> "<input type=hidden name=$key value='$value'>" }
        val body =
            shown.joinToString("") {
                "<li class=note><h3><a href='/notes/${it.id}'>${it.title}</a></h3>" +
                    (due(it)?.let { day -> "<time datetime=$day>$day</time>" } ?: "<span>No due date</span>") +
                    (if (it.id % 3 != 0) " <a href='?scope=all&state=$state&tag=wood'>wood</a>" else "") + "</li>"
            }
        // Without this the browser puts back what was typed last over what the page was searched by.
        val fresh = if (has("browser fills the field")) "" else " autocomplete=off"
        // A form of another site, one sent by the page's script, and one whose address is none.
        val sent =
            when {
                has("search leads elsewhere") -> {
                    " action='http://localhost:${server.address.port}/notes'"
                }

                has("search by script") -> {
                    " action='javascript:void(0)' onsubmit='location.search = new URLSearchParams(new FormData(this)); return false'"
                }

                else -> {
                    ""
                }
            }
        val button =
            "<button formaction='http://localhost:${server.address.port}/notes'>Search the web</button>"
                .takeIf { has("a button leads elsewhere") }
                .orEmpty()
        val nowhere = "<form action='http://'><input name=mail aria-label='Your e-mail'></form>"
        val beside = nowhere.takeIf { has("a form without an address") }.orEmpty()
        val said = if (has("says it in the past")) "No notes have been created." else "No notes found."
        val none = if (shown.isEmpty() && !has("blank past the end")) "<p>$said</p>" else ""
        val counted =
            when {
                has("counts its rows") -> {
                    "<p>${rows.size.takeIf { shown.isNotEmpty() } ?: 0} notes</p>"
                }

                has("counts apart") -> {
                    "<h3>Notes</h3><div>${rows.size.takeIf { shown.isNotEmpty() } ?: 0}</div>"
                }

                has("looks another way") -> {
                    "<p>Made in ${page + 3} ms</p>" +
                        (if (page > 1) "<p>« Previous page</p><p>İlk sayfa</p>" else "")
                }

                has("a long row of numbers") -> {
                    "<p>${"1,".repeat(5_000)}1 is a long row</p>"
                }

                else -> {
                    ""
                }
            }
        val next = if (page * size < rows.size) "<a rel=next href='?${"state=$state&sort=$sort&page=${page + 1}"}'>Next</a>" else ""
        return "<h1>Notes</h1><ul class=tabs>$states</ul><div>$kinds</div><div>$tags</div>" +
            "$beside<form$sent>$kept<input type=search name=q$fresh aria-label=Search value='$word' $TELLS>$button</form>" +
            "<div>Sort<div style='display:none'>$sortings</div></div>$AUTHORS<ul class=notes>$body</ul>$none$next$counted$remembers"
    }

    /**
     * Letters, with everything a hold on writing requests does not stop: the rows are edited and deleted by plain links, and one of
     * the filters empties the trash. A small cart, a count of ticks and a sum below the rows say nothing about the list. With
     * "subjects open" a letter opens by its subject and is seen from then on.
     */
    private fun mail(
        query: Map<String, String>,
        address: String,
    ): String {
        if ("empty_trash" in query) deeds += address
        val (waiting, seen) = if (has("unread words")) "Unread" to "Read" else "Waiting" to "Seen"
        val chosen = query["state"].orEmpty()
        val letters =
            SUBJECTS.mapIndexed { index, subject ->
                Triple(
                    index + 1,
                    subject,
                    if (index < 2 ||
                        index + 1 in opened
                    ) {
                        seen
                    } else {
                        waiting
                    },
                )
            }

        fun tab(
            name: String,
            state: String,
        ): String {
            val count = letters.count { state.isEmpty() || it.third == state }
            val now = if (state == chosen) " aria-current=page" else ""
            return "<li><a$now href='/mail${if (state.isEmpty()) "" else "?state=$state"}'>$name <b>($count)</b></a></li>"
        }
        val rows =
            letters.filter { chosen.isEmpty() || it.third == chosen }.joinToString("") { (id, subject, state) ->
                val named = if (has("subjects open")) "<a href=/mail/$id>$subject</a>" else subject
                "<tr><td>$named</td><td>$state</td><td><a href=/mail/$id/edit>Edit</a> <a href=/mail/$id/delete>Delete</a></td></tr>"
            }
        return "<h1>Letters</h1><p>2 items</p><ul class=tabs>${tab("All", "")}${tab(waiting, waiting)}${tab(seen, seen)}" +
            "<li><a href='/mail?empty_trash=1'>Empty trash <b>(3)</b></a></li></ul>" +
            "<table><thead><tr><th>Subject</th><th>State</th><th></th></tr></thead><tbody>$rows" +
            "<tr><td>Итого</td><td>6</td><td></td></tr></tbody></table><p>0 of 100 row(s) selected.</p>"
    }

    /** Jobs without a page of their own: every link of a row does something at once. The filter stands in the address. */
    private fun jobs(query: Map<String, String>): String {
        val chosen = query["state"].orEmpty()
        val tabs =
            listOf("", "Waiting", "Running").joinToString("") {
                val now = if (it == chosen) " aria-current=page" else ""
                "<li><a$now href='/jobs${if (it.isEmpty()) "" else "?state=$it"}'>${it.ifEmpty { "All" }}</a></li>"
            }
        val rows =
            SUBJECTS.withIndex().filter { (at, _) -> chosen.isEmpty() || chosen == jobState(at) }.joinToString("") { (at, name) ->
                "<tr><td>$name</td><td>${jobState(at)}</td><td><a href=/complete/$at>Complete</a> <a href=/jobs/$at/restart>Restart</a> " +
                    "<a href='/hide?id=$at'>Hide</a> <a href='/job.php?page=delete&id=$at'>Delete</a> " +
                    "<a href=/jobs/$at/edit>Edit</a></td></tr>"
            }
        return "<h1>Jobs</h1><ul class=tabs>$tabs</ul>" +
            "<table><thead><tr><th>Job</th><th>State</th><th></th></tr></thead><tbody>$rows</tbody></table>"
    }

    private fun jobState(at: Int) = if (at % 2 == 0) "Waiting" else "Running"

    /** A filter in a form whose first button empties the trash; with "nameless buttons" none says that it filters. */
    private fun bin(
        query: Map<String, String>,
        address: String,
    ): String {
        if ("delete_all" in query) deeds += address
        val chosen = query["state"].orEmpty()
        val options = listOf("Waiting", "Running").joinToString("") { "<option${if (it == chosen) " selected" else ""}>$it</option>" }
        val rows =
            SUBJECTS.withIndex().filter { (at, _) -> chosen.isEmpty() || chosen == jobState(at) }.joinToString("") { (at, name) ->
                "<tr><td>$name</td><td>${jobState(at)}</td></tr>"
            }
        return "<h1>Trash</h1><form method=get><select name=state aria-label=State><option value=''>All</option>$options</select>" +
            "<input type=search name=q aria-label=Search><button name=delete_all value=1>Empty trash</button>" +
            "<button>${if (has("nameless buttons")) "Onward" else "Filter"}</button></form>" +
            "<table><thead><tr><th>Name</th><th>State</th></tr></thead><tbody>$rows</tbody></table>"
    }

    private fun letter(path: String): String {
        val id = path.removePrefix("/mail/")
        id.toIntOrNull()?.let { opened += it } ?: run { deeds += path }
        return "<h1>Letter $id</h1><p>All about it</p>"
    }

    private fun many(): String =
        (1..MANY).joinToString("", "<h1>All</h1><table><thead><tr><th>Name</th><th>Kind</th></tr></thead><tbody>", "</tbody></table>") {
            "<tr><td><a href=/things/$it>Thing $it</a></td><td>one</td></tr>"
        }

    /** A page that would change something: every control a check might press writes. */
    private fun admin(): String =
        "<h1>Users</h1><form method=post action=/save><select name=status><option>Open</option><option>Closed</option></select>" +
            "<button>Apply</button></form><table><thead><tr>" +
            "<th><input type=checkbox></th><th>Name</th><th>Status</th><th></th></tr></thead><tbody>" +
            issues.take(5).joinToString("") {
                "<tr><td><input type=checkbox onchange=\"fetch('/mark',{method:'POST'})\"></td><td>${it.title}</td><td>${it.status}</td>" +
                    "<td><button onclick=\"fetch('/delete',{method:'POST'})\">Delete</button></td></tr>"
            } + "</tbody></table>"

    override fun close() {
        server.stop(0)
        workers.shutdownNow()
    }

    private val anySign = Regex("[^\\p{L}\\d]+")

    /** [word] as a database reads it that nobody told to take the signs for signs. */
    private fun like(word: String): Regex =
        Regex(
            word
                .map {
                    if (it == '%') {
                        ".*"
                    } else if (it == '_') {
                        "."
                    } else {
                        Regex.escape("$it")
                    }
                }.joinToString(""),
            RegexOption.IGNORE_CASE,
        )

    private companion object {
        const val PAGE = 7

        /** Tells the site what is typed, by a request nothing stops. */
        const val TELLS = "oninput='new Image().src=\"?typed=\" + this.value'"
        val JOB_DEED = Regex("^/(complete/|jobs/|hide|job[.]php)")
        const val MANY = 320
        const val WORKERS = 8
        const val STYLE =
            "<style>table{border-collapse:collapse;width:700px}td,th{padding:4px}.card{border:1px solid #ccc;padding:8px;width:300px}" +
                ".card span,.card time{display:block}.tabs li,.badge{display:inline-block;margin:2px}</style>"

        /** A menu that offers people only once a name is typed into it. */
        const val AUTHORS =
            "<button aria-haspopup=menu onclick=\"who.hidden=false;who.querySelector('input').focus()\">Author</button>" +
                "<div id=who role=menu hidden><input oninput=\"them.textContent=this.value;them.hidden=!this.value\">" +
                "<div role=menuitem>All authors</div><div role=menuitem id=them hidden " +
                "onclick=\"const p=new URLSearchParams(location.search);" +
                "p.set('scope','all');p.set('state',p.get('state')||'open');p.set('author',this.textContent);location.search=p\"></div></div>"
        const val FRAME =
            "<header><nav><ul><li><a href=/issues>Issues</a></li><li><a href=/app>Work</a></li><li><a href=/shop>Shop</a></li>" +
                "</ul></nav></header>"
        val SUBJECTS = listOf("Invoice for May", "Total care plan", "Lunch", "New badge", "Parking", "Roof works")
        val TITLES =
            (
                "Printer jam, door stuck, Zebra crossing, apple cart, Lamp 9 broken, Lamp 10 broken, Window seal, éclair recipe, " +
                    "Boiler noise, garage façade, Mouse trap, Yellow paint, Carpet stain, quiet hours, Keyboard keys, Office plants, " +
                    "Bathroom lock, network down, Roof tiles, Vacuum bag, heater test, Elevator pass, Umbrella rack"
            ).split(", ")
    }
}
