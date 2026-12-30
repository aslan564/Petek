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
      /cookie|consent|kuki/i.test(`${over.id} ${over.className} ${over.innerText || ''}`);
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
