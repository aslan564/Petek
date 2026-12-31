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

// What keeps a visitor who cannot see well, or works with the keyboard alone, from using the page: fields and buttons without
// a name a screen reader could say, parts only a mouse reaches, an order of the Tab key that jumps, needed fields that are
// needed only by their look, and texts that hardly differ from what they stand on. Reads only.
() => {
  if (!/html/i.test(document.contentType)) return null;
  const MOST = 5;
  const flat = (text) => (text || '').replace(/\s+/g, ' ').trim();
  const say = (el) => flat(el.innerText || el.textContent).slice(0, 60);
  const shown = (el) => {
    const box = el.getBoundingClientRect();
    return (!el.checkVisibility || el.checkVisibility({ checkOpacity: true, checkVisibilityCSS: true })) && box.width > 2 && box.height > 2;
  };
  const hidden = (el) => el.closest('[aria-hidden="true"], [inert]') !== null;
  const byId = (el, name) => flat((el.getAttribute(name) || '').split(/\s+/).filter(Boolean)
    .map((id) => document.getElementById(id)).filter(Boolean).map((it) => it.textContent).join(' '));
  const given = (el) => flat(el.getAttribute('aria-label')) || byId(el, 'aria-labelledby') || flat(el.getAttribute('title'));
  const FIELD = 'input:not([type="hidden"]):not([type="submit"]):not([type="button"]):not([type="reset"]):not([type="image"]), select, textarea';
  const HEADING = 'h1, h2, h3, h4, h5, h6, [role="heading"]';
  const fields = Array.from(document.querySelectorAll(FIELD)).filter((el) => shown(el) && !hidden(el) && !el.disabled).slice(0, 200);

  // The words that stand for a field to who sees the page: a label nobody tied to it, or the text right before it.
  const wordsBeside = (el) => {
    for (let at = el, up = 0; at && up < 3; at = at.parentElement, up++) {
      for (let before = at.previousElementSibling; before; before = before.previousElementSibling) {
        if (before.matches(FIELD) || before.querySelector(FIELD)) return '';
        if (!shown(before) || !say(before)) continue;
        // A heading names the part it stands over; a field that says itself what to type needs no name from it.
        const heads = (before.matches(HEADING) || before.querySelector(HEADING)) && flat(el.getAttribute('placeholder'));
        return heads ? '' : say(before);
      }
      const label = at.parentElement && Array.from(at.parentElement.children).find((it) => it.tagName === 'LABEL' && shown(it));
      if (label && !label.control) return say(label);
    }
    return '';
  };
  const labelled = (el) => el.labels && Array.from(el.labels).some((it) => flat(it.textContent));
  const unnamedFields = fields.filter((el) => !labelled(el) && !given(el))
    .map((el) => ({ el, beside: wordsBeside(el) }))
    // A hint inside an empty field is a name of a kind, so it is only told where a label stands beside it, tied to nothing.
    .filter(({ el, beside }) => beside || !flat(el.getAttribute('placeholder')))
    .map(({ el, beside }) => beside || el.getAttribute('name') || el.id || el.type || el.tagName.toLowerCase());

  const named = (el) => given(el) || flat(el.innerText || el.textContent) || flat(el.value) ||
    Array.from(el.querySelectorAll('img[alt], svg title, [aria-label]')).map((it) => flat(it.getAttribute('alt') || it.getAttribute('aria-label') || it.textContent)).join('');
  const controls = Array.from(document.querySelectorAll('button, a[href], [role="button"], input[type="submit"], input[type="button"]'))
    .filter((el) => shown(el) && !hidden(el)).slice(0, 400);
  const placeOf = (el) => {
    const row = el.closest('li, tr, article, section, form, p, div');
    return row && row !== el ? say(row).slice(0, 40) : '';
  };
  const unnamedControls = controls.filter((el) => !named(el)).map(placeOf);
  // "+" or "×" is said as a sign, or not at all; what it does to which thing is not.
  const signs = controls.filter((el) => named(el) && !/[\p{L}\p{N}]/u.test(named(el))).map((el) => `${named(el).slice(0, 5)}`);

  // What only a mouse presses: a hand over it, and neither it nor anything in or around it can be reached with the Tab key.
  const REACHED = 'a[href], button, input, select, textarea, summary, label, option, [tabindex], [contenteditable], [role="button"], [role="link"], [role="tab"], [role="option"], [role="menuitem"]';
  const hand = (el) => getComputedStyle(el).cursor === 'pointer';
  const mouseOnly = Array.from(document.body.querySelectorAll('div, li, tr, td, article, section, span, h1, h2, h3, h4, p, img'))
    .filter((el) => hand(el) && !(el.parentElement && hand(el.parentElement)) && shown(el) && !hidden(el) &&
      !el.closest(REACHED) && !el.querySelector(REACHED) && say(el))
    .map(say);

  // Numbers of `tabindex` above zero come first, in their order; told when that is not the order things stand in.
  const stops = Array.from(document.querySelectorAll('[tabindex], a[href], button, input, select, textarea'))
    .filter((el) => shown(el) && !el.disabled && el.tabIndex >= 0);
  const first = stops.filter((el) => el.tabIndex > 0);
  const walked = first.slice().sort((a, b) => a.tabIndex - b.tabIndex).concat(stops.filter((el) => el.tabIndex === 0));
  const jump = first.length === 0 ? -1 : walked.findIndex((el, at) => at > 0 && stops.indexOf(el) < stops.indexOf(walked[at - 1]));
  const nameOf = (el) => (labelled(el) ? flat(el.labels[0].textContent) : '') || given(el) || say(el) || (el.matches(FIELD) && wordsBeside(el)) ||
    flat(el.getAttribute('placeholder')) ||
    el.getAttribute('name') || el.id || el.tagName.toLowerCase();
  const tabJumps = jump < 0 ? [] : [nameOf(walked[jump - 1]).slice(0, 60), nameOf(walked[jump]).slice(0, 60)];

  const starred = fields.filter((el) => {
    const label = labelled(el) ? flat(el.labels[0].textContent) : wordsBeside(el);
    return /\*$|^\*/.test(label) && !el.required && el.getAttribute('aria-required') !== 'true' && !el.closest('[aria-required="true"]');
  }).map((el) => nameOf(el).slice(0, 60));

  // How far a text's colour is from what it stands on, by the formula of WCAG 2; null where a picture or a blend is behind it.
  const colour = (value) => {
    const parts = /^rgba?\(([\d.]+),\s*([\d.]+),\s*([\d.]+)(?:,\s*([\d.]+))?\)$/.exec(value);
    return parts && { r: +parts[1], g: +parts[2], b: +parts[3], a: parts[4] === undefined ? 1 : +parts[4] };
  };
  const over = (top, under) => ({ r: top.r * top.a + under.r * (1 - top.a), g: top.g * top.a + under.g * (1 - top.a), b: top.b * top.a + under.b * (1 - top.a), a: 1 });
  const light = ({ r, g, b }) => [r, g, b].map((it) => it / 255).map((it) => (it <= 0.04045 ? it / 12.92 : ((it + 0.055) / 1.055) ** 2.4))
    .reduce((sum, it, at) => sum + it * [0.2126, 0.7152, 0.0722][at], 0);
  const behind = (el) => {
    const layers = [];
    for (let at = el; at; at = at.parentElement) {
      const style = getComputedStyle(at);
      if (style.backgroundImage !== 'none' || Number(style.opacity) < 1 || style.filter !== 'none' || style.mixBlendMode !== 'normal') return null;
      const paint = colour(style.backgroundColor);
      if (!paint) return null;
      if (paint.a > 0) layers.push(paint);
      if (paint.a === 1) break;
      // What is placed freely may stand over something that is no parent of it.
      if (/absolute|fixed|sticky/.test(style.position)) return null;
    }
    return layers.reverse().reduce((under, top) => over(top, under), { r: 255, g: 255, b: 255, a: 1 });
  };
  const faint = new Map();
  const walk = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
  for (let count = 0; walk.nextNode() && count < 1500; count++) {
    const el = walk.currentNode.parentElement;
    const said = flat(walk.currentNode.nodeValue);
    if (said.length < 2 || !/[\p{L}\p{N}]/u.test(said) || !shown(el) || hidden(el)) continue;
    if (el.closest('button:disabled, fieldset:disabled, [aria-disabled="true"], option, script, style')) continue;
    const style = getComputedStyle(el);
    const ink = colour(style.color);
    const paper = behind(el);
    if (!ink || !paper || style.webkitTextFillColor !== style.color || style.textShadow !== 'none') continue;
    const [a, b] = [light(over(ink, paper)), light(paper)];
    const ratio = (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    if (ratio < 3) faint.set(`${style.color} ${JSON.stringify(paper)}`, { text: said.slice(0, 60), ratio: Math.round(ratio * 10) / 10 });
  }

  const some = (all) => Array.from(new Set(all)).slice(0, MOST);
  return {
    unnamedFields: some(unnamedFields),
    unnamedControls: { count: unnamedControls.length, near: some(unnamedControls.filter(Boolean)) },
    signs: some(signs),
    mouseOnly: { count: mouseOnly.length, first: some(mouseOnly) },
    tabJumps,
    starred: some(starred),
    faint: Array.from(faint.values()).sort((a, b) => a.ratio - b.ratio).slice(0, MOST),
  };
}
