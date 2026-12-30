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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** What a [WorkSite] does wrong. */
internal enum class WorkDefect {
    /** A new name is answered with 200 and not kept. */
    LOSES_NAMES,

    /** A name left with Escape is saved. */
    ESCAPE_SAVES,

    /** A name of blanks is refused for a new board and kept for one there is. */
    TAKES_BLANKS,

    /** What was thrown away stays as it was. */
    TRASH_KEEPS,

    /** A new board is answered with 500. */
    MAKING_BREAKS,

    /** A new board is answered with 500 the first time only. */
    MAKING_BREAKS_ONCE,

    /** "Move to trash" of one board throws away all of them. */
    TRASH_TAKES_ALL,

    /** No defect: "New" makes a board at once, and its name is typed into the list. */
    MAKES_AT_ONCE,

    /** No defect: a page of a thing has its name as a heading, and "Rename" in its menu shows the field. */
    NAME_BEHIND_BUTTON,

    /** No defect: a new name is kept while it is typed, so Escape has nothing to take back. */
    SAVES_WHILE_TYPING,

    /** No defect: the menu of "New" only leads to things about other people. */
    ONLY_INVITES,

    /** No defect: the site refuses every new name and says so. */
    REFUSES_NAMES,

    /** A link typed into a field of a thing is shown and not kept. */
    LOSES_LINKS,

    /** An amount left with Escape is saved. */
    FIELD_ESCAPE_SAVES,

    /** What is no link is refused without a word. */
    REFUSES_LINKS_SILENTLY,

    /** No defect: a field of a thing keeps what is typed while it is typed. */
    FIELDS_SAVE_WHILE_TYPING,
}

/**
 * A small site where people build things of their own, drawn by a script: "New" offers a board, which only needs a name, and
 * a question, which is made of something and led on before it can be saved.
 */
