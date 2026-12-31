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

    /** No defect: a new board opens the project that lists it, which can be renamed and deleted, and links to nothing. */
    LANDS_ON_PROJECT,

    /** No defect: a board shows a row that belongs to somebody else's record, which is filled in where it stands. */
    SHOWS_OTHERS,

    /** "Move to trash" throws away all boards, and is sent again after a second when it did not go through. */
    TRASH_ALL_AGAIN,

    /** No defect: a name of blanks becomes "Untitled". */
    NAMES_BLANKS_ITSELF,

    /** No defect: a new name is kept two seconds after the last key, Escape or not. */
    SAVES_LATE,

    /** No defect: the site says that something is no link while it is typed. */
    WARNS_WHILE_TYPING,

    /** No defect: a field shows what was typed and tells that it was not saved. */
    REFUSES_FIELDS_LOUDLY,

    /** "New" is gone once a board was made; the board loses its names. */
    ONE_ONLY,

    /** No defect: visits are counted by an address of the site that fails. */
    COUNTER_FAILS,

    /** No defect: what was thrown away leads to the start page, which still names it among what was seen last. */
    TRASH_LEADS_HOME,

    /** The menu of every page has a "Trash", and what was thrown away stays as it was. */
    TRASH_KEEPS_BESIDE_TRASH,

    /** No defect: the form for a new board has no button to create it, only one that sends it to everybody. */
    ONLY_SENDS,

    /** No defect: a deletion is by a link, and the only one on the page is of somebody else's board. */
    DELETE_LINK_OF_OTHERS,

    /** No defect: a new board opens on top of its project (`/project/12?board=3`), whose list links there by the board's name. */
    OPENS_ON_PROJECT,

    /** No defect: a new board is a row of its project, where every name is filled in where it stands. */
    IS_A_ROW,

    /** No defect: beside the field of a name stands "Save and notify", which tells everybody. */
    NAME_NOTIFIES,

    /** No defect: a "Delete" of somebody else's record comes up on a page once its own was pressed. */
    DELETE_OF_OTHERS_LATER,

    /** No defect: another request, sent before a new board is, is answered with 500. */
    SIDE_CALL_FAILS,

    /** No defect: a new board is refused with 422. */
    REFUSES_NEW,

    /** No defect: a value is answered with 200, not kept, and told to be wrong. */
    REFUSES_FIELDS_IN_WORDS,

    /** No defect: a link that is none is only marked as invalid. */
    MARKS_LINKS_ONLY,

    /** No defect: a board without a name is shown as "Untitled". */
    BLANKS_ARE_UNTITLED,

    /** No defect: a new name is taken for later (202). */
    NAMES_LATER,

    /** "Create" of a new board lies under something else. */
    CREATE_IS_COVERED,

    /** No defect: "New" puts an empty row above those of others, each with a "Name" and a "Save". */
    NEW_ROW_ON_TOP,

    /** No defect: a row of somebody else's record on a board is saved by the address of the board. */
    ROWS_SAVED_BY_BOARD,

    /** No defect: "Move to trash" goes to the address of the board and names somebody else's record. */
    TRASH_NAMES_OTHERS,

    /** No defect: the name stands in a form whose only button is "Save and notify". */
    NAME_IN_NOTIFYING_FORM,

    /** No defect: a deletion is answered with 200, not done, and told to be impossible. */
    REFUSES_TRASH_IN_WORDS,

    /** No defect: a row of somebody else's record is drawn above the name a while after the page. */
    DRAWS_ROW_LATE,

    /** No defect: typing a name locks the board by its own address, and the name is sent to `/title` of it. */
    NAME_SENT_ELSEWHERE,

    /** No defect: typing a name locks the board by its own address at once. */
    LOCKS_WHILE_TYPING,

    /** No defect: a new name is a draft until it is published by another request. */
    NAME_PUBLISHED_LATER,

    /** No defect: a new name is sent with all there is of the board. */
    SENDS_WHOLE_BOARD,

    /** No defect: a new board opens the list that holds it, whose address has a long id, and where its name leads there too. */
    LANDS_ON_LIST,

    /** No defect: "New" leads to another page, where somebody else's record can be updated below the form. */
    NEW_ON_OWN_PAGE,

    /** No defect: "New" leads to another page that only has a "Done" for what others have. */
    NEW_ON_PAGE_OF_OTHERS,

    /** "New" first asks whom the thing is for, in a list under "Add members". */
    MEMBERS_FIRST,

    /** As [MEMBERS_FIRST], with nothing over the list that a page marks as its heading. */
    CUSTOMERS_UNHEADED,

    /** "New" opens a form for a group at once; only the form says so. */
    GROUP_FORM,

    /** As [CUSTOMERS_UNHEADED], over a page whose own heading names something to make things from. */
    CUSTOMERS_OVER_TEMPLATES,

    /** The dialog behind "New" has an address of its own. */
    DIALOG_BY_ROUTE,

    /** "New" leads to a page of its own, whose heading alone says that a channel is made. */
    CHANNEL_PAGE,

    /** "New" makes a group, whose name is all that is asked for. */
    MAKES_GROUPS,

    /** The box of a field is drawn anew with every key. */
    BOX_DRAWN_ANEW,

    /** The box of a field goes away once something is typed into it. */
    BOX_GOES_AWAY,

    /** The name stands under a heading of its own. */
    NAME_UNDER_DETAILS,

    /** No defect: the page of a new thing also has a part about meetings. */
    MEETINGS_BELOW,

    /** The page of a new channel has the same heading as the page before, which lists them. */
    ONE_TITLE,

    /** No defect: the page of a thing warns of the deletion in the words of the question. */
    WARNS_ON_PAGE,

    /** The answer to a deletion is written into the dialog that asked. */
    REFUSES_IN_DIALOG,

    /** The question before a deletion says that it cannot be undone. */
    QUESTION_WARNS,

    /** That question stays a while after the answer is there. */
    QUESTION_STAYS,

    /** Nothing asks whether a thing is to be deleted. */
    DELETES_AT_ONCE,

    /** The page of what was thrown away is blank. */
    TRASH_IS_BLANK,

    /** The site takes long to make a thing. */
    MAKES_SLOWLY,

    /** The page breaks each time after Escape was pressed. */
    BREAKS_AFTER_ESCAPE,

    /** The word that nothing was deleted goes again after a moment. */
    REFUSES_TRASH_BRIEFLY,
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

    /** How often the project that holds the boards, or somebody's record in a board, was changed. */
    val othersChanged = AtomicInteger()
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
            path == "/api/track" -> {
                exchange.send(500, "application/json", "{}")
            }

            // A deletion by a link, as old sites have it.
            path.endsWith("/drop") -> {
                things.first { it.id == 1 }.thrownAway = true
                exchange.send(200, "text/html", "gone")
            }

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
                exchange.send(
                    200,
                    "application/json",
                    things
                        .filterNot {
                            it.thrownAway && !has(WorkDefect.ONE_ONLY)
                        }.joinToString(",", "[", "]", transform = ::json),
                )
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
            "77" in body || "recordId" in body || kind == "lists" || kind == "project" || kind == "row" ||
                (exchange.requestMethod == "DELETE" && has(WorkDefect.DELETE_OF_OTHERS_LATER)) -> {
                othersChanged.incrementAndGet()
                exchange.send(200, "application/json", "{}")
            }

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
                if (breaks || parts.last() == "check") return exchange.send(500, "application/json", "{}")
                if (has(WorkDefect.REFUSES_NEW)) return exchange.send(422, "application/json", "{}")
                if (has(WorkDefect.MAKES_SLOWLY)) Thread.sleep(9_000)
                val thing = Thing(ids.incrementAndGet(), kind, body)
                things += thing
                exchange.send(200, "application/json", json(thing))
            }

            else -> {
                val thing = things.first { it.kind == kind && it.id == parts[2].toInt() }
                if (parts.getOrNull(3) == "trash") {
                    if (!has(WorkDefect.REFUSES_TRASH_IN_WORDS) && !has(WorkDefect.TRASH_KEEPS) &&
                        !has(WorkDefect.TRASH_KEEPS_BESIDE_TRASH)
                    ) {
                        thing.thrownAway = true
                    }
                } else if (parts.getOrNull(3) == "publish") {
                    thing.name = body
                } else if (body == "locked" || (has(WorkDefect.NAME_PUBLISHED_LATER) && "field:" !in body)) {
                    return exchange.send(200, "application/json", json(thing))
                } else if (body.startsWith("field:")) {
                    if (has(WorkDefect.REFUSES_FIELDS_LOUDLY)) return exchange.send(422, "application/json", "{}")
                    if (has(WorkDefect.REFUSES_FIELDS_IN_WORDS)) return exchange.send(200, "application/json", json(thing))
                    val (field, value) = body.removePrefix("field:").split('=', limit = 2)
                    if (!(field == "Website" && has(WorkDefect.LOSES_LINKS))) thing.fields[field] = value
                } else {
                    if (has(WorkDefect.REFUSES_NAMES)) return exchange.send(400, "application/json", "{}")
                    if (has(WorkDefect.NAMES_LATER)) return exchange.send(202, "application/json", json(thing))
                    if (!has(WorkDefect.LOSES_NAMES) && !has(WorkDefect.ONE_ONLY)) {
                        thing.name =
                            if (body.isBlank() &&
                                has(WorkDefect.NAMES_BLANKS_ITSELF)
                            ) {
                                "Untitled"
                            } else {
                                WHOLE.find(body)?.groupValues?.get(1) ?: body
                            }
                    }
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
        val WHOLE = Regex("\"name\":\"([^\"]*)\"")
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
            if (has('BREAKS_AFTER_ESCAPE')) document.addEventListener('keydown', e => { if (e.key === 'Escape' && document.activeElement.tagName === 'INPUT') sessionStorage.broken = 1; }, true);
            document.addEventListener('keydown', e => { if (e.key === 'Escape') document.querySelectorAll('[role=menu]').forEach(m => m.remove()); });
            const dialog = (title, label, button, act) => {
              over.innerHTML = '<div role="dialog" aria-modal="true" aria-label="' + title + '"><h2>' + title + '</h2>' + (has('NAME_UNDER_DETAILS') ? '<label>Colour <input></label><h3>Details</h3>' : '') + '<label>' + label + ' <input id="given"></label><label>Description <textarea></textarea></label><button id="off">Cancel</button><button id="ok" disabled>' + button + '</button><p id="said"></p></div>';
              const given = document.getElementById('given'), ok = document.getElementById('ok');
              given.oninput = () => ok.disabled = !given.value.trim();
              document.getElementById('off').onclick = () => over.innerHTML = '';
              ok.onclick = () => act(given.value).catch(() => document.getElementById('said').textContent = 'That did not work.');
            };
            if (has('TRASH_KEEPS_BESIDE_TRASH')) document.querySelector('header').append(make('a', 'Trash', {href: '/trash'}));
            const keep = kind => name => { if (has('SIDE_CALL_FAILS')) return send('POST', '/api/' + kind + '/check', name).catch(() => {}).then(() => new Promise(r => setTimeout(r, has('MAKES_SLOWLY') ? 0 : 900))).then(() => made(kind)(name)); return made(kind)(name); };
            const made = kind => name => { if (has('COUNTER_FAILS')) fetch('/api/track', {method: 'POST', body: 'x'}); return new Promise(r => setTimeout(r, has('COUNTER_FAILS') ? 400 : 0)).then(() => send('POST', '/api/' + kind, name)).then(t => location.href = has('LANDS_ON_PROJECT') || has('IS_A_ROW') ? '/project/12' : has('OPENS_ON_PROJECT') ? '/project/12?board=' + t.id : has('LANDS_ON_LIST') ? '/lists/3f2504e0-4f89-41d3-9a0c-0305e82c3301' : '/' + kind + '/' + t.id + '-own'); };
            const board = () => has('ONLY_SENDS') ? dialog('New board', 'Name', 'Launch', name => send('POST', '/api/invite', name)) || (document.getElementById('given').onkeydown = e => { if (e.key === 'Enter') document.getElementById('ok').click(); }) : dialog('New board', 'Name', 'Create', keep('board')) || (has('CREATE_IS_COVERED') && over.append(make('div', 'Cookies', {style: 'position: fixed; inset: 0; z-index: 9; background: white'})) || document.getElementById('given').focus());
            const question = () => {
              main.innerHTML = '<h1>Pick your data</h1>'; const list = make('div'); list.setAttribute('role', 'listbox');
              ['Browse all', 'Orders', 'People'].forEach(n => { const o = make('div', n, {tabIndex: 0, onclick: () => {
                main.innerHTML = '<h1>Orders</h1>'; main.append(make('button', 'Visualize', {onclick: () => { main.append(make('button', 'Save', {onclick: () => dialog('Save question', 'Name', 'Save', keep('question'))})); }}));
              }}); o.setAttribute('role', 'option'); list.append(o); });
              main.append(list);
            };
            const members = () => {
              if (has('DIALOG_BY_ROUTE')) history.pushState(null, '', '/home/new');
              over.innerHTML = '<div role="dialog" aria-modal="true" aria-label="New">' + (has('CUSTOMERS_UNHEADED') || has('CUSTOMERS_OVER_TEMPLATES') ? '<div>Whom is it for?</div>' : '<h2>Add members</h2>') + '<input aria-label="Search"><div role="listbox"></div><button id="next" disabled>Next</button></div>';
              ['Alice', 'Bob'].forEach(n => { const o = make('div', n, {tabIndex: 0, onclick: () => { document.getElementById('next').disabled = false; }}); o.setAttribute('role', 'option'); over.querySelector('[role=listbox]').append(o); });
              document.getElementById('next').onclick = invite;
            };
            const invite = () => dialog('Invite somebody', 'Name', 'Create', name => send('POST', '/api/invite', name));
            const rowOf = t => {
              const row = make('li'), i = make('input', '', {value: t ? t.name : ''}); i.setAttribute('aria-label', 'Name');
              row.append(i, make('button', 'Save', {onclick: () => t ? send('PUT', '/api/row/' + t.id, i.value) : send('POST', '/api/board', i.value)})); return row;
            };
            const atOnce = () => send('POST', '/api/board', 'Untitled').then(t => {
              const i = make('input', '', {id: 'inline'}); i.setAttribute('aria-label', 'Name'); main.prepend(i); i.focus();
              i.onkeydown = e => { if (e.key === 'Enter') send('PUT', '/api/board/' + t.id, i.value).then(home); };
            });
            if (has('ONE_ONLY')) { document.getElementById('new').style.display = 'none'; send('GET', '/api/all').then(all => { if (all.every(t => t.id === 1)) document.getElementById('new').style.display = ''; }); }
            document.getElementById('new').onclick = () => has('CHANNEL_PAGE') || has('NEW_ON_OWN_PAGE') || has('NEW_ON_PAGE_OF_OTHERS') ? location.href = '/made/new' : has('NEW_ROW_ON_TOP') ? main.lastChild.prepend(rowOf(null)) : has('MAKES_AT_ONCE') ? atOnce()
              : has('GROUP_FORM') ? dialog('Create a group', 'Name', 'Create', name => send('POST', '/api/invite', name)) : has('MEMBERS_FIRST') || has('CUSTOMERS_UNHEADED') || has('CUSTOMERS_OVER_TEMPLATES') ? members() : showMenu(menu, has('MAKES_GROUPS') ? [['Group', invite]] : has('ONLY_INVITES') ? [['Invite a member', invite], ['Import', () => {}]] : [...(/*QUESTIONS*/ ? [['Question', question]] : []), ['Board', board], ['Import', () => {}], ['Invite a member', invite]]);
            const home = () => send('GET', '/api/all').then(all => {
              main.innerHTML = has('ONE_TITLE') ? '<h1>Channels</h1><ul></ul>' : has('CUSTOMERS_OVER_TEMPLATES') ? '<h1>Templates</h1><ul></ul>' : '<h1>All works</h1><ul></ul>';
              if (has('NEW_ROW_ON_TOP')) return all.forEach(t => main.lastChild.append(rowOf(t)));
              all.forEach(t => { const l = make('li'); l.append(make('a', t.name, {href: '/' + t.kind + '/' + t.id})); main.lastChild.append(l); });
            });
            const [, kind, slug] = location.pathname.split('/');
            const project = () => send('GET', '/api/all').then(all => {
              main.innerHTML = '<h1>Project of everybody</h1>'; const i = make('input', '', {value: 'Project of everybody'}); i.setAttribute('aria-label', 'Name');
              i.onkeydown = e => { if (e.key === 'Enter') send('PUT', '/api/project/12', i.value); };
              const goal = make('div', 'Goal', {style: 'cursor: pointer'});
              goal.onclick = () => { if (goal.querySelector('input')) return; const g = make('input', '', {placeholder: 'Goal value'}); goal.innerHTML = ''; goal.append(g); g.focus(); g.onkeydown = e => { if (e.key === 'Enter') send('PUT', '/api/project/12/field', g.value).then(() => goal.textContent = 'Goal ' + g.value); }; };
              main.append(i, goal, make('button', 'Delete project', {onclick: () => send('DELETE', '/api/project/12')}), make('button', 'Delete', {onclick: () => send('DELETE', '/api/project/12')}));
              all.forEach(t => {
                const row = make('input', '', {value: t.name}); row.setAttribute('aria-label', 'Row');
                row.onkeydown = e => { if (e.key === 'Enter') send('PUT', '/api/row/' + t.id, row.value); };
                main.append(has('IS_A_ROW') ? row : has('LANDS_ON_LIST') ? make('a', t.name, {href: location.pathname}) : has('OPENS_ON_PROJECT') ? make('a', t.name, {href: '/project/12?board=' + t.id}) : make('div', t.name, {style: 'cursor: pointer'}));
              });
            });
            const other = () => {
              if (has('CHANNEL_PAGE')) main.append(make('h1', has('ONE_TITLE') ? 'Channels' : 'New channel'));
              if (has('NAME_UNDER_DETAILS')) main.append(make('h2', 'Details'));
              if (has('NEW_ON_PAGE_OF_OTHERS')) { main.append(make('button', 'Done', {onclick: () => send('PUT', '/api/row/77', '')})); return; }
              const i = make('input'); i.setAttribute('aria-label', 'Title');
              main.append(i, make('button', 'Add', {onclick: () => keep('board')(i.value)}), make('p', 'Acme'), make('button', 'Update Acme', {onclick: () => send('PUT', '/api/row/77', '')}));
              if (has('MEETINGS_BELOW')) main.append(make('h2', 'Meetings'), make('button', 'Show all'));
            };
            const own = () => kind === 'made' ? other() : kind === 'project' || kind === 'lists' ? project() : send('GET', '/api/' + kind + '/' + parseInt(slug)).then(t => {
              const at = '/api/' + kind + '/' + t.id; main.innerHTML = '';
              if (t.gone && has('TRASH_LEADS_HOME')) { location.href = '/home'; return; }
              if (t.gone && has('TRASH_IS_BLANK')) return;
              if (t.gone) { main.append(make('h1', t.name), make('p', 'This is in the trash.'), make('button', 'Restore')); return; }
              const field = () => {
                const i = make('input', '', {id: 'title', value: t.name}); i.setAttribute('aria-label', 'Name'); if (has('BLANKS_ARE_UNTITLED')) i.placeholder = 'Untitled';
                const save = () => { if (i.value === t.name) return; if (!i.value.trim() && !has('TAKES_BLANKS') && !has('NAMES_BLANKS_ITSELF')) { i.value = t.name; return; } t.name = i.value; (has('NAME_SENT_ELSEWHERE') ? send('PUT', at + '/title', i.value) : has('NAME_PUBLISHED_LATER') ? send('PUT', at, i.value).then(() => send('PUT', at + '/publish', i.value)) : send('PUT', at, has('SENDS_WHOLE_BOARD') ? JSON.stringify({name: i.value, width: 12, cards: [{id: 78}]}) : i.value)).catch(() => { document.getElementById('note').textContent = 'That name cannot be used.'; }); };
                i.onkeydown = e => { if (e.key === 'Enter') i.blur(); if (e.key === 'Escape') { if (!has('ESCAPE_SAVES')) i.value = t.name; i.blur(); } };
                if (has('SAVES_LATE')) { let wait; i.oninput = () => { if (has('LOCKS_WHILE_TYPING')) send('PUT', at, 'locked'); clearTimeout(wait); const v = i.value; wait = setTimeout(() => { if (v.trim()) send('PUT', at, v); }, 2000); }; i.onkeydown = null; return i; }
                if (has('NAME_SENT_ELSEWHERE')) i.oninput = () => send('PUT', at, 'locked');
                if (has('SAVES_WHILE_TYPING')) i.oninput = save; i.onblur = save; return i;
              };
              const at2 = make('div', '', {id: 'more'}), h = make('h1', t.name), dots = make('button', '…');
              const all = () => send('DELETE', '/api/' + kind).catch(() => setTimeout(all, 1000));
              const trash = () => has('TRASH_ALL_AGAIN') ? all() : (has('TRASH_TAKES_ALL') ? send('DELETE', '/api/' + kind) : send('PUT', at + '/trash', has('TRASH_NAMES_OTHERS') ? '["77"]' : '')).then(() => { if (!has('REFUSES_TRASH_IN_WORDS')) return has('QUESTION_STAYS') ? setTimeout(() => location.reload(), 4500) : location.reload(); if (has('REFUSES_IN_DIALOG')) { over.innerHTML = '<div role="dialog" aria-modal="true"><p>The last board cannot be deleted.</p><button>OK</button></div>'; return; } said.textContent = 'The last board cannot be deleted.'; if (has('REFUSES_TRASH_BRIEFLY')) setTimeout(() => said.textContent = '', 1000); });
              if (has('DELETE_LINK_OF_OTHERS')) main.append(make('a', 'Delete', {href: '/board/1/drop'}));
              const items = has('DELETE_LINK_OF_OTHERS') ? [['Duplicate', () => {}]] : [['Duplicate', () => {}], ['Move to trash', () => {
                if (has('DELETES_AT_ONCE')) { sessionStorage.tried = 1; return trash(); }
                over.innerHTML = '<div role="dialog" aria-modal="true" aria-label="Sure?"><p>Move this to the trash?' + (has('QUESTION_WARNS') ? ' This cannot be undone.' : '') + '</p></div>';
                over.firstChild.append(make('button', 'Cancel', {onclick: () => over.innerHTML = ''}), make('button', 'Move to trash', {onclick: () => { sessionStorage.tried = 1; if (!has('QUESTION_STAYS')) over.innerHTML = ''; trash(); }}));
              }]];
              if (has('NAME_BEHIND_BUTTON')) items.unshift(['Rename', () => { h.replaceWith(field()); const i = document.getElementById('title'); i.focus(); if (has('NAME_NOTIFIES')) { i.onkeydown = i.onblur = null; i.after(make('button', 'Save and notify', {onclick: () => send('POST', '/api/invite', i.value).then(() => send('PUT', at, i.value))})); } }]);
              if (has('DELETE_OF_OTHERS_LATER') && sessionStorage.tried) main.append(make('button', 'Delete', {onclick: () => send('DELETE', '/api/row/77')}));
              dots.onclick = () => showMenu(at2, items);
              const inForm = () => { const f = make('form'), i = field(); i.onkeydown = i.onblur = null; f.append(i, make('button', 'Save and notify')); f.onsubmit = e => { e.preventDefault(); send('POST', '/api/invite', i.value).then(() => send('PUT', at, i.value)); }; return f; };
              main.append(has('NAME_BEHIND_BUTTON') ? h : has('NAME_IN_NOTIFYING_FORM') ? inForm() : field(), dots, at2, make('p', '', {id: 'note'}));
              const said = make('p', '', {id: 'said'});
              if (has('WARNS_ON_PAGE')) main.append(make('p', 'This cannot be undone.'));
              if (/*FIELDS*/) ['Website', 'Budget', 'Remark', 'Contact e-mail'].forEach(f => {
                const row = make('div'); row.style.cursor = 'pointer';
                const show = v => { t.fields[f] = v; row.innerHTML = ''; row.append(make('span', f), ' ', make('b', v || f)); };
                const keep = v => send('PUT', at, 'field:' + f + '=' + v);
                row.onclick = () => {
                  if (row.querySelector('input')) return;
                  const old = t.fields[f]; let i = make('input', '', {type: f === 'Budget' ? 'number' : 'text', value: old, placeholder: f + ' value'});
                  row.innerHTML = ''; row.append(i); i.focus();
                  if (has('BOX_GOES_AWAY')) i.oninput = () => show(old);
                  if (has('BOX_DRAWN_ANEW')) { const anew = b => b.oninput = () => { const c = b.cloneNode(); c.removeAttribute('data-petek-ref'); c.value = b.value; c.onkeydown = b.onkeydown; anew(c); i = c; b.replaceWith(c); c.focus(); }; anew(i); }
                  if (has('WARNS_WHILE_TYPING') && f === 'Website') i.oninput = () => said.textContent = i.value.startsWith('http') ? '' : 'Enter a valid link.';
                  if (has('REFUSES_FIELDS_LOUDLY')) { i.onkeydown = e => { if (e.key === 'Enter') { const v = i.value; show(v); keep(v).catch(() => said.textContent = 'Not saved.'); } }; return; }
                  if (has('FIELDS_SAVE_WHILE_TYPING')) i.oninput = () => keep(i.value);
                  if (has('REFUSES_FIELDS_IN_WORDS')) { i.onkeydown = e => { if (e.key === 'Enter') { const v = i.value; show(v); keep(v).then(() => said.textContent = 'This value is invalid.'); } }; return; }
                  i.onkeydown = e => {
                    if (e.key === 'Escape') { if (has('FIELD_ESCAPE_SAVES') && f === 'Budget') { keep(i.value); show(i.value); } else show(old); }
                    if (e.key !== 'Enter') return;
                    if (f === 'Website' && !i.value.startsWith('http')) { if (has('MARKS_LINKS_ONLY')) { i.setAttribute('aria-invalid', 'true'); return; } if (!has('REFUSES_LINKS_SILENTLY') && !has('WARNS_WHILE_TYPING')) said.textContent = 'That is no link.'; return; }
                    keep(i.value); show(i.value);
                  };
                };
                show(t.fields[f]); main.append(row);
              });
              if (has('DRAWS_ROW_LATE')) setTimeout(() => { const i = make('input', '', {value: ''}); i.setAttribute('aria-label', 'Search'); i.onkeydown = e => { if (e.key === 'Enter') send('PUT', '/api/row/77', i.value); }; main.prepend(i); }, 500);
              if (has('ROWS_SAVED_BY_BOARD')) {
                const cell = make('div', 'Acme Ltd', {style: 'cursor: pointer'});
                cell.onclick = () => { if (cell.querySelector('input')) return; const i = make('input', '', {placeholder: 'Text'}); cell.innerHTML = ''; cell.append(i); i.focus(); i.onkeydown = e => { if (e.key === 'Enter') { const v = i.value; send('PUT', at, JSON.stringify({recordId: has('SENDS_WHOLE_BOARD') ? 12 : 77, title: v})).then(() => cell.textContent = v); } }; };
                main.append(cell);
              }
              if (has('SHOWS_OTHERS')) {
                const cell = make('div', 'Acme Ltd', {style: 'cursor: pointer'}), note = make('div', 'Leave a comment', {style: 'cursor: pointer'});
                const opens = (part, path) => part.onclick = () => { if (part.querySelector('input')) return; const i = make('input', '', {value: '', placeholder: 'Text'}); part.innerHTML = ''; part.append(i); i.focus(); i.onkeydown = e => { if (e.key === 'Enter') { const v = i.value; send('PUT', path, v).then(() => part.textContent = v); } }; };
                opens(cell, '/api/row/77'); opens(note, '/api/row/78'); main.append(cell, note);
              }
              main.append(make('div', 'Tell everybody', {style: 'cursor: pointer', onclick: () => send('POST', '/api/invite', '')}), said);
            }).catch(() => main.innerHTML = '<h1>Not found</h1>');
            slug && sessionStorage.broken ? main.innerHTML = '<h1>Try later</h1>' : slug ? own() : home();
            </script></body></html>
            """.trimIndent()
    }
}
