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

// Runs in every page before the site's own scripts and keeps what `opened-pages.js` reads: the largest paint and the
// layout shift of the document, and the last change of screen inside a single-page application. A change of screen is
// another path (or `#/route`) without another document, told by the browser's own navigation API; a browser without
// that API only loses these. Listens only: nothing of the page or of its scripts is replaced or changed.
(() => {
  if (window !== window.top || window.__petekPages) return;
  const MAX_SPANS = 200;
  const JOIN_MS = 100;
  const pages = { loaded: false, largest: null, shift: 0, screen: null };
  Object.defineProperty(window, '__petekPages', { value: pages, enumerable: false });

  const watch = (type, seen) => {
    try {
      const observer = new PerformanceObserver((list) => list.getEntries().forEach(seen));
      observer.observe({ type, buffered: true });
      return observer;
    } catch (e) {
      return null;
    }
  };
  watch('largest-contentful-paint', (entry) => {
    pages.largest = entry.renderTime || entry.loadTime || entry.startTime;
  });
  watch('layout-shift', (entry) => {
    if (!entry.hadRecentInput) pages.shift += entry.value;
  });

  if (!window.navigation) return;
  const route = () => location.pathname + (/^#!?\//.test(location.hash) ? location.hash.split('?')[0] : '');
  let shown = route();
  let stop = () => {};
  window.navigation.addEventListener('currententrychange', () => {
    if (route() === shown) return;
    shown = route();
    stop();
    const screen = { url: location.href, from: performance.now(), changes: [], calls: [] };
    // One span for changes close to each other, so a page that redraws all the time stays small.
    const changed = () => {
      const now = performance.now();
      const last = screen.changes[screen.changes.length - 1];
      if (last && now - last[1] <= JOIN_MS) last[1] = now;
      else if (screen.changes.length < MAX_SPANS) screen.changes.push([now, now]);
    };
    const content = new MutationObserver(changed);
    content.observe(document, { childList: true, characterData: true, subtree: true });
    const calls = watch('resource', (entry) => {
      if (entry.startTime >= screen.from && screen.calls.length < MAX_SPANS) screen.calls.push([entry.startTime, entry.responseEnd]);
    });
    stop = () => {
      content.disconnect();
      if (calls) calls.disconnect();
    };
    screen.stop = stop;
    pages.screen = screen;
  });
})();
