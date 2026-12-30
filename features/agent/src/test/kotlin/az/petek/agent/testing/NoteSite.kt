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
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A notebook for `markup_form`: `/new` makes a note, `/notes` lists them, `/search` says what was looked for, `/order` asks in
 * two parts and shows them again. A site as it should be shows every text as it was typed; [defects] make elements of it.
 */
class NoteSite(
    private val defects: Set<String> = emptySet(),
    private val habits: Set<String> = emptySet(),
) : AutoCloseable {
    /** Title and text of every note taken. */
    val notes = CopyOnWriteArrayList<Pair<String, String>>()

    /** Whether somebody went on from the list of notes to the page behind it. */
    @Volatile
    var toured = false
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    val baseUrl: URI get() = URI("http://127.0.0.1:${server.address.port}")

    init {
        server.createContext("/") { exchange ->
            val body = exchange.requestBody.readBytes().decodeToString()
            val (status, page) = answer(exchange.requestMethod, exchange.requestURI, body)
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            if (status == SEE_OTHER) exchange.responseHeaders.add("Location", page)
            val bytes = page(page).toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    override fun close() = server.stop(0)

    private fun answer(
        method: String,
        address: URI,
        body: String,
    ): Pair<Int, String> {
        val sent =
            (if (method == "POST") body else address.rawQuery.orEmpty()).split('&').associate { pair ->
                pair.substringBefore('=') to URLDecoder.decode(pair.substringAfter('=', ""), Charsets.UTF_8)
            }
        return when (address.path) {
            "/new" -> {
                if (method == "POST") save(sent) else OK to noteForm("")
            }

            "/notes" -> {
                OK to
                    "<h1>Notes</h1>" +
                    "<p>Note saved. We could not match it to a folder</p>"
                        .takeIf {
                            "sad good news" in habits
                        }.orEmpty() +
                    "<ul>" +
                    (
                        if ("keeps to itself" in
                            habits
                        ) {
                            emptyList()
                        } else {
                            notes
                        }
                    ).joinToString(
                        "",
                    ) { (title, text) ->
                        "<li>${shown(
                            title,
                            "title",
                        )}${": ${shown(text, "text")}".takeUnless { "titles only" in habits }.orEmpty()}</li>"
                    } +
                    "</ul>" +
                    "<form method=\"post\" action=\"/tour\"><button>Next</button></form>"
            }

            "/tour" -> {
                OK to "<h1>Tour</h1>".also { toured = true }
            }

            "/search" -> {
                OK to "<h1>Search</h1><form><label>Look for <input name=\"q\"></label><button id=\"send\">Look</button></form>" +
                    sent["q"].orEmpty().let { if (it.isEmpty()) "" else "<p>Nothing for ${shown(it, "search")}</p>" }
            }

            else -> {
                OK to ORDER.replace("RAW", ("order" in defects).toString())
            }
        }
    }

    private fun save(sent: Map<String, String>): Pair<Int, String> {
        val (title, text) = sent["title"].orEmpty() to sent["text"].orEmpty()
        if ('<' in title && "plain names" in habits) return BAD to noteForm("The title is invalid: letters only")
        if ("turns all down" in habits) return BAD to noteForm("The note is invalid")
        if ('<' in title + text && "plain texts" in habits) return BAD to noteForm("The note is invalid: no signs, please")
        if ("breaks" in habits) return BROKEN to "<h1>Something went wrong</h1>"
        notes += title to text
        return SEE_OTHER to "/notes"
    }

    private fun shown(
        text: String,
        place: String,
    ): String =
        when {
            place in defects -> text
            "takes tags out" in habits -> text.replace(Regex("<[^>]*>"), "")
            else -> text.replace("&", "&amp;").replace("<", "&lt;")
        }

    private fun noteForm(said: String): String {
        val limit = if ("short titles" in habits) "maxlength=\"12\"" else ""
        val shownAs = if ("preview" in defects) "innerHTML" else "textContent"
        return """<h1>New note</h1><p>$said</p>
            <form method="post"><label>Title <input name="title" $limit></label>
            <label>Text <textarea name="text"></textarea></label><button id="send">Save the note</button></form>
            <p id="preview"></p>
            <script>
            const preview = document.getElementById('preview');
            document.querySelector('textarea').oninput = (e) => { preview.$shownAs = e.target.value; };
            </script>"""
    }

    private fun page(body: String) = "<!doctype html><html lang=\"en\"><head><title>Notes</title></head><body>$body</body></html>"

    private companion object {
        const val OK = 200
        const val SEE_OTHER = 303
        const val BAD = 422
        const val BROKEN = 500
        const val ORDER = """<main></main><script>
        const main = document.querySelector('main'); let name = '';
        const first = () => {
          main.innerHTML = '<h1>Order</h1><label>Your name <input id="name"></label><button id="send">Next</button>';
          document.getElementById('send').onclick = () => { name = document.getElementById('name').value; if (name) second(); };
        };
        const second = () => {
          main.innerHTML = '<h1>Check it</h1><p id="who"></p><button id="order">Place the order</button>';
          document.getElementById('who')[RAW ? 'innerHTML' : 'textContent'] = name;
        };
        first();
        </script>"""
    }
}
