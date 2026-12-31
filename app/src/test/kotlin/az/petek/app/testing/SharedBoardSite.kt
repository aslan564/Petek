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

package az.petek.app.testing

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentSkipListMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * A small site whose records belong to everybody: whoever signs up may add an item, change and delete any item and
 * change the site's settings, as on many real sites for trying things. It starts with [items] and settings somebody
 * else wrote, so a test can tell what Pətək did to them, and with [bugs] planted, so a test can count which ones
 * Pətək finds without a scenario. Loopback only, state in memory.
 */
internal class SharedBoardSite(
    private val bugs: Set<BoardBug> = emptySet(),
) : AutoCloseable {
    data class Item(
        val title: String,
        val amount: String,
    )

    private val stored = ConcurrentSkipListMap<Int, Item>()
    private val accounts = ConcurrentHashMap<String, Pair<String, String>>()
    private val sessions = ConcurrentHashMap<String, String>()
    private val next = AtomicInteger(1)

    @Volatile
    private var siteName = "Bizim lövhə"

    init {
        listOf("Kürsü" to "12", "Masa" to "40", "Lampa" to "7", "Xalça" to "95").forEach { (title, amount) ->
            stored[next.getAndIncrement()] = Item(title, amount)
        }
        accounts["owner@board.example"] = "Sahib" to "owner-password"
    }

    /** Everything somebody else wrote: the items there from the start, the settings and the owner's account. */
    fun others(): Map<String, String> =
        (1..OTHERS).associate { "item $it" to stored[it].toString() } +
            mapOf("site name" to siteName, "owner" to accounts["owner@board.example"].toString())

    /** The items written since the start. */
    fun written(): List<Item> = stored.tailMap(OTHERS + 1).values.toList()

    private val executor = Executors.newVirtualThreadPerTaskExecutor()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also { server ->
            server.executor = executor
            server.createContext("/") { exchange -> exchange.use(::handle) }
            server.start()
        }

    val baseUrl: URI = URI("http://127.0.0.1:${server.address.port}")

    override fun close() {
        server.stop(0)
        executor.close()
    }

    private fun handle(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        val form = if (exchange.requestMethod == "POST") pairs(exchange.requestBody.readAllBytes().decodeToString()) else emptyMap()
        val query = pairs(exchange.requestURI.rawQuery.orEmpty())
        val email = cookie(exchange)?.let(sessions::get)
        val item =
            ITEM
                .matchEntire(path)
                ?.groupValues
                ?.get(1)
                ?.toInt()
        val post = exchange.requestMethod == "POST"
        when {
            path == "/register" && post -> register(exchange, form)
            path == "/login" && post -> signIn(exchange, form)
            path == "/register" -> exchange.page("Qeydiyyat", null, registerForm())
            path == "/login" -> exchange.page("Giriş", null, loginForm())
            path == "/" && email == null -> exchange.page("Xoş gəldiniz", null, WELCOME + deadLink())
            !KNOWN.matches(path) -> exchange.page("Tapılmadı", email, "<p>Belə səhifə yoxdur.</p>", NOT_FOUND)
            email == null -> exchange.redirect("/login")
            path == "/logout" -> cookie(exchange)?.let(sessions::remove).also { exchange.redirect("/login") }
            path == "/" -> exchange.page("Elanlar", email, home(query["q"].orEmpty()))
            path == "/items" && post -> add(exchange, email, form)
            path == "/settings" && post -> rename(form["site"].orEmpty()).also { exchange.redirect("/settings") }
            path == "/settings" -> exchange.page("Ayarlar", email, settings())
            item == null || stored[item] == null -> exchange.page("Tapılmadı", email, "<p>Belə səhifə yoxdur.</p>", NOT_FOUND)
            path.endsWith("/delete") && post -> stored.remove(item).also { exchange.redirect("/") }
            post -> change(exchange, item, form)
            else -> exchange.page(stored.getValue(item).title, email, item(item, "saved" in query))
        }
    }

    private fun rename(name: String) {
        if (name.isNotBlank()) siteName = name
    }

    private fun register(
        exchange: HttpExchange,
        form: Map<String, String>,
    ) {
        val email = form["email"].orEmpty().lowercase()
        val problem =
            when {
                form["name"].isNullOrBlank() || '@' !in email || form["password"].orEmpty().length < SHORTEST -> "Sahələri düzgün doldurun."
                accounts.putIfAbsent(email, form.getValue("name") to form.getValue("password")) != null -> "Bu e-poçtla hesab artıq var."
                else -> return exchange.session(email)
            }
        exchange.page("Qeydiyyat", null, alert("register-error", problem) + registerForm(), REFUSED)
    }

    private fun signIn(
        exchange: HttpExchange,
        form: Map<String, String>,
    ) {
        val email = form["email"].orEmpty().lowercase()
        val account = accounts[email]
        val fits = account != null && (account.second == form["password"] || BoardBug.ANY_PASSWORD in bugs)
        if (fits) return exchange.session(email)
        exchange.page("Giriş", null, alert("login-error", "E-poçt və ya parol yanlışdır.") + loginForm(), UNAUTHORIZED)
    }

    private fun add(
        exchange: HttpExchange,
        email: String,
        form: Map<String, String>,
    ) {
        val item = Item(form["title"].orEmpty().trim(), form["amount"].orEmpty().trim())
        val problem = if (BoardBug.EMPTY_ACCEPTED in bugs) null else problem(item)
        if (problem != null) return exchange.page("Elanlar", email, alert("item-error", problem) + home(""), REFUSED)
        // A second press of the button sends the same form again: a correct site keeps one.
        val again = stored.tailMap(OTHERS + 1).entries.firstOrNull { it.value == item }
        val id = again?.key?.takeIf { BoardBug.SAVED_TWICE !in bugs } ?: next.getAndIncrement().also { stored[it] = item }
        exchange.redirect("/items/$id")
    }

    private fun change(
        exchange: HttpExchange,
        id: Int,
        form: Map<String, String>,
    ) {
        val item = Item(form["title"].orEmpty().trim(), form["amount"].orEmpty().trim())
        if (problem(item) == null && BoardBug.EDIT_LOST !in bugs) stored[id] = item
        exchange.redirect(if (problem(item) == null) "/items/$id?saved=1" else "/items/$id")
    }

    private fun problem(item: Item): String? =
        when {
            item.title.isEmpty() -> "Başlıq boş ola bilməz."
            (item.amount.toIntOrNull() ?: -1) < 0 -> "Məbləğ düzgün deyil."
            else -> null
        }

    private fun home(search: String): String {
        val shown = if (BoardBug.SEARCH_IGNORED in bugs) stored else stored.filterValues { it.title.contains(search, ignoreCase = true) }
        val rows =
            shown.entries.reversed().joinToString("") { (id, item) ->
                "<li data-testid=\"board-item\"><a href=\"/items/$id\">${item.title.escaped()}</a> " +
                    "<span>${item.amount.escaped()}</span></li>"
            }
        return "<h1>Elanlar</h1>" +
            "<form action=\"/\" role=\"search\"><label>Axtar <input type=\"search\" name=\"q\" value=\"${search.escaped()}\"" +
            " autocomplete=\"off\" data-testid=\"board-search\">" +
            "</label><button data-testid=\"board-search-go\">Axtar</button></form>" +
            "<ul>$rows</ul>" + (if (shown.isEmpty()) "<p>Nəticə yoxdur.</p>" else "") +
            fields("/items", Item("", "1"), "item-submit", "Elan əlavə et")
    }

    private fun item(
        id: Int,
        saved: Boolean,
    ): String {
        val item = stored.getValue(id)
        return "<h1>${item.title.escaped()}</h1>" + (if (saved) "<p role=\"status\">Yadda saxlanıldı.</p>" else "") +
            fields("/items/$id", item, "item-save", "Yadda saxla") +
            "<form method=\"post\" action=\"/items/$id/delete\"><button data-testid=\"item-delete\">Sil</button></form>"
    }

    private fun fields(
        action: String,
        item: Item,
        button: String,
        text: String,
    ): String =
        "<form method=\"post\" action=\"$action\">" +
            "<label>Başlıq <input name=\"title\" value=\"${item.title.escaped()}\" data-testid=\"item-title\"></label>" +
            "<label>Məbləğ <input name=\"amount\" type=\"number\" value=\"${item.amount.escaped()}\" data-testid=\"item-amount\"></label>" +
            "<button data-testid=\"$button\">$text</button></form>"

    private fun settings(): String =
        "<h1>Ayarlar</h1><form method=\"post\" action=\"/settings\"><label>Saytın adı <input name=\"site\" " +
            "value=\"${siteName.escaped()}\" data-testid=\"settings-name\"></label>" +
            "<button data-testid=\"settings-save\">Ayarları saxla</button></form>"

    private fun deadLink(): String = if (BoardBug.DEAD_LINK in bugs) " <a href=\"/static/help\">Kömək</a>" else ""

    private fun registerForm(): String =
        "<h1>Qeydiyyat</h1><form method=\"post\" action=\"/register\">" + field("Ad", "register-name", "name", "text") +
            field("E-poçt", "register-email", "email", "email") + field("Parol", "register-password", "password", "password") +
            "<button data-testid=\"register-submit\">Qeydiyyatdan keç</button></form>"

    private fun loginForm(): String =
        "<h1>Giriş</h1><form method=\"post\" action=\"/login\">" + field("E-poçt", "login-email", "email", "email") +
            field("Parol", "login-password", "password", "password") + "<button data-testid=\"login-submit\">Daxil ol</button></form>"

    private fun field(
        label: String,
        id: String,
        name: String,
        type: String,
    ): String = "<label>$label <input name=\"$name\" type=\"$type\" data-testid=\"$id\"></label>"

    private fun alert(
        id: String,
        text: String,
    ): String = "<p role=\"alert\" data-testid=\"$id\">$text</p>"

    private fun HttpExchange.page(
        title: String,
        email: String?,
        content: String,
        status: Int = OK,
    ) {
        val who =
            email?.let {
                "<span data-testid=\"current-user-name\">${accounts[it]?.first.orEmpty().escaped()}</span> " +
                    "<a href=\"/settings\">Ayarlar</a>" +
                    "<form method=\"post\" action=\"/logout\"><button data-testid=\"logout\">Çıxış</button></form>"
            }
        val html =
            "<!DOCTYPE html><html lang=\"az\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\">" +
                "<meta name=\"description\" content=\"Hamının elan lövhəsi.\"><link rel=\"icon\" href=\"data:,\">" +
                "<style>body{overflow-wrap:anywhere}</style>" +
                "<title>${title.escaped()} · Lövhə</title></head><body><nav><a href=\"/\">Lövhə</a> ${who.orEmpty()}</nav>" +
                "<main>$content</main></body></html>"
        val bytes = html.toByteArray()
        responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.write(bytes)
    }

    private fun HttpExchange.redirect(to: String) {
        responseHeaders.add("Location", to)
        sendResponseHeaders(SEE_OTHER, -1)
    }

    private fun HttpExchange.session(email: String) {
        val token = UUID.randomUUID().toString()
        sessions[token] = email
        responseHeaders.add("Set-Cookie", "board=$token; Path=/; HttpOnly")
        redirect("/")
    }

    private fun cookie(exchange: HttpExchange): String? =
        exchange.requestHeaders["Cookie"]?.firstNotNullOfOrNull { header -> COOKIE.find(header)?.groupValues?.get(1) }

    private fun pairs(encoded: String): Map<String, String> =
        encoded.split('&').filter { it.isNotEmpty() }.associate { pair ->
            fun decoded(text: String) = URLDecoder.decode(text, Charsets.UTF_8)
            decoded(pair.substringBefore('=')) to decoded(pair.substringAfter('=', ""))
        }

    private fun String.escaped(): String = replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")

    private companion object {
        const val OTHERS = 4
        const val SHORTEST = 8
        const val OK = 200
        const val SEE_OTHER = 303
        const val UNAUTHORIZED = 401
        const val NOT_FOUND = 404
        const val REFUSED = 422
        const val WELCOME = "<h1>Hamının lövhəsi</h1><a href=\"/register\">Qeydiyyat</a> <a href=\"/login\">Daxil ol</a>"
        val ITEM = Regex("""/items/(\d{1,6})(?:/delete)?""")
        val KNOWN = Regex("""/(?:logout|settings|items(?:/\d{1,6}(?:/delete)?)?)?""")
        val COOKIE = Regex("""board=([\w-]+)""")
    }
}

/** The defects a [SharedBoardSite] can have, and the words with which a failed step reports each. */
internal enum class BoardBug(
    val reason: String,
    val names: String = "",
) {
    /** Pressing the button twice adds the item twice. */
    SAVED_TWICE("saved_twice"),

    /** An item without a title, or with a wrong amount, is taken. */
    EMPTY_ACCEPTED("empty_form_accepted"),

    /** A change is said to be saved and is not. */
    EDIT_LOST("edit_lost"),

    /** The search shows everything. */
    SEARCH_IGNORED("search_ignored"),

    /** Any password opens an account. */
    ANY_PASSWORD("wrong_login_accepted"),

    /** The welcome page links to a page that is not there. */
    DEAD_LINK("unhealthy_page", names = "/static/help"),
}
