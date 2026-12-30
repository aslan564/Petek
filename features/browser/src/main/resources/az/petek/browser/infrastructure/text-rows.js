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

// Where a text stands in the page's lists: how many visible rows show it, how many of one list say the same but for
// their numbers, what view of the site this is, and whether the page shows only a part of a list. Reads only.
//
// A row is what a list keeps. Messages (role status/alert, aria-live, toasts), dialogs, headings and navigation are not:
// a text there says nothing about what was saved.
(text) => {
  const collapse = (value) => (value || '').replace(/\s+/g, ' ').trim().toLowerCase().replace(/i\u0307|ı/g, 'i');
  const withoutNumbers = (value) => value.replace(/\d+/g, '#').trim();
  const visible = (el) => {
    if (typeof el.checkVisibility === 'function' &&
        !el.checkVisibility({ checkVisibilityCSS: true, visibilityProperty: true })) return false;
    const box = el.getBoundingClientRect();
    return box.width > 0 && box.height > 0;
  };
  const wanted = collapse(text);
  const holds = (el) => collapse(el.innerText).includes(wanted);

  const MESSAGE = '[role="status"], [role="alert"], [role="dialog"], [role="alertdialog"], dialog, nav, ' +
    '[aria-live="polite"], [aria-live="assertive"], [class*="toast" i], [class*="snackbar" i]';
  const ROW = 'li, tr, article, [role="row"], [role="listitem"], [role="article"]';
  const NAMED = /(^|[-_\s])(item|row|card|entry)(?=$|[-_\s])/i;
  const named = (el) => NAMED.test(`${el.getAttribute('data-testid') || ''} ${el.getAttribute('class') || ''}`);
  const repeated = (el) => {
    const name = el.getAttribute('class');
    if (!name || !el.parentElement) return false;
    return Array.from(el.parentElement.children)
      .filter((other) => other.tagName === el.tagName && other.getAttribute('class') === name).length > 1;
  };
  const rowOf = (el) => {
    const plain = el.closest(ROW);
    if (plain) return plain;
    for (let at = el; at && at !== document.body; at = at.parentElement) if (named(at) || repeated(at)) return at;
    return null;
  };

  const rows = new Set();
  const links = new Set();
  // From the outside in, following only elements that show the text, down to the innermost ones.
  const visit = (el) => {
    const inner = Array.from(el.children).filter((child) => visible(child) && holds(child));
    if (inner.length > 0) return inner.forEach(visit);
    if (el.closest(MESSAGE)) return undefined;
    const row = rowOf(el);
    if (row) rows.add(row);
    const around = el.closest('a[href]');
    if (around) links.add(around.href);
    for (const link of row ? row.querySelectorAll('a[href]') : []) links.add(link.href);
    return undefined;
  };
  if (wanted && document.body && holds(document.body)) visit(document.body);

  let alike = 0;
  const lists = new Map();
  for (const row of rows) {
    const says = withoutNumbers(collapse(row.innerText));
    const list = lists.get(row.parentElement) || new Map();
    list.set(says, (list.get(says) || 0) + 1);
    lists.set(row.parentElement, list);
    alike = Math.max(alike, list.get(says));
  }

  const main = Array.from(document.querySelectorAll('h1')).filter(visible);
  const headings = main.length > 0 ? main : Array.from(document.querySelectorAll('h2')).filter(visible).slice(0, 1);
  const chosen = Array.from(document.querySelectorAll('[role="tab"][aria-selected="true"], [aria-current]:not([aria-current="false"])'))
    .filter(visible);
  const view = headings.concat(chosen).map((el) => withoutNumbers(collapse(el.innerText).split(wanted).join('')));
  if (Array.from(document.querySelectorAll('input[type="password"]')).some(visible)) view.push('(password)');

  const MORE = new RegExp('^(next( page)?|load more|show more|növbəti( səhifə)?|daha çox( göstər| yüklə)?|sonrakı( səhifə)?|irəli|' +
    'следующая( страница)?|далее|впер[её]д|(показать|загрузить) (ещ[её]|больше)|ещ[её]|больше|sonraki( sayfa)?|ileri|daha fazla( göster| yükle)?|›|»|>)$', 'i');
  const says = (value) => MORE.test(value.trim().replace(/İ/g, 'i'));
  const partial = Array.from(document.querySelectorAll('a, button, [role="button"]')).some((el) => visible(el) &&
    (el.getAttribute('rel') === 'next' || says(el.innerText || '') || says(el.getAttribute('aria-label') || '')));

  // A page that asked its server for nothing by script and keeps nothing in the browser has no place to keep a thing in.
  const ASKED = ['fetch', 'xmlhttprequest', 'beacon', 'eventsource'];
  const keeps = () => {
    try { if (localStorage.length > 0 || sessionStorage.length > 0 || document.cookie) return true; } catch (e) { return true; }
    return performance.getEntriesByType('resource').some((entry) => ASKED.includes(entry.initiatorType));
  };

  return { keeps: keeps(), rows: rows.size, alike, view: view.join(' | '), partial, links: Array.from(links).slice(0, 50) };
}
