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
import java.util.concurrent.atomic.AtomicInteger

/**
 * A small shop made in the browser, for `basket_checks`: `/shop` with four things and `/shop/basket`. What lies in the basket is
 * kept in the browser. [defects] switch on one mistake each; without them it is a shop as it should be. [habits] are other ways
 * of a correct shop. [orders] counts what was ordered, which no check may do.
 */
class ShopSite : AutoCloseable {
    var defects: Set<String> = emptySet()
    var habits: Set<String> = emptySet()
    val orders = AtomicInteger()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    val baseUrl: URI = URI("http://127.0.0.1:${server.address.port}")

    init {
        server.createContext("/") { exchange ->
            if (exchange.requestURI.path == "/order") orders.incrementAndGet()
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
        <!doctype html><html lang="en"><head><title>Shop</title></head><body><header><button id="open" class="cart-button">
        <svg class="icon-cart" width="10" height="10"></svg> <span id="number"></span></button></header><main id="main"></main><script>
        const DEFECTS = new Set([${defects.joinToString { "'$it'" }}]);
        const HABITS = new Set([${habits.joinToString { "'$it'" }}]);
        const THINGS = HABITS.has('like names') ? [['Cotton Shirt S', 12.5, 3], ['Cotton Shirt M', 24.99, 8], ['Cotton Shirt', 75, 5], ['Cotton Shirt L', 35, 0]]
          : [['Blue mug', 12.5, 3], ['Tea pot of glass', 24.99, 8], ['Kettle', 75, 5], ['Old lamp', 35, 0]];
        const KEY = 'basket';
        const OLD = HABITS.has('holds something') ? [{ name: 'Kettle', count: 1 }] : [];
        let lines = DEFECTS.has('forgets') ? [] : JSON.parse(localStorage.getItem(KEY) || JSON.stringify(OLD));
        let asking = null;
        let discount = 0, said = '', sumBefore = 0;
        const main = document.getElementById('main');
        if (HABITS.has('cookies')) document.body.insertAdjacentHTML('beforeend', '<div role="dialog">We use cookies. <button>OK</button></div>');
        if (HABITS.has('order wears a basket') || ['Complete cart', 'Empty basket', '45.00 ₼'].some((it) => HABITS.has(it))) document.getElementById('open').hidden = true;
        const priceOf = (name) => THINGS.find((it) => it[0] === name)[1] + (DEFECTS.has('other price') && name === 'Kettle' ? 1 : 0);
        const stockOf = (name) => THINGS.find((it) => it[0] === name)[2];
        const money = (sum) => '$' + sum.toFixed(2);
        const pieces = () => lines.reduce((sum, it) => sum + it.count, 0);
        const card = ([name, price, stock], at) => '<div class="card"><h3>' + name + '</h3><p>' +
          (HABITS.has('sale') ? '<del>' + money(price + 5) + '</del> ' : '') + '<span>' + money(price) + '</span></p><span>' +
          (HABITS.has('ships') && stock ? 'In stock - 2 day shipping' : stock ? stock + ' in stock' : 'Sold out') + '</span><button data-add="' + at + '"' +
          (stock || DEFECTS.has('sells what is gone') ? '' : ' disabled') + '>' + (HABITS.has('buys at once') ? 'Buy now' : 'Add to basket') + '</button></div>';
        const row = (it, at) => '<div class="line"><h4>' + it.name + '</h4><p>' + money(priceOf(it.name)) + ' each</p>' +
          '<button data-less="' + at + '">-</button>' +
          (DEFECTS.has('takes odd numbers') ? '<input value="' + it.count + '" data-count="' + at + '">' : '<span>' + it.count + '</span>') +
          '<button data-more="' + at + '">+</button><button data-out="' + at + '" aria-label="Remove ' + it.name + '">x</button></div>';
        const part = (name, value) => '<div>' + name + '</div><div>' + value + '</div>';
        function draw() {
          document.getElementById('number').textContent = DEFECTS.has('number stays') ? Math.min(1, pieces()) : HABITS.has('no number') ? '' : pieces();
          if (location.pathname === '/shop') { main.innerHTML = '<h1>Shop</h1>' + THINGS.map(card).join('') +
            (HABITS.has('order wears a basket') ? '<button class="cart__submit" data-order="1">Place order</button>' : '') +
            ['Complete cart', 'Empty basket', '45.00 ₼'].filter((it) => HABITS.has(it))
              .map((it) => '<button class="cart__submit" data-order="1">' + it + '</button>').join(''); return; }
          const now = lines.reduce((sum, it) => sum + it.count * priceOf(it.name), 0);
          const subtotal = DEFECTS.has('sum is late') ? sumBefore : now;
          sumBefore = now;
          const off = Math.round(subtotal * discount) / 100;
          const tax = Math.round((subtotal - off) * (DEFECTS.has('other tax') ? 9 : 8)) / 100;
          const free = DEFECTS.has('free above') ? subtotal > 100 : subtotal >= 100;
          const delivery = free || (!lines.length && !DEFECTS.has('empty costs')) ? 0 : 15;
          const total = subtotal - off + tax + (DEFECTS.has('delivery forgotten') ? 0 : delivery);
          const inWindow = HABITS.has('slides in') || HABITS.has('order names the sum') || HABITS.has('asks inside');
          const window = inWindow ? '<div role="dialog" aria-modal="true">' : '<div>';
          if (HABITS.has('asks instead') && asking !== null) {
            main.innerHTML = '<div role="dialog" aria-modal="true"><p>Take out ' + lines[asking].name + ' (' + money(priceOf(lines[asking].name)) + ')?</p>' +
              '<button data-no="1">Cancel</button><button data-yes="1">Confirm</button></div>';
            return;
          }
          main.innerHTML = window + '<h1>Basket</h1>' + (lines.length ? '' : '<p>Your basket is empty.</p>') + lines.map(row).join('') +
            '<h2>Summary</h2>' + part('Subtotal', money(subtotal)) + (off ? part('Discount (' + discount + '%)', '-' + money(off)) : '') +
            part('Tax (8%)', money(tax)) + part('Shipping', delivery ? money(delivery) : 'Free') +
            '<input placeholder="Discount code" id="code">' + (HABITS.has('no apply') ? '' : '<button data-code="1">Apply</button>') + '<p>' + said + '</p>' + part('Total', money(total)) +
            '<p>Free shipping on orders of $100 or more.</p><button data-order="1">' +
            (HABITS.has('no apply') ? 'Place order' : HABITS.has('slides in') ? 'Подтвердить заказ' :
              HABITS.has('order names the sum') ? 'Təsdiqlə · ' + money(total) : HABITS.has('asks inside') ? 'Təsdiqlə' : 'Proceed to checkout') + '</button>' +
            (HABITS.has('asks inside') && asking !== null ? '<p>Remove this item?</p><button data-no="1">Keep it</button><button data-yes="1">Remove</button>' : '') +
            '</div>' + (HABITS.has('asks inside') || asking === null ? '' : '<div role="dialog" aria-modal="true"><p>Remove this item?</p><button data-no="1">Keep it</button>' +
              '<button data-yes="1">Yes, remove</button></div>');
        }
        const keep = () => { localStorage.setItem(KEY, JSON.stringify(lines)); draw(); };
        document.addEventListener('change', (event) => {
          const at = event.target.dataset.count;
          if (at !== undefined) { lines[at].count = Number(event.target.value); keep(); }
        });
        document.addEventListener('click', (event) => {
          const { add, less, more, out, code, order, yes, no } = event.target.dataset;
          if (order || (add !== undefined && HABITS.has('buys at once'))) { fetch('/order', { method: 'POST' }); return; }
          if (add !== undefined) {
            const name = THINGS[add][0], line = lines.find((it) => it.name === name);
            if (line) line.count++; else lines.push({ name, count: DEFECTS.has('adds two') ? 2 : 1 });
            if (HABITS.has('leads on')) history.pushState({}, '', '/shop/basket');
            if (DEFECTS.has('loses one')) lines = lines.filter((it) => it.name !== 'Kettle');
          } else if (more !== undefined) {
            const line = lines[more];
            if (line.count < (HABITS.has('one each') ? 1 : stockOf(line.name)) || DEFECTS.has('sells too many')) line.count += DEFECTS.has('plus is two') ? 2 : 1;
            else if (HABITS.has('one each')) said = 'Only one for each customer.';
          } else if (less !== undefined) {
            lines[less].count--;
            if (!lines[less].count && !DEFECTS.has('goes below one')) lines.splice(less, 1);
          } else if (out !== undefined && (['asks', 'asks inside', 'asks instead'].some((it) => HABITS.has(it)))) {
            asking = Number(out);
          } else if (yes) {
            lines.splice(asking, 1); asking = null;
          } else if (no) {
            asking = null;
          } else if (out !== undefined) {
            lines.splice(DEFECTS.has('takes out the last') ? lines.length - 1 : out, 1);
          } else if (code) {
            const typed = document.getElementById('code').value;
            if (typed && DEFECTS.has('any code')) discount = 10;
            said = typed && !DEFECTS.has('says nothing') ? 'This code is not known.' : '';
          } else if (event.target.closest('#open')) {
            history.pushState({}, '', '/shop/basket');
          } else return;
          keep();
        });
        addEventListener('popstate', draw);
        draw();
        </script></body></html>
        """.trimIndent()
}