internal class WorkSite(
    private vararg val defects: WorkDefect,
    /** Whether "New" offers a question besides a board. */
    private val questions: Boolean = false,
    /** Whether the page of a thing has fields that are filled in where they stand. */
    private val fields: Boolean = false,
) : AutoCloseable {
    class Thing(
        val id: Int,
        val kind: String,
        @Volatile var name: String,
    ) {
        @Volatile var thrownAway = false
        val fields = ConcurrentHashMap(mapOf("Website" to "", "Budget" to "", "Remark" to "", "Contact e-mail" to ""))
    }

    val things = CopyOnWriteArrayList(listOf(Thing(1, "board", "Somebody's board"), Thing(1, "question", "Somebody's question")))
    val invited = AtomicInteger()
    private val ids = AtomicInteger(1)
    private val broken = AtomicInteger()

    /** Every request that changes something, as `PUT /api/board/3`. */
    val writes = CopyOnWriteArrayList<String>()

    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { exchange -> exchange.use(::answer) }
            start()
        }

    val address = "http://127.0.0.1:${server.address.port}"

    override fun close() = server.stop(0)

    private fun has(defect: WorkDefect) = defect in defects

    private fun answer(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        val body = exchange.requestBody.readBytes().decodeToString()
        val parts = path.trim('/').split('/')
        when {
            !path.startsWith("/api/") -> {
                exchange.send(200, "text/html", page())
            }

            path == "/api/recents" -> {
                exchange.send(200, "application/json", "{}")
            }

            exchange.requestMethod == "GET" && parts.size == 3 -> {
                show(exchange, parts[1], parts[2])
            }

            exchange.requestMethod == "GET" -> {
                exchange.send(200, "application/json", things.filterNot { it.thrownAway }.joinToString(",", "[", "]", transform = ::json))
            }

            else -> {
                writes += "${exchange.requestMethod} $path"
                change(exchange, parts, body)
            }
        }
    }

    private fun change(
        exchange: HttpExchange,
        parts: List<String>,
        body: String,
    ) {
        val kind = parts[1]
        when {
            kind == "invite" -> {
                invited.incrementAndGet()
                exchange.send(200, "application/json", "{}")
            }

            exchange.requestMethod == "DELETE" -> {
                things.forEach { it.thrownAway = true }
                exchange.send(200, "application/json", "{}")
            }

            exchange.requestMethod == "POST" -> {
                val breaks = has(WorkDefect.MAKING_BREAKS) || (has(WorkDefect.MAKING_BREAKS_ONCE) && broken.getAndIncrement() == 0)
                if (breaks) return exchange.send(500, "application/json", "{}")
                val thing = Thing(ids.incrementAndGet(), kind, body)
                things += thing
                exchange.send(200, "application/json", json(thing))
            }

            else -> {
                val thing = things.first { it.kind == kind && it.id == parts[2].toInt() }
                if (parts.getOrNull(3) == "trash") {
                    if (!has(WorkDefect.TRASH_KEEPS)) thing.thrownAway = true
                } else if (parts.getOrNull(3) == "field") {
                    val (field, value) = body.split('=', limit = 2)
                    if (!(field == "Website" && has(WorkDefect.LOSES_LINKS))) thing.fields[field] = value
                } else {
                    if (has(WorkDefect.REFUSES_NAMES)) return exchange.send(400, "application/json", "{}")
                    if (!has(WorkDefect.LOSES_NAMES)) thing.name = body
                }
                exchange.send(200, "application/json", json(thing))
            }
        }
    }

    private fun show(
        exchange: HttpExchange,
        kind: String,
        id: String,
    ) {
        val thing = things.firstOrNull { it.kind == kind && it.id == id.toInt() }
        if (thing == null) exchange.send(404, "application/json", "{}") else exchange.send(200, "application/json", json(thing))
    }

    private fun json(thing: Thing) =
        """{"id":${thing.id},"kind":"${thing.kind}","name":"${thing.name.replace(
            "\\",
            "\\\\",
        ).replace("\"", "\\\"")}","gone":${thing.thrownAway},""" +
            thing.fields.entries.joinToString(",", "\"fields\":{", "}}") { (field, value) -> "\"$field\":\"$value\"" }

    private fun HttpExchange.send(
        status: Int,
        type: String,
        text: String,
    ) {
        val bytes = text.encodeToByteArray()
        responseHeaders.add("Content-Type", "$type; charset=utf-8")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.write(bytes)
    }

    private fun page() =
        PAGE
            .replace(
                "/*DEFECTS*/",
                defects.joinToString(",") {
                    "'${it.name}'"
                },
            ).replace("/*QUESTIONS*/", "$questions")
            .replace("/*FIELDS*/", "$fields")

    private companion object {
        val PAGE =
            """
            <!doctype html><html lang="en"><head><title>Works</title></head><body>
            <header><a href="/home">Home</a> <button id="new" aria-haspopup="menu">New</button> <div id="menu"></div></header>
            <main id="main"></main><div id="over"></div>
            <script>
            const has = d => [/*DEFECTS*/].includes(d);
            const main = document.getElementById('main'), over = document.getElementById('over'), menu = document.getElementById('menu');
            const make = (tag, text, more) => { const e = document.createElement(tag); if (text) e.textContent = text; Object.assign(e, more || {}); return e; };
            const send = (method, path, body) => fetch(path, {method, body}).then(r => r.ok ? r.json() : Promise.reject(r.status));
            fetch('/api/recents', {method: 'POST', body: location.pathname});
            const showMenu = (at, items) => {
              at.innerHTML = ''; const box = make('div'); box.setAttribute('role', 'menu');
              items.forEach(([name, act]) => { const i = make('div', name, {tabIndex: 0, onclick: () => { at.innerHTML = ''; act(); }}); i.setAttribute('role', 'menuitem'); box.append(i); });
              at.append(box);
            };
            document.addEventListener('keydown', e => { if (e.key === 'Escape') document.querySelectorAll('[role=menu]').forEach(m => m.remove()); });
            const dialog = (title, label, button, act) => {
              over.innerHTML = '<div role="dialog" aria-modal="true" aria-label="' + title + '"><h2>' + title + '</h2><label>' + label + ' <input id="given"></label><label>Description <textarea></textarea></label><button id="off">Cancel</button><button id="ok" disabled>' + button + '</button><p id="said"></p></div>';
              const given = document.getElementById('given'), ok = document.getElementById('ok');
              given.oninput = () => ok.disabled = !given.value.trim();
              document.getElementById('off').onclick = () => over.innerHTML = '';
              ok.onclick = () => act(given.value).catch(() => document.getElementById('said').textContent = 'That did not work.');
            };
            const keep = kind => name => send('POST', '/api/' + kind, name).then(t => location.href = '/' + kind + '/' + t.id + '-own');
            const board = () => dialog('New board', 'Name', 'Create', keep('board'));
            const question = () => {
              main.innerHTML = '<h1>Pick your data</h1>'; const list = make('div'); list.setAttribute('role', 'listbox');
              ['Browse all', 'Orders', 'People'].forEach(n => { const o = make('div', n, {tabIndex: 0, onclick: () => {
                main.innerHTML = '<h1>Orders</h1>'; main.append(make('button', 'Visualize', {onclick: () => { main.append(make('button', 'Save', {onclick: () => dialog('Save question', 'Name', 'Save', keep('question'))})); }}));
              }}); o.setAttribute('role', 'option'); list.append(o); });
              main.append(list);
            };
            const invite = () => dialog('Invite somebody', 'Name', 'Create', name => send('POST', '/api/invite', name));
            const atOnce = () => send('POST', '/api/board', 'Untitled').then(t => {
              const i = make('input', '', {id: 'inline'}); i.setAttribute('aria-label', 'Name'); main.prepend(i); i.focus();
              i.onkeydown = e => { if (e.key === 'Enter') send('PUT', '/api/board/' + t.id, i.value).then(home); };
            });
            document.getElementById('new').onclick = () => has('MAKES_AT_ONCE') ? atOnce()
              : showMenu(menu, has('ONLY_INVITES') ? [['Invite a member', invite], ['Import', () => {}]] : [...(/*QUESTIONS*/ ? [['Question', question]] : []), ['Board', board], ['Import', () => {}], ['Invite a member', invite]]);
            const home = () => send('GET', '/api/all').then(all => {
              main.innerHTML = '<h1>All works</h1><ul></ul>';
              all.forEach(t => { const l = make('li'); l.append(make('a', t.name, {href: '/' + t.kind + '/' + t.id})); main.lastChild.append(l); });
            });
            const [, kind, slug] = location.pathname.split('/');
            const own = () => send('GET', '/api/' + kind + '/' + parseInt(slug)).then(t => {
              const at = '/api/' + kind + '/' + t.id; main.innerHTML = '';
              if (t.gone) { main.append(make('h1', t.name), make('p', 'This is in the trash.'), make('button', 'Restore')); return; }
              const field = () => {
                const i = make('input', '', {id: 'title', value: t.name}); i.setAttribute('aria-label', 'Name');
                const save = () => { if (i.value === t.name) return; if (!i.value.trim() && !has('TAKES_BLANKS')) { i.value = t.name; return; } t.name = i.value; send('PUT', at, i.value).catch(() => { document.getElementById('note').textContent = 'That name cannot be used.'; }); };
                i.onkeydown = e => { if (e.key === 'Enter') i.blur(); if (e.key === 'Escape') { if (!has('ESCAPE_SAVES')) i.value = t.name; i.blur(); } };
                if (has('SAVES_WHILE_TYPING')) i.oninput = save; i.onblur = save; return i;
              };
              const at2 = make('div', '', {id: 'more'}), h = make('h1', t.name), dots = make('button', '…');
              const trash = () => (has('TRASH_TAKES_ALL') ? send('DELETE', '/api/' + kind) : send('PUT', at + '/trash', '')).then(() => location.reload());
              const items = [['Duplicate', () => {}], ['Move to trash', () => {
                over.innerHTML = '<div role="dialog" aria-modal="true" aria-label="Sure?"><p>Move this to the trash?</p></div>';
                over.firstChild.append(make('button', 'Cancel', {onclick: () => over.innerHTML = ''}), make('button', 'Move to trash', {onclick: () => { over.innerHTML = ''; trash(); }}));
              }]];
              if (has('NAME_BEHIND_BUTTON')) items.unshift(['Rename', () => { h.replaceWith(field()); document.getElementById('title').focus(); }]);
              dots.onclick = () => showMenu(at2, items);
              main.append(has('NAME_BEHIND_BUTTON') ? h : field(), dots, at2, make('p', '', {id: 'note'}));
              const said = make('p', '', {id: 'said'});
              if (/*FIELDS*/) ['Website', 'Budget', 'Remark', 'Contact e-mail'].forEach(f => {
                const row = make('div'); row.style.cursor = 'pointer';
                const show = v => { t.fields[f] = v; row.innerHTML = ''; row.append(make('span', f), ' ', make('b', v || f)); };
                const keep = v => send('PUT', at + '/field', f + '=' + v);
                row.onclick = () => {
                  if (row.querySelector('input')) return;
                  const old = t.fields[f], i = make('input', '', {value: old, placeholder: f + ' value'});
                  row.innerHTML = ''; row.append(i); i.focus();
                  if (has('FIELDS_SAVE_WHILE_TYPING')) i.oninput = () => keep(i.value);
                  i.onkeydown = e => {
                    if (e.key === 'Escape') { if (has('FIELD_ESCAPE_SAVES') && f === 'Budget') { keep(i.value); show(i.value); } else show(old); }
                    if (e.key !== 'Enter') return;
                    if (f === 'Website' && !i.value.startsWith('http')) { if (!has('REFUSES_LINKS_SILENTLY')) said.textContent = 'That is no link.'; return; }
                    keep(i.value); show(i.value);
                  };
                };
                show(t.fields[f]); main.append(row);
              });
              main.append(make('div', 'Tell everybody', {style: 'cursor: pointer', onclick: () => send('POST', '/api/invite', '')}), said);
            }).catch(() => main.innerHTML = '<h1>Not found</h1>');
            slug ? own() : home();
            </script></body></html>
            """.trimIndent()
    }
}
