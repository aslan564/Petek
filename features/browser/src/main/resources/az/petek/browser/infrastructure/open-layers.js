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

// Opens, one after another, what the page itself says opens a menu, a list or a dialog (`aria-haspopup`, `aria-expanded`,
// `summary`, a named popover) and closes it again; returns `[{name, side, px}]` for each that lies partly outside the
// screen where nobody can scroll to it: left of it, above the page, or right of it. The caller holds back what would write.
async () => {
  const OPENERS = '[aria-haspopup]:not([aria-haspopup="false"]), [aria-expanded="false"], summary, [popovertarget], ' +
    '[data-toggle="dropdown"], [data-bs-toggle="dropdown"], [data-toggle="modal"], [data-bs-toggle="modal"]';
  const MOST = 8;
  const pause = (ms) => new Promise((done) => setTimeout(done, ms));
  const shown = (el) => (!el.checkVisibility || el.checkVisibility({ checkVisibilityCSS: true, checkOpacity: true }));
  const large = (el) => {
    const box = el.getBoundingClientRect();
    return box.width > 20 && box.height > 10;
  };
  const all = () => new Set(Array.from(document.body.querySelectorAll('*')).filter((el) => shown(el) && large(el)));
  const nameOf = (el) => (el.innerText || el.getAttribute('aria-label') || el.getAttribute('title') || '').replace(/\s+/g, ' ').trim().slice(0, 40);
  const from = [scrollX, scrollY];
  const here = location.href;
  const found = [];
  const openers = Array.from(document.querySelectorAll(OPENERS))
    .filter((el) => shown(el) && large(el) && !el.disabled && !(el.href && !el.getAttribute('href').startsWith('#')) && !(el.type === 'submit' && el.form && !el.hasAttribute('popovertarget')))
    .slice(0, MOST);
  for (const opener of openers) {
    if (!opener.isConnected || !shown(opener) || location.href !== here) continue;
    opener.scrollIntoView({ block: 'center', behavior: 'instant' });
    const box = opener.getBoundingClientRect();
    // An opener that is itself outside is another matter.
    if (box.left < 0 || box.right > innerWidth) continue;
    const before = all();
    opener.click();
    await pause(400);
    const fresh = Array.from(all()).filter((el) => !before.has(el));
    const layers = fresh.filter((el) => !fresh.includes(el.parentElement) && !el.contains(opener));
    for (const layer of layers) {
      const at = layer.getBoundingClientRect();
      const inFlow = getComputedStyle(layer).position === 'static' || getComputedStyle(layer).position === 'relative';
      if (inFlow || at.right <= 0 || at.left >= innerWidth || at.width > innerWidth * 3) continue;
      const wide = Math.round(at.right - innerWidth);
      const sides = [['left', Math.round(-at.left)], ['top', Math.round(-(at.top + scrollY))], ['right', wide]];
      const out = sides.find(([, px]) => px > 5);
      if (out) {
        found.push({ name: nameOf(opener) || opener.tagName.toLowerCase(), side: out[0], px: out[1] });
        break;
      }
    }
    (document.activeElement || document.body).dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    if (opener.isConnected && (opener.getAttribute('aria-expanded') === 'true' || (opener.parentElement && opener.parentElement.open))) opener.click();
    document.body.click();
    await pause(100);
  }
  scrollTo({ left: from[0], top: from[1], behavior: 'instant' });
  return found;
}
