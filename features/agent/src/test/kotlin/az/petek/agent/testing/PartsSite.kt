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

/**
 * A form in three parts made in the browser, for `form_parts`: `/join` (names, a town), `/join/account` (an address, a password)
 * and `/join/review`, or all of them at `/join` when it is [onOneAddress]. [defects] switch on one mistake each.
 */
class PartsSite : AutoCloseable {
    var defects: Set<String> = emptySet()

    /** Other ways of a correct form. */
    var habits: Set<String> = emptySet()
    var onOneAddress = false
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    val baseUrl: URI get() = URI("http://127.0.0.1:${server.address.port}")

    init {
        server.createContext("/") { exchange ->
            val bytes = page().toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    override fun close() = server.stop(0)

    private fun page() =
        """
        <!doctype html><html lang="en"><head><title>Join</title></head><body><button id="hub">Back to the start</button><main></main><script>
        const DEFECTS = new Set([${defects.joinToString { "'$it'" }}]);
        const HABITS = new Set([${habits.joinToString { "'$it'" }}]);
        const OWN = ${!onOneAddress};
        const PARTS = [[['first', 'First name'], ['last', 'Last name'], ['age', 'Age', 'number'], ...(HABITS.has('shows dates in words') ? [['day', 'Birthday', 'date'], ['phone', 'Phone', 'tel']] : [])], [['email', 'Email', 'email'], ['secret', 'Password', 'password']], []];
        const PATHS = ['/join', '/join/account', '/join/review'];
        const main = document.querySelector('main');
        const button = (id, text) => Object.assign(document.createElement('button'), { id, textContent: text });
        const BACK = button('back', 'Back'), NEXT = button('next', HABITS.has('pays') ? 'Continue to payment' : 'Next'), CREATE = button('create', 'Create account');
        let left = false, data = {}, at = OWN ? Math.max(0, PATHS.indexOf(location.pathname)) : 0;
        const go = (to) => { at = Math.min(to, 2); if (OWN) history.pushState({}, '', PATHS[at]); draw(); };
        function draw(said) {
          const field = ([name, label, type]) => '<label for="' + name + '">' + label + ' *</label><input id="' + name + '" type="' + (type || 'text') + '" value="' + (data[name] || '') + '">';
          const words = (name) => name === 'day' ? new Date(data.day).toDateString() : name === 'phone' ? data.phone.replace(/(\d{3})/g, '${'$'}1 ') : null;
          const shown = (name) => HABITS.has('ends with a button') ? '' : words(name) || DEFECTS.has('mixes names') && name === 'last' ? data.first : data[name] || '';
          main.innerHTML = '<h1>Part ' + (at + 1) + '</h1>' + PARTS[at].map(field).join('') + '<p>' + (said || '') + '</p>' +
            (at === 2 ? PARTS.flat().filter(([name]) => name !== 'secret' || DEFECTS.has('shows password')).map(([name, label]) => '<div>' + label + '</div><div>' + shown(name) + '</div>').join('') : '');
          // The button stays the same one in the same place, so a second quick press finds the next part's.
          if (HABITS.has('covers the way on') && left) main.insertAdjacentHTML('beforeend', '<div style="position:fixed;inset:0;z-index:9"></div>');
          main.firstChild.after(...[at < 2 ? NEXT : CREATE, at && !HABITS.has('has no way back') && BACK].filter(Boolean));
        }
        const read = () => PARTS[at].forEach(([name]) => { data[name] = document.getElementById(name).value; });
        document.addEventListener('click', (event) => {
          if (event.target.id === 'next' && event.detail > 1 && HABITS.has('leaves out a second press')) return;
          if (event.target.id === 'next' && HABITS.has('leaves out a second press')) { clearTimeout(waits); waits = setTimeout(onward, 300); return; }
          if (event.target.id === 'next') onward();
          if (event.target.id === 'back') {
            if (DEFECTS.has('forgets on back')) data = {};
            left = true;
            go(at - 1);
          }
        });
        let waits = 0;
        function onward() {
          {
            read();
            if (PARTS[at].some(([name]) => !data[name].trim()) && !DEFECTS.has('skips')) return draw('Please fill in every field.');
            if (at === 1 && !/^[^@]+@[^@]+$/.test(data.email) && !DEFECTS.has('skips')) return draw('This is no e-mail address.');
            if (at === 0 && Number(data.age) < 18 && !DEFECTS.has('skips')) return draw('You must be 18 or older.');
            go(at + 1);
          }
        }
        addEventListener('popstate', () => {
          at = Math.max(0, PATHS.indexOf(location.pathname));
          if (DEFECTS.has('forgets on browser back')) data = {};
          draw();
        });
        draw();
        </script></body></html>
        """.trimIndent()
}
