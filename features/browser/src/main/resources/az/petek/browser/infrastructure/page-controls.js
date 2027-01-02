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

// What on the page looks as if it could be pressed, in page order, each marked `[data-petek-press="N"]`: buttons, links that
// lead to no address (`#`), and parts the pointer turns into a hand on. Returns `[{selector, name, looks, beside, menu, filled, passed}]`:
// `beside` is one for all of a row of like controls, `menu` says that it stands in a menu or at the head of the page, `filled`
// that a field beside it holds something, `passed` says why pressing it proves nothing. Presses nothing.
() => {
  const MARK = 'data-petek-press';
  const CONTROL = 'button, [role="button"], input[type="button"], a, [role="link"], [role="menuitem"], [role="tab"]';
  const TYPED = 'input:not([type=hidden]):not([type=button]):not([type=submit]):not([type=reset]):not([type=checkbox]):not([type=radio])' +
    ':not([type=range]), textarea, select, [contenteditable="true"]';
  const CHOSEN = /(^|[\s_-])(active|selected|current|checked|is-on|on|chosen|open)([\s_-]|$)/i;
  const OFF = /(^|[\s_-])(disabled|inactive|locked|unavailable|soldout|sold-out)([\s_-]|$)/i;
  const MOST = 400;
  const shown = (el) => {
    const box = el.getBoundingClientRect();
    return box.width > 4 && box.height > 4 && (!el.checkVisibility || el.checkVisibility({ checkVisibilityCSS: true, checkOpacity: true }));
  };
  const words = (text) => (text || '').replace(/\s+/g, ' ').trim();
  const nameOf = (el) => words(el.innerText || (el.matches('input') && el.value) || el.getAttribute('aria-label') || el.getAttribute('title')).slice(0, 80);
  const heading = words((document.querySelector('h1') || {}).innerText).toLowerCase();
  const isOff = (el, style) => el.disabled || el.closest('[aria-disabled="true"], [inert], fieldset:disabled, [aria-busy="true"]') !== null ||
    OFF.test(el.getAttribute('class') || '') || Number(style.opacity) < 0.65 || style.cursor === 'not-allowed' || style.pointerEvents === 'none';
  const isChosen = (el) => ['aria-selected', 'aria-pressed', 'aria-checked'].some((name) => el.getAttribute(name) === 'true') ||
    (el.hasAttribute('aria-current') && el.getAttribute('aria-current') !== 'false') || CHOSEN.test(el.getAttribute('class') || '') ||
    (el.parentElement && el.parentElement.tagName === 'LI' && CHOSEN.test(el.parentElement.getAttribute('class') || '')) ||
    ['active', 'on', 'open', 'checked'].includes(el.getAttribute('data-state'));
  // An empty field right beside the button: with nothing typed the button may well have nothing to do. A link ("Forgot your
  // password?") needs no field, and a part of the page with many buttons is no form.
  // Right beside the field such a row of buttons belongs to it, as under a message being written; further out it does not.
  const isEmpty = (field) => !words(field.value === undefined ? field.textContent : field.value);
  const besideField = (el) => {
    if (el.tagName === 'A') return '';
    for (let at = el.parentElement, up = 0; at && at !== document.body && up < 3; at = at.parentElement, up++) {
      const fields = Array.from(at.querySelectorAll(TYPED)).filter(shown);
      if (fields.length > 0) {
        if (at.querySelectorAll('button, [role="button"]').length > (up === 0 ? 6 : 3)) return '';
        return fields.some(isEmpty) ? 'empty' : 'filled';
      }
      // Something has to be ticked first: what to compare, what to vote for.
      const ticks = Array.from(at.querySelectorAll('input[type="checkbox"], input[type="radio"]')).filter((box) => shown(box) || box.closest('label'));
      if (ticks.length > 0) return ticks.some((box) => box.checked) ? '' : 'empty';
    }
    return '';
  };
  // One choice is made already, one line is in order whatever it is sorted by, and what only looks like something to press and
  // stands alone may be the one that is chosen: its likes are real links, or there are none.
  const isAlone = (el, looks, place) => {
    if (el.getAttribute('role') === 'tab') return place.querySelectorAll('[role="tab"]').length < 2;
    const head = el.closest('th, [role="columnheader"]');
    if (head) return ((head.closest('table, [role="table"], [role="grid"]') || head).querySelectorAll('td:first-child, [role="row"] > [role="gridcell"]:first-child').length < 2);
    if (!looks) return false;
    return Array.from(place.querySelectorAll('a[href]')).some((link) => link.getAttribute('href') !== '#') ||
      Array.from(place.querySelectorAll('*')).filter((one) => one.tagName === el.tagName && getComputedStyle(one).cursor === 'pointer' &&
        getComputedStyle(one.parentElement).cursor !== 'pointer').length < 2;
  };
  const why = (el, style, looks, place) => {
    if (isOff(el, style)) return 'disabled';
    if (isChosen(el)) return 'chosen';
    const name = nameOf(el);
    if (!name) return 'nameless';
    if (heading && name.toLowerCase() === heading) return 'here';
    if (el.form && (el.type === 'submit' || el.type === 'reset') && el.form.querySelector(TYPED)) return 'form';
    // Its hint is what comes up: the browser draws it where nobody else looks.
    if (looks && el.title && words(el.title) !== name) return 'hint';
    if (isAlone(el, looks, place)) return 'alone';
    return besideField(el) === 'empty' ? 'field' : '';
  };
  document.querySelectorAll(`[${MARK}]`).forEach((el) => el.removeAttribute(MARK));
  const MENU = 'header, nav, [role="navigation"], [role="banner"], [role="menubar"], [role="menu"]';
  // Many pages say it by the name of a class alone.
  const MENU_NAME = /(^|\s)((main|site|page|app|top|global)[_-]?)?(header|head|nav|nav-?bar|navigation|menu|menu-?bar|top-?bar|side-?bar|bar|logo|brand)([_-](left|right|inner|links|link|item|menu|bar|brand|logo|wrapper|container))?(\s|$)/i;
  // The head of the page's own content, with the title of the page, is no menu: its buttons belong to this page. One without a
  // title, or with a menu in it, may be the frame of the whole site, whatever it stands in.
  const isOwnHead = (el) => !!el.querySelector('h1') && !el.querySelector('nav, [role="navigation"], [role="menubar"]') &&
    (/(^|\s)page[_-]?head/i.test(el.getAttribute('class') || '') ||
      (el.matches('header') && !!el.parentElement.closest('main, article, section, [role="main"]')));
  const isOfMenu = (el) => {
    for (let at = el; at && at !== document.body; at = at.parentElement) {
      if (isOwnHead(at)) return false;
      if (at.matches(MENU) || MENU_NAME.test(at.getAttribute('class') || '')) return true;
    }
    return false;
  };
  // The part whose children are the like controls: a button may stand alone in an item of a list.
  const rowOf = (el) => {
    let row = el.parentElement;
    for (let up = 0; up < 3 && row !== document.body && row.children.length === 1; up++) row = row.parentElement;
    if (/^(LI|TD|TH)$/.test(row.tagName) && row !== document.body) row = row.parentElement;
    // A choice may stand in a part of its own beside a badge or a price: the row is where like parts hold one control each.
    if (row.querySelectorAll(CONTROL).length > 1 || !el.matches(CONTROL)) return row;
    for (let at = row, up = 0; at !== document.body && up < 3; at = at.parentElement, up++) {
      const like = Array.from(at.parentElement.children).filter((one) => one.tagName === at.tagName);
      if (like.length > 1 && like.every((one) => one.querySelectorAll(CONTROL).length === 1)) return at.parentElement;
    }
    return row;
  };
  const rows = new Map();
  const found = [];
  const add = (el, style, looks) => {
    const number = found.length + 1;
    el.setAttribute(MARK, number);
    const kind = `${el.tagName} ${looks}`;
    const place = rowOf(el);
    if (!rows.has(place)) rows.set(place, new Map());
    const row = rows.get(place);
    if (!row.has(kind)) row.set(kind, number);
    const menu = isOfMenu(el);
    found.push({ selector: `[${MARK}="${number}"]`, name: nameOf(el), looks, beside: row.get(kind), menu, filled: besideField(el) === 'filled', passed: why(el, style, looks, place) });
  };
  for (const el of document.body.querySelectorAll('*')) {
    if (found.length >= MOST) break;
    if (!shown(el)) continue;
    const style = getComputedStyle(el);
    if (el.matches(CONTROL)) {
      if (el.tagName === 'A') {
        const href = el.hasAttribute('href') ? el.getAttribute('href').trim() : null;
        // A real address is asked for by the check of links.
        if (href !== null && href !== '' && href !== '#' && !href.slice(0, 11).toLowerCase().startsWith('javascript:')) continue;
        if (href === null && !el.getAttribute('role') && style.cursor !== 'pointer') continue;
      }
      if (el.parentElement.closest(CONTROL) || el.hasAttribute('popovertarget') || el.hasAttribute('commandfor')) continue;
      add(el, style, false);
    } else if (style.cursor === 'pointer' && getComputedStyle(el.parentElement).cursor !== 'pointer' &&
      !el.closest(`${CONTROL}, label, select, option, input, textarea, summary, svg, canvas, iframe`) &&
      !el.querySelector('a[href], button, [role="button"], input, select, textarea, iframe, video, audio')) {
      add(el, style, true);
    }
  }
  return found;
}
