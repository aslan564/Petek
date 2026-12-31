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

// What a visitor can check on the page without acting on it: title, main headings, description, language, images,
// visible links with their absolute address, in-page anchors that name no element, and the page's language versions
// (`hreflang`). Reads only.
() => {
  // A feed or a file the browser shows as it is has nothing of a page.
  if (!/html/i.test(document.contentType)) return null;
  const visible = (el) => {
    const box = el.getBoundingClientRect();
    const style = getComputedStyle(el);
    // A part that is folded away (a closed `details`) still has its size.
    return (!el.checkVisibility || el.checkVisibility()) && box.width > 0 && box.height > 0 && style.visibility !== 'hidden' && style.display !== 'none';
  };
  const text = (el) => (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 200);
  const meta = document.querySelector('meta[name="description" i]');
  const images = Array.from(document.images).slice(0, 300)
    .filter((img) => img.currentSrc || img.getAttribute('src'))
    .map((img) => ({
      src: img.currentSrc || img.src,
      alt: img.hasAttribute('alt') ? img.getAttribute('alt') : null,
      // An image still loading (lazy, below the fold) is not broken; one that finished without pixels is.
      loaded: !img.complete || img.naturalWidth > 0,
    }));
  const rowOf = (a) => {
    const row = a.closest('li, tr, article, [role="listitem"], [role="row"]');
    return row ? (row.innerText || '').trim().slice(0, 500) : '';
  };
  const links = Array.from(document.querySelectorAll('a[href]')).filter(visible).slice(0, 500)
    .map((a) => ({ text: text(a) || a.getAttribute('aria-label') || a.getAttribute('title') || '', url: a.href, row: rowOf(a) }));
  // What lies over the middle of a button, when it is fixed to the screen and not the button's own; null when it can be
  // pressed or stands outside the screen (undefined).
  const fixedOf = (el) => {
    for (let at = el; at && at !== document.body; at = at.parentElement) {
      if (getComputedStyle(at).position === 'fixed') return at;
    }
    return null;
  };
  const cover = (el) => {
    const box = el.getBoundingClientRect();
    const hit = document.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2);
    if (!hit) return undefined;
    if (el.contains(hit) || hit.contains(el)) return null;
    const over = fixedOf(hit);
    return over && !over.contains(el) ? over : null;
  };
  const closable = (over) => {
    const box = over.getBoundingClientRect();
    const wall = box.width >= innerWidth * 0.95 && box.height >= innerHeight * 0.95;
    return wall || over.matches('dialog, [role*="dialog"], [aria-modal="true"]') ||
      over.querySelector('dialog, [role*="dialog"], [aria-modal="true"]') !== null ||
      /cookie|consent|kuki|куки|çerez/i.test(`${over.id} ${over.className} ${over.innerText || ''}`);
  };
  const coveredButtons = () => {
    const from = [scrollX, scrollY];
    const found = [];
    const buttons = Array.from(document.querySelectorAll('button, input[type="submit"], [role="button"]'))
      .filter((el) => visible(el) && !el.disabled && !fixedOf(el)).slice(0, 100);
    for (const el of buttons) {
      let over = cover(el);
      if (over === null || (over && closable(over))) continue;
      for (const block of ['center', 'start', 'end']) {
        el.scrollIntoView({ block, behavior: 'instant' });
        over = cover(el);
        if (!over) break;
      }
      if (over && !closable(over)) found.push(text(el) || el.getAttribute('aria-label') || el.value || 'button');
    }
    scrollTo({ left: from[0], top: from[1], behavior: 'instant' });
    return found.slice(0, 10);
  };
  // Controls that lie over each other on a phone's screen, so that the middle of one answers with the other. Told only
  // when both stand still in the page's own flow and a part of the lower one is still seen: a layer, a closed menu, a
  // stack of cards, pins on a map or anything placed by script is meant to lie like that, or nobody can tell.
  const CONTROL = 'button, a[href], input:not([type="hidden"]), select, textarea, [role="button"]';
  const LAYER = 'dialog, [role*="dialog"], [aria-modal="true"], [role="menu"], [role="listbox"], [role="tooltip"], [popover]';
  const TALLEST_BUTTON = 100;
  const up = (el) => {
    const chain = [];
    for (let at = el; at && at !== document.body && at !== document.documentElement; at = at.parentElement) chain.push(at);
    return chain;
  };
  const standsStill = (el, moving) => {
    if (el.disabled || el.matches('[tabindex="-1"], [type="file"], [type="range"]')) return false;
    if (el.closest(`svg, map, [inert], [aria-hidden="true"], ${LAYER}`)) return false;
    return up(el).every((at) => {
      const style = getComputedStyle(at);
      const byScript = ['left', 'top', 'right', 'bottom', 'transform', 'translate'].some((name) => at.style.getPropertyValue(name));
      return !byScript && style.position !== 'fixed' && style.position !== 'sticky' && Number(style.opacity) > 0.1 &&
        style.pointerEvents !== 'none' && !(Number(style.zIndex) < 0) && !moving.some((it) => it === at || el.contains(it));
    });
  };
  // Inside a part that scrolls or cuts off its content, where another place of it may show the control freely.
  const cutOff = (el, other) => up(el).some((at) => {
    if (at === el || at.contains(other)) return false;
    const style = getComputedStyle(at);
    return style.overflowX !== 'visible' || style.overflowY !== 'visible' || style.clipPath !== 'none';
  });
  const nameOf = (el) => (text(el) || el.getAttribute('aria-label') || el.getAttribute('title') || el.getAttribute('placeholder') ||
    (el.matches('[type="submit"], [type="button"], [type="reset"]') ? el.value : '') || el.getAttribute('name') ||
    el.tagName.toLowerCase()).slice(0, 80);
  const shared = (a, b) =>
    Math.max(0, Math.min(a.right, b.right) - Math.max(a.left, b.left)) * Math.max(0, Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top));
  const overlaps = () => {
    if (innerWidth > 480) return [];
    const moving = document.getAnimations().filter((it) => it.playState === 'running' && it.effect && it.effect.target)
      .map((it) => it.effect.target);
    const controls = Array.from(document.querySelectorAll(CONTROL)).slice(0, 400)
      // A link broken over two lines has a box that others share without touching it.
      .filter((el) => visible(el) && el.getClientRects().length === 1)
      .map((el) => ({ el, box: el.getBoundingClientRect() }))
      .filter((it) => it.box.height <= TALLEST_BUTTON);
    const over = (low, high) => {
      const common = shared(low.box, high.box);
      const lowArea = low.box.width * low.box.height;
      const both = lowArea + high.box.width * high.box.height - common;
      return common >= lowArea / 2 && common / both <= 0.8;
    };
    const from = [scrollX, scrollY];
    const found = [];
    for (const low of controls) {
      const near = controls.filter((it) => it !== low && !it.el.contains(low.el) && !low.el.contains(it.el) && over(low, it));
      if (near.length === 0 || !standsStill(low.el, moving)) continue;
      scrollTo({ left: from[0], top: Math.max(0, from[1] + low.box.top - innerHeight / 2), behavior: 'instant' });
      const box = low.el.getBoundingClientRect();
      const at = (x, y) => document.elementFromPoint(box.left + x, box.top + y);
      const hit = at(box.width / 2, box.height / 2);
      const high = near.find((it) => hit && it.el === hit.closest(CONTROL));
      if (!high || !standsStill(high.el, moving) || cutOff(low.el, high.el) || cutOff(high.el, low.el)) continue;
      if (low.el.href && low.el.href === high.el.href) continue;
      const seen = [3, box.width / 2, box.width - 3].some((x) => [3, box.height / 2, box.height - 3].some((y) => {
        const there = at(x, y);
        return there && low.el.contains(there);
      }));
      if (seen) found.push({ name: nameOf(low.el), over: nameOf(high.el) });
    }
    scrollTo({ left: from[0], top: from[1], behavior: 'instant' });
    return found.slice(0, 10);
  };
  // What the parts around a box leave to be seen of it; with [scrolled], once whatever scrolls is scrolled to it.
  const shownPart = (box, el, scrolled = false) => {
    const part = { left: box.left, top: box.top, right: box.right, bottom: box.bottom };
    // Nothing scrolls to what lies before the start of a part, such as a menu that waits on its left.
    const pass = (start, end, how, size, before, from, to) => {
      const reached = scrolled && /auto|scroll/.test(how) && size >= 12 && part[end] - part[start] >= 6 && part[end] - from + before >= 6;
      part[start] = reached ? from : Math.max(part[start], from);
      part[end] = reached ? to : Math.min(part[end], to);
    };
    for (const at of up(el)) {
      const style = getComputedStyle(at);
      if (style.overflowX === 'visible' && style.overflowY === 'visible') continue;
      const edge = at.getBoundingClientRect();
      pass('left', 'right', style.overflowX, at.clientWidth, at.scrollLeft, edge.left, edge.right);
      pass('top', 'bottom', style.overflowY, at.clientHeight, at.scrollTop, edge.top, edge.bottom);
    }
    return part;
  };
  // Texts drawn over each other, so that neither can be read. Only what the page's own flow puts there
  // is told, and only the part of a text that is really shown counts (a long name may be cut off by its box).
  const MAX_TEXTS = 900;
  const textOverlaps = () => {
    const moving = document.getAnimations().filter((it) => it.playState === 'running' && it.effect && it.effect.target)
      .map((it) => it.effect.target);
    const size = (box) => Math.max(0, box.right - box.left) * Math.max(0, box.bottom - box.top);
    const texts = [];
    const walk = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    while (walk.nextNode() && texts.length < MAX_TEXTS) {
      const node = walk.currentNode;
      const el = node.parentElement;
      const said = node.nodeValue.replace(/\s+/g, ' ').trim();
      if (said.length < 2 || !visible(el) || el.closest('pre, code, textarea, select, option, script, style, [contenteditable]')) continue;
      const range = document.createRange();
      range.selectNodeContents(node);
      for (const box of range.getClientRects()) {
        const part = shownPart(box, el);
        if (part.right - part.left > 6 && part.bottom - part.top > 6 && part.left >= 0 && part.left < innerWidth) texts.push({ el, said, part });
      }
    }
    const found = new Map();
    for (let i = 0; i < texts.length; i++) {
      for (let j = i + 1; j < texts.length; j++) {
        const [a, b] = [texts[i], texts[j]];
        if (a.el === b.el || a.el.contains(b.el) || b.el.contains(a.el)) continue;
        const common = shared(a.part, b.part);
        const wide = Math.min(a.part.right, b.part.right) - Math.max(a.part.left, b.part.left);
        const high = Math.min(a.part.bottom, b.part.bottom) - Math.max(a.part.top, b.part.top);
        if (common === 0 || wide <= 6 || high <= 6 || common < 0.3 * Math.min(size(a.part), size(b.part))) continue;
        if (!standsStill(a.el, moving) || !standsStill(b.el, moving)) continue;
        const one = a.said.slice(0, 60);
        const other = b.said.slice(0, 60);
        if (one !== other) found.set(`${one}\n${other}`, { name: one, over: other });
      }
    }
    // A button painted over the end of a text: its box hides the letters, though the two texts do not meet.
    const from = [scrollX, scrollY];
    const painted = Array.from(document.querySelectorAll(CONTROL)).slice(0, 400).filter((el) => {
      const [, alpha] = /^rgba?\([^)]*?(?:[,/]\s*([\d.]+))?\)$/.exec(getComputedStyle(el).backgroundColor.replace(/^rgb\(.*/, 'rgba(0, 0, 0 / 1)')) || [];
      return text(el) && visible(el) && el.getClientRects().length === 1 && Number(alpha) > 0.5 &&
        el.getBoundingClientRect().height <= TALLEST_BUTTON;
    });
    for (const button of painted) {
      const box = button.getBoundingClientRect();
      for (const { el, said, part } of texts) {
        const wide = Math.min(part.right, box.right) - Math.max(part.left, box.left);
        const high = Math.min(part.bottom, box.bottom) - Math.max(part.top, box.top);
        if (wide <= 8 || high < (part.bottom - part.top) / 2 || button.contains(el)) continue;
        if (!standsStill(el, moving) || !standsStill(button, moving)) continue;
        scrollTo({ left: from[0], top: Math.max(0, from[1] + box.top - innerHeight / 2), behavior: 'instant' });
        const now = button.getBoundingClientRect();
        const x = Math.max(part.left, box.left) + wide / 2;
        const hit = document.elementFromPoint(x, now.top - box.top + Math.max(part.top, box.top) + high / 2);
        scrollTo({ left: from[0], top: from[1], behavior: 'instant' });
        const one = said.slice(0, 60);
        const other = text(button).slice(0, 60);
        if (hit && button.contains(hit) && one !== other) found.set(`${one}\n${other}`, { name: one, over: other });
      }
    }
    return Array.from(found.values()).slice(0, 5);
  };
  // Whether the dots of [at] leave at most three letters of a text that begins it: "Sid…" names nothing to anybody.
  const LEFT_OF_TEXT = 3;
  // Three signs of these are a word or more.
  const WORD_SIGNS = /[\p{Script=Han}\p{Script=Hiragana}\p{Script=Katakana}\p{Script=Hangul}]/u;
  // Measured once for each text, however many boxes lie around it.
  const widths = new Map();
  const hasWidth = (node) => {
    if (!widths.has(node)) {
      const range = document.createRange();
      range.selectNodeContents(node);
      widths.set(node, /\S/.test(node.nodeValue) && range.getBoundingClientRect().width > 0);
    }
    return widths.get(node);
  };
  const firstTexts = new Map();
  const firstText = (at) => {
    if (!firstTexts.has(at)) {
      const walk = document.createTreeWalker(at, NodeFilter.SHOW_TEXT);
      while (walk.nextNode()) {
        if (hasWidth(walk.currentNode)) break;
      }
      firstTexts.set(at, walk.currentNode);
    }
    return firstTexts.get(at);
  };
  const squeezed = (node, said, line, at, style, edge) => {
    if (said.length <= LEFT_OF_TEXT + 1 || WORD_SIGNS.test(said.slice(0, LEFT_OF_TEXT + 1)) || firstText(at) !== node) return false;
    const start = node.nodeValue.search(/\S/);
    const range = document.createRange();
    range.setStart(node, start);
    range.setEnd(node, start + LEFT_OF_TEXT + 1);
    const letters = range.getBoundingClientRect();
    // The dots take more room than this in every font, so what is told here is really gone.
    const dots = parseFloat(style.fontSize) / 2;
    const inset = (side) => parseFloat(style[`padding${side}`]) + parseFloat(style[`border${side}Width`]);
    // The dots stand where the box ends, so a text that runs the other way (a path in a box from right to left) loses its
    // beginning and keeps the rest: that is no text squeezed to its first letters.
    return style.direction === 'rtl'
      ? edge.left - line.left > 5 && line.right - letters.right < 2 && letters.left - dots < edge.left + inset('Left')
      : line.right - edge.right > 5 && letters.left - line.left < 2 && letters.right + dots > edge.right - inset('Right');
  };
  // Texts cut in the middle by a box that hides the rest without a sign ("…") and without a way to scroll to it, and those
  // whose sign leaves next to nothing of them.
  const clippedTexts = () => {
    const moving = document.getAnimations().filter((it) => it.playState === 'running' && it.effect && it.effect.target)
      .map((it) => it.effect.target);
    // A menu that is shut keeps its words, squeezed to nothing or beside the screen. Whether something lies over them
    // is not asked: a link over a whole card hides nothing.
    const canBeSeen = (box, el) => {
      const part = shownPart(box, el, true);
      return Math.min(part.right, innerWidth) - Math.max(part.left, 0) >= 6 && part.bottom - part.top >= 6;
    };
    const found = new Set();
    const walk = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    for (let count = 0; walk.nextNode() && count < MAX_TEXTS; count++) {
      const node = walk.currentNode;
      const el = node.parentElement;
      const said = node.nodeValue.replace(/\s+/g, ' ').trim();
      if (said.length < 2 || !visible(el) || el.closest('pre, code, textarea, select, option, script, style, [contenteditable]')) continue;
      const range = document.createRange();
      range.selectNodeContents(node);
      const lines = Array.from(range.getClientRects());
      // One answer for all lines of a text: it is asked about its first one alone.
      const known = new Map();
      const shortened = (at, style, edge) => {
        if (!known.has(at)) known.set(at, squeezed(node, said, lines[0], at, style, edge));
        return known.get(at);
      };
      const cut = lines.some((box) => {
        if (box.width < 12 || box.height < 6) return false;
        for (const at of up(el)) {
          const style = getComputedStyle(at);
          if (style.overflowX === 'auto' || style.overflowX === 'scroll') return false;
          if (style.overflowX === 'visible') continue;
          const edge = at.getBoundingClientRect();
          if (style.webkitLineClamp !== 'none') return false;
          if (style.textOverflow !== 'clip') {
            // The sign tells that a text goes on, but not that a button behind it is gone, nor a text squeezed to nothing.
            if (edge.width < 12) {
              // Missed is a word in its own row; a menu folded as a whole has many rows, or none, around its words.
              const row = up(at).find((it) => it.getBoundingClientRect().width >= 12);
              return style.position !== 'absolute' && box.width > 30 && !!row &&
                row.getBoundingClientRect().height <= 4 * box.height && canBeSeen(row.getBoundingClientRect(), row);
            }
            if (shortened(at, style, edge)) return canBeSeen(edge, at);
            const control = el.closest(CONTROL);
            const all = Array.from(at.querySelectorAll(CONTROL)).filter(visible);
            if (!control || !at.contains(control) || all.length < 2 || all[0] === control) return false;
          }
          const high = Math.min(edge.bottom, box.bottom) - Math.max(edge.top, box.top);
          const seen = Math.min(edge.right, box.right) - Math.max(edge.left, box.left);
          if (high < box.height / 2 || seen < 6) return false;
          if (box.right - edge.right > 5 || edge.left - box.left > 5) return canBeSeen(box, el);
        }
        return false;
      });
      if (cut && standsStill(el, moving)) found.add(said.slice(0, 80));
    }
    return Array.from(found).slice(0, 10);
  };
  const missing = new Set();
  for (const a of document.querySelectorAll('a[href^="#"]')) {
    let id = a.getAttribute('href').slice(1);
    try { id = decodeURIComponent(id); } catch (e) { /* kept as written */ }
    if (!id || id === 'top') continue;
    // `#/orders` and `#!/orders` are addresses of a single-page application's own screens, not parts of this page.
    if (/^!?\//.test(id)) continue;
    // Texts written by users often have their ids marked (`user-content-…`), and the page's script finds them.
    const known = [id, `user-content-${id}`].some((one) => document.getElementById(one) || document.getElementsByName(one).length > 0);
    if (!known) missing.add('#' + id);
  }
  return {
    sizedForPhones: /width|initial-scale/i.test(document.querySelector('meta[name="viewport" i]')?.getAttribute('content') || ''),
    coveredButtons: coveredButtons(),
    overlaps: overlaps(),
    textOverlaps: textOverlaps(),
    clippedTexts: clippedTexts(),
    title: document.title || '',
    headings: Array.from(document.querySelectorAll('h1')).filter(visible).map(text).filter((t) => t.length > 0),
    description: meta ? (meta.getAttribute('content') || '') : null,
    language: document.documentElement.getAttribute('lang'),
    images,
    links,
    missingAnchors: Array.from(missing),
    alternates: Array.from(document.querySelectorAll('link[rel~="alternate" i][hreflang]')).slice(0, 60)
      .map((l) => ({ language: (l.getAttribute('hreflang') || '').trim(), url: l.href }))
      .filter((a) => a.language && a.url),
  };
}
