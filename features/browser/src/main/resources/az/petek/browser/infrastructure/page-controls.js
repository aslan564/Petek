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
// lead to no address (`#`), and parts the pointer turns into a hand on. Returns `[{selector, name, looks, beside, passed}]`:
// `beside` is one for all of a row of like controls, `passed` says why pressing it proves nothing. Presses nothing.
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
  const besideEmptyField = (el) => {
    if (el.tagName === 'A') return false;
    for (let at = el.parentElement, up = 0; at && at !== document.body && up < 3; at = at.parentElement, up++) {
      const fields = Array.from(at.querySelectorAll(TYPED)).filter(shown);
      if (fields.length > 0 && at.querySelectorAll('button, [role="button"]').length > 3) return false;
      if (fields.length > 0) return fields.some((field) => !words(field.value === undefined ? field.textContent : field.value));
    }
    return false;
  };
  const why = (el, style) => {
    if (isOff(el, style)) return 'disabled';
    if (isChosen(el)) return 'chosen';
    const name = nameOf(el);
    if (!name) return 'nameless';
    if (heading && name.toLowerCase() === heading) return 'here';
    if (el.form && (el.type === 'submit' || el.type === 'reset') && el.form.querySelector(TYPED)) return 'form';
    return besideEmptyField(el) ? 'field' : '';
  };
  document.querySelectorAll(`[${MARK}]`).forEach((el) => el.removeAttribute(MARK));
  const rows = new Map();
  const found = [];
  const add = (el, style, looks) => {
    const number = found.length + 1;
    el.setAttribute(MARK, number);
    const kind = `${el.tagName} ${looks}`;
    if (!rows.has(el.parentElement)) rows.set(el.parentElement, new Map());
    const row = rows.get(el.parentElement);
    if (!row.has(kind)) row.set(kind, number);
    found.push({ selector: `[${MARK}="${number}"]`, name: nameOf(el), looks, beside: row.get(kind), passed: why(el, style) });
  };
  for (const el of document.body.querySelectorAll('*')) {
    if (found.length >= MOST) break;
    if (!shown(el)) continue;
    const style = getComputedStyle(el);
    if (el.matches(CONTROL)) {
      if (el.tagName === 'A') {
        const href = el.getAttribute('href');
        // A real address is asked for by the check of links.
        if (href !== null && !/^\s*(#|javascript:.*)?\s*$/i.test(href)) continue;
        if (href === null && !el.getAttribute('role') && style.cursor !== 'pointer') continue;
      }
      if (el.parentElement.closest(CONTROL) || el.hasAttribute('popovertarget') || el.hasAttribute('commandfor')) continue;
      add(el, style, false);
    } else if (style.cursor === 'pointer' && getComputedStyle(el.parentElement).cursor !== 'pointer' &&
      !el.closest(`${CONTROL}, label, select, option, input, textarea, summary, svg, canvas, iframe`) &&
      !el.querySelector('input, select, textarea, iframe, video, audio')) {
      add(el, style, true);
    }
  }
  return found;
}
