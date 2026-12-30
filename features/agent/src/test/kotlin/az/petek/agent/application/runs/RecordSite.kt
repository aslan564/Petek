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

package az.petek.agent.application.runs

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** What can be wrong with [RecordSite]; without any of them it is a healthy site. */
internal enum class Defect {
    ESCAPES_TWICE,
    CUTS_NAMES,
    LOSES_LETTERS,
    RUNS_TAGS,
    OWN_PAGE_GONE,
    KEEPS_ANOTHER_NUMBER,
    SHOWS_ANOTHER_CHOICE,
    LOSES_EDITS,
    EDIT_EMPTIES_NOTES,
    LIST_STAYS_OLD,
    CANCEL_SAVES,
    ESCAPE_SAVES,
    ESCAPE_DOES_NOTHING,
    TAKES_BLANKS,
    BREAKS_ON_LONG,
    TAKES_BELOW_ZERO,
    TAKES_TURNED_DATES,
    TAKES_NAME_TWICE,
    BREAKS_ON_SIGNS,
    WAITS_FOR_APPROVAL,
    REFUSES_SIGNS,

    /** No defect: the script sends its form to another server, and goes on to the record's own page. */
    SAVES_ELSEWHERE,

    /** No defect: each thing needs a tag no other has, and a refusal is answered with 200. */
    NEEDS_OWN_TAG,
}

/**
 * A small site that keeps things people enter: `/things` is drawn by the server, `/notes` by a script that saves late, lists
 * a second after that and has its forms in dialogs.
 */
