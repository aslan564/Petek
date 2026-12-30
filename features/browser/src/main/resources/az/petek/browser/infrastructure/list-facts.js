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

// The main list of the page (a table, or rows of one kind) with what stands around it: the column headings that sort, the
// filters, the search, the paging and the sentences with numbers. `wanted` (null, `{selector}` or the `mark` of an earlier
// reading) names the list to read again: a filtered list may hold one row or none and is still the same list. Reads only.
(named) => {
  const wanted = named ? (named.startsWith("{") ? JSON.parse(named) : { selector: named }) : null;
  const clean = (value) => (value || '').replace(/[ \t\u00a0\u202f]+/g, ' ').replace(/ ?\n\s*/g, '\n').trim();
  const flat = (value) => clean(value).replace(/\n/g, ' ');
  // A grid drawn on a canvas keeps its rows as a table inside the canvas, which nothing draws but which says what is seen.
  const drawn = (el) => { const canvas = el.closest('canvas'); return canvas && canvas !== el ? canvas : null; };
  const visible = (el) => {
    if (drawn(el)) return visible(drawn(el));
    if (typeof el.checkVisibility === 'function' &&
        !el.checkVisibility({ checkVisibilityCSS: true, visibilityProperty: true })) return false;
    const box = el.getBoundingClientRect();
    return box.width > 0 && box.height > 0;
  };
  const only = (selector) => {
    try { return document.querySelectorAll(selector).length === 1; } catch (e) { return false; }
  };
  // Ids a program makes up anew whenever the page is drawn; the same pattern as Selectors.kt's.
  const MADE_UP = new RegExp('^mantine-[a-z0-9]{6,}|^(?:mui|ember)-?[0-9]+$|[:«]r[0-9a-z]*[:»]|(?:^|-)_r_[0-9a-z]+_|[0-9a-f]{8}-[0-9a-f]{4}-|' +
    '(?:^|[-_])(?=[a-z0-9]*[a-z][0-9]+[a-z]+[0-9])[a-z0-9]{8,}(?:$|[-_])');
  const lasting = (el) => el.id && !MADE_UP.test(el.id) && only(`#${CSS.escape(el.id)}`);
  const selectorOf = (el) => {
    const testId = el.getAttribute('data-testid');
    if (testId && only(`[data-testid="${CSS.escape(testId)}"]`)) return `[data-testid="${CSS.escape(testId)}"]`;
    if (lasting(el)) return `#${CSS.escape(el.id)}`;
    const steps = [];
    for (let at = el; at && at !== document.documentElement; at = at.parentElement) {
      if (at !== el && lasting(at)) {
        steps.unshift(`#${CSS.escape(at.id)}`);
        break;
      }
      const place = Array.from(at.parentElement.children).filter((other) => other.tagName === at.tagName).indexOf(at) + 1;
      steps.unshift(`${at.tagName.toLowerCase()}:nth-of-type(${place})`);
    }
    return steps.join(' > ');
  };
  const classesOf = (el) => Array.from(el.classList);
  const ARROWS = /[▲▼△▽↑↓⇅↕⇵⬆⬇⌃⌄˄˅]/g;

  // --- the list ---
  const TABLE = 'table, [role="grid"], [role="table"], [role="treegrid"]';
  const AROUND = 'nav, footer, [role="navigation"], [role="tablist"], [role="menu"], [role="listbox"], [role="toolbar"], ' +
    '[role="radiogroup"], dialog, [role="dialog"], select, fieldset, [class*="breadcrumb" i], [class*="paginat" i]';
  const siteHeader = (el) => {
    const head = el.closest('header, [role="banner"]');
    return !!head && !head.closest('main, article, section');
  };
  const linksOf = (row) => (row.matches('a[href]') ? [row] : []).concat(Array.from(row.querySelectorAll('a[href]')))
    .filter((a) => /^https?:$/.test(a.protocol) && a.host === location.host);
  const typed = (row) => row.querySelector('textarea, input:not([type="checkbox"]):not([type="radio"]):not([type="hidden"]):not([type="button"]):not([type="submit"])');

  const cellsOf = (row) => Array.from(row.querySelectorAll('td, th, [role="cell"], [role="gridcell"], [role="rowheader"]'))
    .filter((cell) => cell.closest('tr, [role="row"]') === row);
  const headRowOf = (table) => {
    const heads = Array.from(table.querySelectorAll('tr, [role="row"]')).filter((row) => row.closest(TABLE) === table && visible(row) &&
      row.querySelector('th, [role="columnheader"]') && !row.querySelector('td, [role="cell"], [role="gridcell"]'));
    return heads.length > 0 ? heads[heads.length - 1] : null;
  };
  const headsOf = (table) => {
    const row = headRowOf(table);
    return row ? Array.from(row.querySelectorAll('th, [role="columnheader"]')) : [];
  };
  const headText = (th) => flat(th.innerText || th.getAttribute('aria-label')).replace(ARROWS, '').trim();
  const tableRows = (table) => {
    const head = headRowOf(table);
    return Array.from(table.querySelectorAll('tr, [role="row"]')).filter((row) => row !== head && row.closest(TABLE) === table &&
      !row.closest('thead, tfoot') && visible(row) && cellsOf(row).length > 0);
  };
  const spans = (row) => cellsOf(row).length === 1 && (cellsOf(row)[0].colSpan > 1 || row.hasAttribute('aria-colspan'));

  const itemRows = (parent, tag, classes) => Array.from(parent.children)
    .filter((el) => el.tagName === tag && classes.every((name) => el.classList.contains(name)) && visible(el));
  const area = (els) => els.length > 0 && drawn(els[0]) ? area([drawn(els[0])]) : els.reduce((sum, el) => { const box = el.getBoundingClientRect(); return sum + box.width * box.height; }, 0);

  const candidates = () => {
    const found = [];
    // Links to other views of this page say that a list stands here, even while it holds one thing only.
    const asked = Array.from(document.querySelectorAll('a[href]')).some((a) => a.pathname === location.pathname && a.host === location.host &&
      Array.from(new URLSearchParams(a.search).keys()).some((key) => /^(sort|order)/i.test(key)));
    const searched = Array.from(document.querySelectorAll('input[type="search"], [role="searchbox"]')).some((el) => visible(el) && !siteHeader(el));
    for (const table of Array.from(document.querySelectorAll(TABLE)).slice(0, 60)) {
      if (!visible(table) || table.querySelector(TABLE) || table.closest('dialog, [role="dialog"], form')?.method === 'post') continue;
      const rows = tableRows(table).filter((row) => !spans(row));
      const parts = rows.length > 0 ? cellsOf(rows[0]).length : 0;
      if (rows.length < ((headsOf(table).length > 1 && asked) || (parts > 1 && searched) ? 1 : 2) || rows.filter(typed).length > rows.length / 2) continue;
      // Rows of one cell are a list when each names a thing of its own; a table made for the layout does not.
      if (parts < 2 && !(headsOf(table).length === 0 && rows.every((row) => linksOf(row).length > 0))) continue;
      const heads = headsOf(table).length;
      found.push({ kind: 'table', el: table, rows, tag: '', classes: [], score: rows.length * Math.sqrt(area(rows)) * (heads > 1 ? 3 : 1) });
    }
    const alone = (el) => asked && flat(el.innerText) !== '' && el.querySelectorAll('a[href], button').length > 1;
    const parents = new Set();
    for (const el of Array.from(document.querySelectorAll('li, article, a, div, section, [role="listitem"]')).slice(0, 6000)) {
      if (el.parentElement && (el.parentElement.children.length > 1 || (el.matches('li, article') && alone(el)))) parents.add(el.parentElement);
    }
    for (const parent of parents) {
      if (parent.closest(AROUND) || parent.closest(TABLE) || siteHeader(parent) || !visible(parent)) continue;
      const tags = new Map();
      for (const child of parent.children) if (visible(child)) tags.set(child.tagName, (tags.get(child.tagName) || []).concat(child));
      for (const [tag, all] of tags) {
        if (!['LI', 'ARTICLE', 'A', 'DIV', 'SECTION'].includes(tag)) continue;
        // The parts of one card are no rows.
        if (tag === 'DIV' && parent.closest('li, article')) continue;
        // The class most of them share tells the rows from a heading or a gap of the same tag.
        const counts = new Map();
        all.forEach((el) => classesOf(el).forEach((name) => counts.set(name, (counts.get(name) || 0) + 1)));
        const own = ['LI', 'ARTICLE'].includes(tag) || all.every((el) => el.getAttribute('role') === 'listitem');
        const most = Array.from(counts.entries()).filter(([, count]) => count >= Math.max(2, all.length * 0.6));
        const rows = most.length > 0 ? all.filter((el) => most.every(([name]) => el.classList.contains(name))) : all;
        if ((!own && most.length === 0) || rows.length < (own ? (all.length === 1 && alone(all[0]) ? 1 : 2) : 3)) continue;
        const says = rows.map((row) => flat(row.innerText));
        if (says.some((text) => text.length < 3 || text.length > 2000)) continue;
        // Choices and links to other views of this very page are filters and paging, not a list of things.
        if (rows.every((row) => row.querySelector('input[type="checkbox"], input[type="radio"]') && row.innerText.length < 60 && linksOf(row).length === 0)) continue;
        const links = rows.map(linksOf);
        // Tabs drawn as links: one of them is this very page.
        if (tag === 'A' && rows.some((row) => row.pathname === location.pathname && !row.search)) continue;
        if (links.every((all) => all.length > 0 && all.every((a) => a.pathname === location.pathname))) continue;
        if (rows.some((row) => row.querySelector(TABLE)) || rows.filter(typed).length > rows.length / 2) continue;
        // A classless set of texts (a paragraph of a page, a list of advantages) names no things: rows link, can be pressed, or hold parts.
        if (rows.filter((row) => row.querySelectorAll('*').length > 1 || row.querySelector('a[href], button')).length < rows.length / 2) continue;
        const linked = links.filter((all) => all.length > 0).length >= rows.length / 2;
        found.push({ kind: 'items', el: parent, rows, tag, classes: most.map(([name]) => name),
          score: Math.min(rows.length, 30) * Math.sqrt(area(rows)) * (linked ? 2 : 1) * (parent.closest('aside') ? 0.2 : 1) });
      }
    }
    return found.sort((a, b) => b.score - a.score);
  };

  const all = candidates();
  let list = null;
  let lost = false;
  if (wanted && wanted.kind === 'table') {
    const same = (table) => headsOf(table).map(headText).join('|') === wanted.heads;
    const place = document.querySelector(wanted.selector);
    const table = place && place.matches(TABLE) && same(place) ? place : Array.from(document.querySelectorAll(TABLE)).find((el) => visible(el) && same(el));
    if (table) list = { kind: 'table', el: table, tag: '', classes: [] };
  } else if (wanted && wanted.kind === 'items') {
    const holds = (parent) => itemRows(parent, wanted.tag, wanted.classes).length;
    let place = document.querySelector(wanted.selector);
    if (!place || holds(place) === 0) {
      const parents = new Set(Array.from(document.querySelectorAll(wanted.tag + wanted.classes.map((name) => '.' + CSS.escape(name)).join('')))
        .filter((el) => el.parentElement && !el.parentElement.closest(AROUND) && !siteHeader(el))
        .map((el) => el.parentElement));
      const best = wanted.classes.length > 0 ? Array.from(parents).sort((a, b) => holds(b) - holds(a))[0] : null;
      place = best && holds(best) > 0 ? best : place && place.className === wanted.name ? place : null;
    }
    if (place) list = { kind: 'items', el: place, tag: wanted.tag, classes: wanted.classes };
  } else if (wanted) {
    const place = document.querySelector(wanted.selector);
    list = place ? all.find((one) => one.el === place || place.contains(one.el) || one.el.contains(place)) : null;
  } else {
    list = all[0] || null;
  }
  if (!list && wanted && wanted.kind) lost = true;
  if (!list && !lost) return null;

  const raw = lost ? [] : list.kind === 'table' ? tableRows(list.el) : itemRows(list.el, list.tag, list.classes);
  // A row over all columns is a heading of a group, or says that there is nothing.
  const rows = list && list.kind === 'table' ? raw.filter((row) => !spans(row)) : raw;
  // The sums stand below the rows; a product called "Total ..." is a row like any other.
  const SUM = new RegExp('^(grand total|sub-?total|total|sum|c[əe]m[iİ]|yekun|ümum[iİ]( c[əe]m[iİ])?|genel toplam|ara toplam|toplam|' +
    'промежуточный итог|общий итог|итог|итого|всего)(?!\\p{L})[^\\p{L}]*(amount|price|cost|items|rows|məbləğ|tutar|сумма)?[^\\p{L}]*$', 'iu');
  const sums = (row) => linksOf(row).length === 0 && SUM.test((cellsOf(row).map((cell) => flat(cell.innerText)).find((text) => text) || '').slice(0, 100));
  while (list && list.kind === 'table' && rows.length > 1 && sums(rows[rows.length - 1])) rows.pop();
  const between = () => {
    if (rows.length < 2) return false;
    if (list.kind === 'table') return raw.length > rows.length;
    const inside = Array.from(list.el.children).filter(visible);
    const from = inside.indexOf(rows[0]);
    return inside.slice(from, inside.indexOf(rows[rows.length - 1])).some((el) => !rows.includes(el) && flat(el.innerText));
  };

  // --- the rows ---
  // Which link of a row is the row's own: the kind of address every row has once and no two rows share.
  const prefixOf = (a) => a.pathname === location.pathname ? a.pathname + '?' : a.pathname.replace(/[^/]*\/?$/, '');
  const depth = (path) => path.split('/').length;
  const keyOf = (row, prefix) => {
    const own = linksOf(row).find((a) => prefixOf(a) === prefix && a.pathname !== '/' && !a.hash.startsWith('#'));
    return own || null;
  };
  let prefix = wanted && wanted.prefix !== undefined ? wanted.prefix : null;
  if (prefix === null && (rows.length > 1 || (rows.length === 1 && list.kind === 'table'))) {
    const kinds = Array.from(new Set(linksOf(rows[0]).map(prefixOf))).filter((kind) => {
      const own = rows.map((row) => keyOf(row, kind));
      return own.every((a) => a) && new Set(own.map((a) => a.href)).size === rows.length;
    });
    const words = (kind) => rows.reduce((sum, row) => sum + flat(keyOf(row, kind).innerText).length, 0);
    prefix = kinds.sort((a, b) => words(b) - words(a) || depth(b) - depth(a))[0] || null;
  }
  const inField = (el) => {
    if (el.tagName === 'SELECT') return el.selectedOptions[0] ? flat(el.selectedOptions[0].text) : '';
    if (el.type === 'checkbox' || el.type === 'radio') return '';
    return el.value || '';
  };
  const textOf = (el) => {
    const fields = Array.from(el.querySelectorAll('select, input:not([type="hidden"])')).filter(visible);
    if (fields.length > 0) return clean(fields.map(inField).join(' '));
    const said = clean(el.innerText);
    if (said) return said.slice(0, 300);
    const sign = el.querySelector('[aria-label], [title], img[alt]');
    return sign ? flat(sign.getAttribute('aria-label') || sign.getAttribute('title') || sign.getAttribute('alt')) : '';
  };
  const exactOf = (el) => {
    for (const name of ['data-sort', 'data-order', 'data-sort-value', 'data-value', 'data-timestamp']) {
      if (el.hasAttribute(name)) return el.getAttribute(name).trim();
    }
    const times = el.querySelectorAll('time[datetime]');
    return times.length === 1 ? times[0].getAttribute('datetime').trim() : '';
  };
  const PINNED = /(^|[-_\s])(pinned|sticky|stickied|featured|sponsored|promoted|advert|ad)(?=$|[-_\s])/i;
  const PINNED_WORD = /^(pinned|sponsored|promoted|featured|ad|advertisement|sticky|bərkidilib|bərkidilmiş|reklam|sabitlənib|закреплено|закреплен|реклама)$/i;
  const pinned = (row) => [row].concat(Array.from(row.querySelectorAll('*')).slice(0, 80)).some((el) =>
    PINNED.test(`${el.getAttribute('class') || ''} ${el.getAttribute('data-testid') || ''}`) ||
    PINNED_WORD.test(flat(el.getAttribute('aria-label'))) || PINNED_WORD.test(flat(el.getAttribute('title'))) ||
    (el.children.length === 0 && PINNED_WORD.test(flat(el.innerText)))) || getComputedStyle(row).position === 'sticky';
  const leavesOf = (row) => Array.from(row.querySelectorAll('*'))
    .filter((el) => el.children.length === 0 && visible(el) && !['OPTION', 'SCRIPT', 'STYLE'].includes(el.tagName))
    .map((el) => flat(el.innerText)).filter((text) => text && text.length <= 80).slice(0, 60);
  // A painted box with nothing but blanks in it, ahead of the row's words, is where its name would be.
  const nameless = (row) => {
    const first = Array.from(row.querySelectorAll('*')).filter((el) => el.children.length === 0 && el.textContent.length > 0 && visible(el))[0];
    if (!first || first.textContent.trim() || first.closest('svg')) return false;
    const style = getComputedStyle(first);
    return style.backgroundColor !== 'rgba(0, 0, 0, 0)' || parseFloat(style.borderTopWidth) > 0;
  };
  // A link with a question or a method of its own does something; the address of any other tells what it is for.
  const opens = (a) => !a.target && !a.hasAttribute('download') && !a.hasAttribute('data-method') && !a.hasAttribute('data-confirm') &&
    !/confirm\s*\(/.test(a.getAttribute('onclick') || '');
  const linksOut = (row, own) => (own ? [own] : []).concat(linksOf(row).filter((a) => a !== own)).filter(opens).slice(0, 6)
    .map((a) => ({ selector: selectorOf(a), text: flat([textOf(a), a.getAttribute('aria-label') || '', a.title || ''].join(' ')), address: a.pathname + a.search + a.hash }));
  // What a time is the time of: the words around it, or right before it.
  const wordsOf = (time, row) => {
    const own = flat(time.innerText);
    let at = time;
    while (at !== row && at.parentElement !== row && flat(at.parentElement.innerText) === own) at = at.parentElement;
    const around = at !== row && at.parentElement !== row ? flat(at.parentElement.innerText) : '';
    let before = at === row ? null : at.previousSibling;
    while (before && !flat(before.textContent)) before = before.previousSibling;
    const said = around && around.length <= 80 ? around : `${before ? flat(before.textContent).slice(-40) : ''} ${own}`;
    return [time.getAttribute('title'), time.getAttribute('aria-label'), said].map(flat).filter((text) => text).join(' ');
  };
  const MOST = 300;
  const read = rows.slice(0, MOST).map((row, index) => {
    const own = prefix === null ? null : keyOf(row, prefix);
    const id = row.getAttribute('data-id') || row.getAttribute('data-key') || row.getAttribute('data-row-key') || '';
    const heading = Array.from(row.querySelectorAll('h1, h2, h3, h4, h5, h6')).filter(visible)[0];
    const cells = list.kind === 'table' ? cellsOf(row).map((cell) => ({ text: textOf(cell), exact: exactOf(cell) })) : [];
    const own_ = own && flat(own.innerText).length > 1 && own !== row ? flat(own.innerText) : '';
    return {
      key: own ? own.pathname + own.search : id,
      links: index < 20 ? linksOut(row, own) : [],
      // A counter ("0 open issues") links to what it counts and is not the name of its row.
      title: heading ? flat(heading.innerText) : /^\d[\d.,]* \p{L}/u.test(own_) || (rows.length === 1 && list.kind === 'items' && !own_)
        ? (nameless(row) ? '' : leavesOf(row).find((text) => /^\p{L}/u.test(text)) || own_) : own_,
      text: clean(row.innerText).slice(0, 1000),
      cells,
      leaves: leavesOf(row),
      times: Array.from(row.querySelectorAll('time[datetime]')).map((el) => el.getAttribute('datetime').trim()),
      timeWords: Array.from(row.querySelectorAll('time[datetime]')).map((el) => wordsOf(el, row)),
      pinned: pinned(row),
      nested: Number(row.getAttribute('aria-level') || 1) > 1,
    };
  });

  // --- the part of the page the list and nothing like it stands in ---
  let scope = document.body;
  if (list) {
    const rivals = all.filter((one) => one.el !== list.el && !one.el.contains(list.el) && !list.el.contains(one.el) &&
      (one.kind === 'table' || one.score >= 0.25 * (all.find((it) => it.el === list.el) || { score: 0 }).score));
    scope = list.el;
    while (scope !== document.body && !rivals.some((one) => scope.parentElement.contains(one.el))) scope = scope.parentElement;
  }
  const inRows = (el) => !!list && rows.some((row) => row.contains(el));
  const inHead = (el) => !!el.closest('thead, th, [role="columnheader"]');
  const beside = (selector) => Array.from(scope.querySelectorAll(selector)).filter((el) => visible(el) && !inRows(el) && !inHead(el));
  const disabled = (el) => el.disabled || el.getAttribute('aria-disabled') === 'true' || /(^|[-_\s])disabled($|[-_\s])/i.test(el.getAttribute('class') || '') ||
    !!el.closest('li.disabled, [aria-disabled="true"]');
  const writes = (el) => !!el.form && el.form.method === 'post';
  const nameOf = (el) => {
    const label = el.labels && el.labels[0];
    const own = label ? (label.contains(el) && el.tagName === 'SELECT' ? label.innerText.replace(el.innerText, ' ') : label.innerText) : '';
    return flat(own) || flat(el.getAttribute('aria-label')) || flat(el.innerText && el.tagName !== 'SELECT' ? el.innerText : '') ||
      flat(el.title) || flat(el.placeholder) || flat(el.name) || flat(el.id);
  };
  const APPLY = /^((apply|show|search|filter|find|sort)( (now|filters?|results?))?|go|tətbiq et|göstər|axtar|tap|süz|filtrlə|sırala|применить( фильтры?)?|показать|найти|искать|поиск|фильтровать|сортировать|перейти|uygula|filtrele|ara|bul|süzgeçle|listele)[\s.…:!]*$/i;
  // Null: nothing has to be pressed. Empty: a form with several buttons, none of which says that it applies the choice; the
  // Enter key would press the first of them.
  const submitOf = (el) => {
    const inside = el.form ? Array.from(el.form.elements) : [];
    const near = inside.length > 0 ? inside : Array.from((el.parentElement.parentElement || el.parentElement).querySelectorAll('button, input[type="button"]'));
    const applies = near.find((other) => other.matches('button, input[type="submit"], input[type="button"]') && visible(other) && !other.disabled &&
      !inRows(other) && [other.innerText || other.value, other.getAttribute('aria-label'), other.title].some((said) => APPLY.test(flat(said))));
    if (applies) return selectorOf(applies);
    const sends = inside.filter((other) => other.matches('button, input') && other.type === 'submit')
      .concat(el.form ? Array.from(document.querySelectorAll('input[type="image"]')).filter((other) => other.form === el.form) : []);
    if (sends.length === 0) return null;
    return sends.length === 1 && sends[0].type === 'submit' && !inRows(sends[0]) ? selectorOf(sends[0]) : '';
  };
  const groupOf = (el) => {
    const group = el.closest('fieldset, [role="tablist"], [role="radiogroup"], [role="group"], ul, ol, nav') ||
      (el.matches('input') ? (el.closest('label') || el).parentElement.parentElement : el.parentElement);
    const title = group.querySelector('legend, h2, h3, h4, h5, h6');
    return { at: selectorOf(group), name: flat(group.getAttribute('aria-label')) || (title ? flat(title.innerText) : '') };
  };
  const chosen = (el) => el.getAttribute('aria-selected') === 'true' || el.getAttribute('aria-pressed') === 'true' || el.getAttribute('aria-checked') === 'true' ||
    (el.hasAttribute('aria-current') && el.getAttribute('aria-current') !== 'false') || /(^|[-_\s])(active|selected|current)($|[-_\s])/i.test(el.getAttribute('class') || '');
  const choice = (type, el, label, isChosen, press) => {
    const group = groupOf(el);
    return { type, group: group.at, name: group.name, label, selector: selectorOf(press || el), chosen: isChosen, options: [], submit: null, value: '', nested: false };
  };
  // The parts of a label are kept apart: "Closed" and its counter are often two elements without a space between them.
  const parts = (el) => {
    const texts = [];
    const walk = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
    while (walk.nextNode()) if (walk.currentNode.nodeValue.trim() && visible(walk.currentNode.parentElement)) texts.push(walk.currentNode.nodeValue.trim());
    return flat(texts.join(' ')) || flat(el.getAttribute('aria-label'));
  };
  const controls = [];
  for (const el of beside('select')) {
    if (el.disabled || el.multiple || writes(el)) continue;
    const options = Array.from(el.options).filter((option) => !option.disabled);
    controls.push({
      type: 'select', group: selectorOf(el), name: nameOf(el), label: nameOf(el), selector: selectorOf(el), chosen: false,
      options: options.slice(0, 40).map((option) => ({ value: option.value, label: flat(option.text) })),
      submit: submitOf(el), value: el.value,
      nested: !!el.querySelector('optgroup') || options.some((option) => /^[\s\u00a0]*[-–—├└│>]|^\u00a0+/.test(option.text)),
    });
  }
  const NO_FILTER = /^(page|p|pg|offset|start|cursor|after|before|sort|order|orderby|order_by|sortby|sort_by|dir|direction|lang|language|locale|hl|theme|view|layout|format|export|download|print|action|do|cmd|op|method|token|per_page|perpage|limit|size|page_size|pagesize)$/i;
  // What the page's own links carry along though its address does not say it (?state=open&sort=recent on every tab) chooses nothing.
  const carried = {};
  const linked = Array.from(new Set(Array.from(document.querySelectorAll('a[href]'))
    .filter((a) => a.host === location.host && a.pathname === location.pathname && !inRows(a)).map((a) => a.search)));
  for (const search of linked) for (const [key, value] of new URLSearchParams(search)) if (value) {
    carried[key] = carried[key] || {};
    carried[key][value] = (carried[key][value] || 0) + 1;
  }
  const carries = (there, key) => {
    const counts = carried[key] || {}, mine = counts[there.get(key)] || 0;
    return !new URLSearchParams(location.search).has(key) && mine >= 3 &&
      Object.entries(counts).every(([value, count]) => value === there.get(key) || mine >= 2 * count);
  };
  for (const a of beside('a[href]')) {
    if (a.host !== location.host || a.pathname !== location.pathname || (a.hash && !a.hash.includes('?'))) continue;
    const here = new URLSearchParams(location.search);
    const there = new URLSearchParams(a.search);
    const changed = Array.from(new Set([...here.keys(), ...there.keys()])).filter((key) => here.get(key) !== there.get(key) && !carries(there, key));
    if (changed.some((key) => NO_FILTER.test(key)) || (changed.length === 0 && !chosen(a))) continue;
    controls.push({ ...choice('link', a, parts(a), chosen(a) || changed.length === 0), value: a.href });
  }
  // A menu of sortings is often a set of links to this very page, seen only while the menu is open: told with their address.
  const SORT_KEY = /^(sort|order|orderby|order_by|sortby|sort_by)$/i;
  for (const a of Array.from(scope.querySelectorAll('a[href]'))) {
    if (a.host !== location.host || a.pathname !== location.pathname || inRows(a) || inHead(a)) continue;
    const here = new URLSearchParams(location.search);
    const there = new URLSearchParams(a.search);
    const label = flat(a.textContent) || flat(a.getAttribute('aria-label'));
    const keys = Array.from(there.keys()).filter((key) => SORT_KEY.test(key) && there.get(key) && !carries(there, key));
    if (!label || keys.length !== 1 || controls.some((one) => one.type === 'sort' && one.value === a.href)) continue;
    controls.push({ type: 'sort', group: keys[0], name: '', label, selector: selectorOf(a),
      chosen: here.get(keys[0]) === there.get(keys[0]) || (!here.get(keys[0]) && chosen(a)),
      options: [], submit: null, value: a.href, nested: false });
  }
  for (const el of beside('[role="tab"], button[aria-pressed], [role="radio"]:not(input)')) {
    if (!disabled(el) && !el.matches('a[href]')) controls.push(choice('tab', el, parts(el), chosen(el)));
  }
  for (const el of beside('button:not([aria-pressed]):not([role="tab"]):not([aria-haspopup])')) {
    const others = Array.from((el.closest('ul, ol') || el.parentElement).querySelectorAll('button'));
    // A row of buttons that begins with "All" filters.
    if (disabled(el) || others.length < 2 || others.length > 15 || !others.some((other) => /^(all|any|hamısı|bütün|все)(\s*\(?\d*\)?)$/i.test(parts(other)))) continue;
    if (!controls.some((one) => one.selector === selectorOf(el))) controls.push(choice('tab', el, parts(el), chosen(el)));
  }
  for (const el of Array.from(scope.querySelectorAll('input[type="checkbox"], input[type="radio"]'))) {
    if (inRows(el) || inHead(el) || el.disabled || writes(el)) continue;
    const label = (el.labels && el.labels[0]) || null;
    const press = visible(el) ? el : label;
    if (!press || !visible(press) || !(label || el.getAttribute('aria-label'))) continue;
    const one = choice(el.type, el, label ? parts(label) : flat(el.getAttribute('aria-label')), el.checked, press);
    one.submit = submitOf(el);
    controls.push(one);
  }
  for (const el of beside('button[aria-haspopup], [role="button"][aria-haspopup], [role="combobox"]:not(input):not(select), summary')) {
    if (!disabled(el)) controls.push(choice('menu', el, parts(el), false));
  }
  // Every link to this very page that says something in its address, seen or in a closed menu: what the list can be asked.
  const asking = Array.from(document.querySelectorAll('a[href]'))
    .filter((a) => a.host === location.host && a.pathname === location.pathname && a.search.length > 1 && !a.closest('dialog, [role="dialog"]'));
  const waysOf = (links, most) => links.slice(0, most)
    .map((a) => ({ label: flat(a.textContent) || flat(a.getAttribute('aria-label')) || flat(a.title), address: a.href,
      group: selectorOf(a.closest('ul, ol, nav, fieldset, [role="menu"], [role="listbox"], [role="tablist"], [role="group"]') || a.parentElement) }))
    .filter((way) => way.label && way.label.length <= 80);
  const ways = waysOf(asking.filter((a) => !inRows(a)), 200), chips = waysOf(asking.filter((a) => inRows(a)), 20);
  const popup = Array.from(document.querySelectorAll('[role="menu"], [role="listbox"], details[open]')).filter((el) => visible(el) && !inRows(el));
  for (const menu of popup) {
    const inside = menu.matches('details') ? 'a, button, [role="menuitem"], [role="option"]' : '[role="menuitem"], [role="menuitemradio"], [role="menuitemcheckbox"], [role="option"]';
    for (const el of Array.from(menu.querySelectorAll(inside)).slice(0, 40)) {
      if (!visible(el) || disabled(el) || el.matches('a[href]') && el.pathname !== location.pathname) continue;
      controls.push({ type: 'item', group: 'popup', name: '', label: parts(el), selector: selectorOf(el), chosen: chosen(el), options: [], submit: null, value: '', nested: false });
    }
  }

  const SEARCH = /search|find|axtar|filter|süz|поиск|найти|искать|фильтр/i;
  const SEARCH_WORD = /(?<!\p{L})(search|find|axtar(ış)?|поиск|найти|искать|ara)(?!\p{L})/iu;
  // Where a form can be sent, by itself or by a button with an address of its own; null for what is no address.
  const leadsTo = (form) => [form.getAttribute('action')].concat(Array.from(form.elements).map((one) => one.getAttribute('formaction'))
    .filter((to) => to !== null)).map((to) => {
    try {
      return new URL(to || location.href, document.baseURI);
    } catch {
      return null;
    }
  });
  // A form of another site ("search with ...") asks that site, not this one; `javascript:` leaves it to the page.
  const elsewhere = (el) => !!el.form && leadsTo(el.form).some((to) => to && /^https?:$/.test(to.protocol) && to.host !== location.host);
  // A search in so many words whose form, whichever button sends it, only opens this very page again.
  const ownSearch = (el) => !!el.form &&
    (el.type === 'search' || el.getAttribute('role') === 'searchbox' || SEARCH_WORD.test([nameOf(el), el.placeholder, el.name, el.id].join(' '))) &&
    leadsTo(el.form).every((to) => to && to.origin === location.origin && to.pathname === location.pathname) &&
    !Array.from(el.form.elements).some((one) => /post/i.test(one.getAttribute('formmethod') || ''));
  const field = beside('input[type="search"], input[type="text"], input:not([type]), [role="searchbox"]')
    .filter((el) => !el.disabled && !el.readOnly && !writes(el) && !elsewhere(el) && !el.closest('dialog, [role="dialog"]') &&
      (el.type === 'search' || el.getAttribute('role') === 'searchbox' || SEARCH.test([nameOf(el), el.placeholder, el.name, el.id].join(' '))))
    .sort((a, b) => siteHeader(a) - siteHeader(b))[0];
  const search = field ? { selector: selectorOf(field), says: flat([nameOf(field), field.placeholder].join(' ')), submit: submitOf(field), own: ownSearch(field) } : null;

  // --- the headings of the columns ---
  const columns = list && list.kind === 'table' ? headsOf(list.el).map((th) => {
    const inside = Array.from(th.querySelectorAll('button, a[href], [role="button"]')).filter(visible)
      .find((el) => !el.matches('a[href]') || el.pathname === location.pathname);
    const sorts = th.hasAttribute('aria-sort') || /sort/i.test(th.getAttribute('class') || '') || getComputedStyle(th).cursor === 'pointer' ||
      // Some show the hand only while the mouse is over it, but note what a press asks for.
      th.getAttributeNames().some((name) => /^data-(sort|order)/.test(name));
    const press = inside || (sorts ? th : null);
    const menu = press && press.hasAttribute('aria-haspopup');
    return {
      text: headText(th),
      press: press && !drawn(th) && !menu && headText(th) && !th.querySelector('input') ? selectorOf(press) : null,
      sorted: th.getAttribute('aria-sort') || '',
      look: `${th.className} ${flat(th.innerText)} ${Array.from(th.querySelectorAll('*')).map((el) => el.getAttribute('class') || '').join(' ')}`,
      wide: th.colSpan > 1,
    };
  }) : [];

  // --- paging ---
  // The words of text-rows.js, which tells a part of a list by them too.
  const NEXT = /^((next|older)( page)?|növbəti( səhifə)?|sonrakı( səhifə)?|irəli|следующая( страница)?|далее|впер[её]д|sonraki( sayfa)?|ileri)?\s*[›»→>]*$/i;
  const PREVIOUS = /^[‹«←<]*\s*((prev|previous|newer)( page)?|əvvəlki( səhifə)?|geri|предыдущая( страница)?|назад|önceki( sayfa)?)?$/i;
  const signs = (el) => [flat(el.innerText), flat(el.getAttribute('aria-label')), flat(el.title)].filter((text) => text).map((text) => text.replace(/İ/g, 'i'));
  const pressable = beside('a[href], button, [role="button"]').filter((el) => !el.closest('[class*="carousel" i], [class*="slider" i], dialog'));
  const turn = (pattern, rel) => pressable.find((el) => el.getAttribute('rel') === rel || (signs(el).length > 0 && pattern.test(signs(el)[0]))) ||
    pressable.find((el) => signs(el).some((text) => pattern.test(text)));
  const next = turn(NEXT, 'next');
  const previous = turn(PREVIOUS, 'prev');
  const usable = (el) => el && !disabled(el) ? selectorOf(el) : null;
  const numbered = beside('a, button, [role="button"], span, li').filter((el) => /^\d{1,5}$/.test(flat(el.innerText)) && el.querySelectorAll('a, button').length === 0);
  const groups = new Map();
  for (const el of numbered) {
    const at = el.closest('ul, ol, nav, [class*="pag" i]') || el.parentElement;
    if (el.closest('[class*="pag" i], nav, ul, ol, [aria-label*="pag" i]')) groups.set(at, (groups.get(at) || []).concat(el));
  }
  // Numbers one after another, beginning with 1: the pages.
  const strip = Array.from(groups.values()).find((els) => {
    const said = els.map((el) => Number(flat(el.innerText)));
    return els.length > 1 && said.includes(1) && said.every((n, i) => i === 0 || n >= said[i - 1]);
  }) || [];
  const last = strip.filter((el) => el.matches('a, button, [role="button"]') && !disabled(el)).pop();
  const at = strip.find((el) => chosen(el) || chosen(el.parentElement) || el.tagName === 'SPAN');
  const MORE = /^((load|show|see|view) more|daha çox|daha fazla|(показать|загрузить) (ещ[её]|больше)|ещ[её]|больше)(?!\p{L})/iu;

  // --- sentences with numbers ---
  const block = (el) => !getComputedStyle(el).display.startsWith('inline') || getComputedStyle(el).display === 'inline-block';
  const pressed = 'button, a, select, option, label, input, nav, aside, footer, [role="tab"], [role="button"], dialog, script, style';
  const lines = [];
  if (list || lost) {
    for (const el of Array.from(scope.querySelectorAll('*')).slice(0, 6000)) {
      if (lines.length >= 40) break;
      if (el.closest(pressed) || !/\d/.test(el.textContent) || (list && (list.el === el || list.el.contains(el) && !el.closest('caption, tfoot')) ) ||
          (list && el.contains(list.el)) || siteHeader(el) || !block(el) || !visible(el)) continue;
      const said = flat(el.innerText);
      if (said.length > 160 || !/\d/.test(said)) continue;
      if (Array.from(el.children).some((child) => block(child) && /\d/.test(child.innerText || ''))) continue;
      lines.push(said);
    }
  }

  const NONE = /(?:^|\n)[^\S\n]*no (?:\p{L}+ ){0,2}\p{L}+s(?: (?:yet|here|available|match\p{L}*)[^\n]{0,40})?[.!]?\s*(?:\n|$)|\bthere (?:are|is) no |\byou have no |\bno (?:\p{L}+ ){1,3}ha(?:ve|s) (?:yet )?been (?:created|added|made|found|uploaded|published|recorded|submitted|shared)\b|\bnot found\b|(?<!\d)404(?!\d)|sonuç (?:yok|bulun)|bulunamadı|bulunmuyor|kayıt yok|boşdur|(?:^|\n)[^\S\n]*нет \p{L}+|\b(no|0) ([\p{L}]+ ){0,3}(found|results?|match(es|ing)?|data|items|records|entries|yet)\b|nothing (found|here|matches)|tapılmadı|yoxdur|heç nə|не найден|ничего|нет (данных|результатов|записей)/iu;
  const around = scope.innerText.slice(0, 20000);
  const scrolls = (() => {
    if (!list || rows.length === 0) return false;
    const drawn = rows.reduce((sum, row) => sum + row.getBoundingClientRect().height, 0);
    const afloat = rows.every((row) => getComputedStyle(row).position === 'absolute');
    for (let el = list.el, i = 0; el && el !== document.body && i < 6; el = el.parentElement, i++) {
      const clipped = /auto|scroll/.test(getComputedStyle(el).overflowY) && el.scrollHeight > el.clientHeight + 8;
      if (clipped && list.kind === 'table' && drawn < el.scrollHeight * 0.7) return true;
      if (clipped && afloat) return true;
    }
    return afloat || Number(list.el.getAttribute('aria-rowcount') || 0) > rows.length + 1 || Number(rows[0].getAttribute('aria-setsize') || 0) > rows.length;
  })();
  const mark = lost ? wanted : {
    kind: list.kind, selector: selectorOf(list.el), tag: list.tag, classes: list.classes, name: list.el.className,
    heads: headsOf(list.el).map(headText).join('|'), prefix,
  };
  return {
    mark: JSON.stringify(mark),
    lost,
    says: NONE.test(around),
    grouped: rows.length > 1 && between(),
    partial: scrolls || rows.length > MOST || pressable.some((el) => MORE.test(signs(el)[0] || '')),
    busy: !!scope.querySelector('[aria-busy="true"], [role="progressbar"]') || (!!list && !!list.el.closest('[aria-busy="true"]')),
    language: document.documentElement.lang || '',
    rows: read,
    columns,
    controls: controls.filter((one) => one.label && one.label.length <= 80).slice(0, 120),
    ways, chips,
    search,
    next: next && pressable.length > 0 ? usable(next) : null,
    previous: previous ? usable(previous) : null,
    lastPage: last ? Number(flat(last.innerText)) : 0,
    last: last ? selectorOf(last) : null,
    page: at ? Number(flat(at.innerText)) : 0,
    lines,
  };
}
