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
  const visible = (el) => {
    const box = el.getBoundingClientRect();
    const style = getComputedStyle(el);
    return box.width > 0 && box.height > 0 && style.visibility !== 'hidden' && style.display !== 'none';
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
  const missing = new Set();
  for (const a of document.querySelectorAll('a[href^="#"]')) {
    let id = a.getAttribute('href').slice(1);
    try { id = decodeURIComponent(id); } catch (e) { /* kept as written */ }
    if (!id || id === 'top') continue;
    // `#/orders` and `#!/orders` are addresses of a single-page application's own screens, not parts of this page.
    if (/^!?\//.test(id)) continue;
    if (!document.getElementById(id) && document.getElementsByName(id).length === 0) missing.add('#' + id);
  }
  return {
    coveredButtons: coveredButtons(),
    overlaps: overlaps(),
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