internal class RecordSite(
    private vararg val defects: Defect,
) : AutoCloseable {
    class Thing(
        val id: Int,
        var name: String,
        var amount: String,
        var kind: String,
        var notes: String,
        var start: String,
        var end: String,
    ) {
        var listedAs = name
        var tag = ""
        val since = System.currentTimeMillis()
    }

    val things = CopyOnWriteArrayList<Thing>(listOf(Thing(0, "Somebody's lamp", "3", "wood", "Mine", "2030-01-01", "2030-01-02")))
    val changed = CopyOnWriteArrayList<Int>()
    private val ids = AtomicInteger()
    private val server = serve()

    /** Where a script may keep things besides: another origin, whose requests nobody watches. */
    private val elsewhere = serve()

    private fun serve(): HttpServer =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { exchange ->
                try {
                    answer(exchange)
                } finally {
                    exchange.close()
                }
            }
            start()
        }

    val address = "http://127.0.0.1:${server.address.port}"

    override fun close() {
        server.stop(0)
        elsewhere.stop(0)
    }

    private fun has(defect: Defect) = defect in defects

    private fun answer(exchange: HttpExchange) {
        val path = exchange.requestURI.rawPath
        val form = if (exchange.requestMethod == "POST") read(exchange) else emptyMap()
        val thing = path.split('/').firstNotNullOfOrNull { it.toIntOrNull() }?.let { id -> things.firstOrNull { it.id == id } }
        when {
            path == "/things" && form.isEmpty() -> {
                page(exchange, 200, listPage())
            }

            path == "/things" -> {
                create(exchange, form, script = false)
            }

            path == "/things/new" -> {
                page(exchange, 200, formPage("/things", emptyMap(), null))
            }

            path == "/notes" -> {
                page(
                    exchange,
                    200,
                    NOTES
                        .replace("HOST", if (has(Defect.SAVES_ELSEWHERE)) "http://127.0.0.1:${elsewhere.address.port}" else "")
                        .replace("ESCAPES", "${!has(Defect.ESCAPE_DOES_NOTHING)}")
                        .replace("SAVES", "${has(Defect.ESCAPE_SAVES)}"),
                )
            }

            path == "/crew" -> {
                page(exchange, 200, formPage("/things", emptyMap(), null).replace(">Save<", ">Send invitation<"))
            }

            path == "/api/notes" && form.isEmpty() -> {
                json(
                    exchange,
                    200,
                    things
                        .filter {
                            System.currentTimeMillis() - it.since > LATE
                        }.joinToString(",", "[", "]", transform = ::json),
                )
            }

            path == "/api/notes" -> {
                create(exchange, form, script = true)
            }

            path.startsWith("/api/notes/") && thing != null -> {
                save(exchange, thing, form, script = true)
            }

            thing == null || (has(Defect.OWN_PAGE_GONE) && '%' in thing.name) -> {
                page(exchange, 404, "<h1>Not found</h1>")
            }

            path.endsWith("/edit") && form.isEmpty() -> {
                page(exchange, 200, formPage("/things/${thing.id}/edit", valuesOf(thing), null))
            }

            path.endsWith("/edit") -> {
                save(exchange, thing, form, script = false)
            }

            else -> {
                page(exchange, 200, ownPage(thing))
            }
        }
    }

    private fun refusal(
        form: Map<String, String>,
        self: Thing?,
    ): String? {
        val name = form.getValue("name")
        return when {
            has(Defect.NEEDS_OWN_TAG) && self == null && things.any { it.tag == form["tag"].orEmpty() } -> "A thing with this tag exists"

            name.isEmpty() || (name.isBlank() && !has(Defect.TAKES_BLANKS)) -> "Name is required"

            has(Defect.REFUSES_SIGNS) && name.any { !it.isLetter() && it != ' ' } -> "Name must hold letters only"

            name.length > 200 && !has(Defect.BREAKS_ON_LONG) && !has(Defect.CUTS_NAMES) -> "Name must be 200 characters at most"

            things.any { it !== self && it.name == name.trim() } &&
                !has(
                    Defect.TAKES_NAME_TWICE,
                )
            -> "This name is taken already, it must be unique"

            form["amount"].orEmpty().startsWith("-") && !has(Defect.TAKES_BELOW_ZERO) -> "Amount must be 0 or more"

            form["start"].orEmpty() > form["end"].orEmpty() && !has(Defect.TAKES_TURNED_DATES) -> "The end must be after the start"

            else -> null
        }
    }

    private fun create(
        exchange: HttpExchange,
        form: Map<String, String>,
        script: Boolean,
    ) {
        val name = form.getValue("name")
        if ((has(Defect.BREAKS_ON_SIGNS) && '%' in name) ||
            (has(Defect.BREAKS_ON_LONG) && name.length > 200)
        ) {
            return page(exchange, 500, "<h1>Oops</h1>")
        }
        refusal(form, null)?.let { return refuse(exchange, "/things", form, it, script) }
        val thing = Thing(ids.incrementAndGet(), "", "", "", "", "", "")
        put(thing, form)
        thing.listedAs = thing.name
        thing.tag = form["tag"].orEmpty()
        if (has(Defect.KEEPS_ANOTHER_NUMBER)) thing.amount = thing.amount.dropLast(2)
        if (!has(Defect.WAITS_FOR_APPROVAL)) things += thing
        if (script) return json(exchange, 202, if (has(Defect.SAVES_ELSEWHERE)) "{\"open\":\"/things/${thing.id}\"}" else "{}")
        redirect(exchange, if (has(Defect.WAITS_FOR_APPROVAL)) "/things" else "/things/${thing.id}")
    }

    private fun save(
        exchange: HttpExchange,
        thing: Thing,
        form: Map<String, String>,
        script: Boolean,
    ) {
        if (form["cancel"] != null && !has(Defect.CANCEL_SAVES)) return redirect(exchange, "/things/${thing.id}")
        refusal(form, thing)?.let { return refuse(exchange, "/things/${thing.id}/edit", form, it, script) }
        changed += thing.id
        if (!has(Defect.LOSES_EDITS)) put(thing, form)
        if (has(Defect.EDIT_EMPTIES_NOTES)) thing.notes = ""
        if (!has(Defect.LIST_STAYS_OLD)) thing.listedAs = thing.name
        if (script) json(exchange, 200, "{}") else redirect(exchange, "/things/${thing.id}")
    }

    private fun put(
        thing: Thing,
        form: Map<String, String>,
    ) {
        thing.name = stored(form.getValue("name").trim())
        thing.amount = form["amount"].orEmpty()
        thing.kind = form["kind"].orEmpty()
        thing.notes = form["notes"].orEmpty()
        thing.start = form["start"].orEmpty()
        thing.end = form["end"].orEmpty()
    }

    private fun stored(name: String): String =
        when {
            has(Defect.CUTS_NAMES) -> name.take(50)
            has(Defect.LOSES_LETTERS) -> name.replace(Regex("[əğıİƏĞ]"), "?")
            else -> name
        }

    private fun refuse(
        exchange: HttpExchange,
        action: String,
        form: Map<String, String>,
        why: String,
        script: Boolean,
    ) = if (script) {
        json(
            exchange,
            422,
            "{\"error\":\"$why\"}",
        )
    } else {
        page(exchange, if (has(Defect.NEEDS_OWN_TAG)) 200 else 422, formPage(action, form, why))
    }

    private fun valuesOf(thing: Thing) =
        mapOf(
            "name" to thing.name,
            "amount" to thing.amount,
            "kind" to thing.kind,
            "notes" to thing.notes,
            "start" to thing.start,
            "end" to thing.end,
        )

    private fun listPage(): String =
        "<h1>Things</h1><a href='/things/new'>New thing</a><ul>" +
            things.joinToString(
                "",
            ) { "<li><a href='/things/${it.id}'>${shown(it.listedAs)}</a> <a href='/things/${it.id}/edit'>Edit</a></li>" } +
            "</ul>"

    private fun ownPage(thing: Thing): String {
        val kind = if (has(Defect.SHOWS_ANOTHER_CHOICE)) "wood" else thing.kind
        val amount =
            thing.amount
                .toBigDecimalOrNull()
                ?.let { "%,.2f".format(java.util.Locale.ROOT, it) }
                .orEmpty()
        val care = if (has(Defect.SAVES_ELSEWHERE)) "<p>It must be kept dry.</p>" else ""
        return "<h1>${shown(thing.name)}</h1>$care<dl><dt>Amount</dt><dd>$amount</dd><dt>Kind</dt><dd>${KINDS[kind].orEmpty()}</dd></dl>" +
            "<p style='white-space:pre-line'>${safe(
                thing.notes,
            )}</p><p>${thing.start} – ${thing.end}</p><a href='/things/${thing.id}/edit'>Edit</a>"
    }

    private fun shown(name: String): String =
        when {
            has(Defect.RUNS_TAGS) -> name
            has(Defect.ESCAPES_TWICE) -> safe(safe(name))
            else -> safe(name)
        }

    private fun formPage(
        action: String,
        values: Map<String, String>,
        error: String?,
    ): String {
        fun value(name: String) = safe(values[name].orEmpty())
        val kinds =
            KINDS.entries.joinToString(
                "",
            ) { (id, name) -> "<option value='$id' ${if (values["kind"] == id) "selected" else ""}>$name</option>" }
        return "<h1>Thing</h1>${error?.let { "<p role=alert>$it</p>" }.orEmpty()}<form method=post action='$action' novalidate>" +
            "<p>A name must be unique.</p>" +
            "<label>Name * <input name=name value=\"${value("name")}\"></label>" +
            (if (has(Defect.NEEDS_OWN_TAG)) "<label>Tag * <input name=tag required value=\"${value("tag")}\"></label>" else "") +
            "<label>Amount <input name=amount type=number min=0 step=0.01 value=\"${value("amount")}\"></label>" +
            "<label>Kind <select name=kind>$kinds</select></label>" +
            "<label>Notes <textarea name=notes>\n${value("notes")}</textarea></label>" +
            "<label>Write a note about this page update (optional) <input name=summary></label>" +
            // An editor takes this one over as soon as somebody works with the form.
            "<label>Script <textarea name=script></textarea></label>" +
            "<script>document.querySelector('[name=name]').onfocus = () => document.querySelector('[name=script]').hidden = true</script>" +
            "<label>Start date <input name=start type=date value=\"${value("start")}\"></label>" +
            "<label>End date <input name=end type=date value=\"${value("end")}\"></label>" +
            "<button id=save>Save</button>${if (values.isEmpty()) "" else "<button name=cancel value=1>Cancel</button>"}</form>"
    }

    private fun json(thing: Thing) =
        "{\"id\":${thing.id},\"name\":${quoted(thing.name)},\"listed\":${quoted(thing.listedAs)},\"notes\":${quoted(thing.notes)}}"

    private fun quoted(text: String) =
        "\"" +
            text
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\r", "")
                .replace("\n", "\\n") + "\""

    private fun safe(text: String) =
        text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

    private fun read(exchange: HttpExchange): Map<String, String> =
        exchange.requestBody.readBytes().toString(StandardCharsets.UTF_8).split('&').filter { '=' in it }.associate {
            it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), StandardCharsets.UTF_8)
        }

    private fun page(
        exchange: HttpExchange,
        status: Int,
        body: String,
    ) = send(exchange, status, "text/html", "<!doctype html><html lang=en><title>Things</title><body>$body")

    private fun json(
        exchange: HttpExchange,
        status: Int,
        body: String,
    ) = send(exchange, status, "application/json", body)

    private fun send(
        exchange: HttpExchange,
        status: Int,
        type: String,
        body: String,
    ) {
        val bytes = body.toByteArray()
        exchange.responseHeaders.add("Content-Type", "$type; charset=utf-8")
        exchange.responseHeaders.add("Access-Control-Allow-Origin", "*")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.write(bytes)
    }

    private fun redirect(
        exchange: HttpExchange,
        to: String,
    ) {
        exchange.responseHeaders.add("Location", to)
        exchange.sendResponseHeaders(303, -1)
    }

    companion object {
        /** How long the script-drawn list goes without a new note. */
        private const val LATE = 1_000L
        private val KINDS = linkedMapOf("wood" to "Oak wood", "steel" to "Cold steel")

        private val NOTES =
            """
            <h1>Notes</h1><button id=add>New note</button><p id=said role=status></p><ul id=list></ul>
            <dialog id=box aria-modal=true><form id=form>
              <label>Title * <input id=title name=name></label><label>Notes <textarea id=notes name=notes></textarea></label>
              <p id=wrong role=alert></p><button id=keep>Save</button><button type=button id=close>Cancel</button></form></dialog>
            <script>
              const at = id => document.getElementById(id); let editing = null;
              async function draw() {
                const all = await (await fetch('/api/notes')).json(); at('list').replaceChildren();
                for (const one of all) {
                  const row = document.createElement('li'); row.textContent = one.listed + ' ';
                  const edit = document.createElement('button'); edit.textContent = 'Edit'; edit.onclick = () => show(one);
                  row.append(edit); at('list').append(row);
                }
              }
              function show(one) {
                editing = one; at('title').value = one ? one.name : ''; at('notes').value = one ? one.notes : '';
                at('wrong').textContent = ''; at('box').showModal();
              }
              async function send() {
                const body = new URLSearchParams({name: at('title').value, notes: at('notes').value});
                const answer = await fetch('HOST' + (editing ? '/api/notes/' + editing.id : '/api/notes'), {method: 'POST', body});
                if (!answer.ok) { at('wrong').textContent = (await answer.json()).error; return; }
                const next = (await answer.json()).open; if (next) { location.href = next; return; }
                at('box').close(); at('said').textContent = 'Saved'; setTimeout(draw, 1200);
              }
              at('add').onclick = () => show(null); at('close').onclick = () => at('box').close();
              at('form').onsubmit = event => { event.preventDefault(); setTimeout(send, 300); };
              at('box').addEventListener('cancel', event => { if (SAVES) send(); });
              at('box').addEventListener('keydown', event => { if (event.key === 'Escape' && !ESCAPES) event.preventDefault(); });
              draw();
            </script>
            """.trimIndent()
    }
}
