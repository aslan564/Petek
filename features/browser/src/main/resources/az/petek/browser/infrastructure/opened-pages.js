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

// The page that can be timed now, as `page-watch.js` kept it: `{url, status, ttfb, ...}` of the document once it
// has loaded, `{url, settled}` of the last change of screen once it went quiet, both in `ready`; `take: true` also
// forgets what it returns, `screens: false` leaves the change of screen out. `acting` says the tester is about to
// act on the page, which it does on a page it can use: then a screen counts as quiet at once. A screen is settled
// at the last change of its content that follows the change of address without a pause; time spent on the page's
// own calls is no pause, and what comes after one (a clock, news from the server) is not the screen opening.
({ acting, screens, take }) => {
  const PAUSE_MS = 500;
  const pages = window.__petekPages;
  if (!pages || !/^https?:$/.test(location.protocol)) return [];
  const ms = (value) => (typeof value === 'number' && value > 0 ? Math.round(value) : null);
  const ready = [];
  const navigation = performance.getEntriesByType('navigation')[0];
  if (!pages.loaded && navigation && navigation.loadEventEnd > 0) {
    ready.push({
      url: navigation.name,
      status: navigation.responseStatus || null,
      ttfb: ms(navigation.responseStart),
      domContentLoaded: ms(navigation.domContentLoadedEventEnd),
      load: ms(navigation.loadEventEnd),
      largestPaint: ms(pages.largest),
      layoutShift: Math.round(pages.shift * 1000) / 1000,
    });
    if (take) pages.loaded = true;
  }
  const screen = pages.screen;
  if (screen && screens) {
    let reached = screen.from;
    let settled = null;
    const spans = [
      ...screen.changes.map(([from, to]) => ({ from, to, change: true })),
      ...screen.calls.map(([from, to]) => ({ from, to, change: false })),
    ].sort((a, b) => a.from - b.from);
    for (const span of spans) {
      if (span.from - reached > PAUSE_MS) break;
      reached = Math.max(reached, span.to);
      if (span.change) settled = Math.max(settled || 0, span.to);
    }
    const quiet = acting || performance.now() - reached > PAUSE_MS;
    if (quiet && settled !== null) ready.push({ url: screen.url, settled: Math.round(settled - screen.from) });
    // Nothing changed on the page: another address of the same screen.
    if (take && quiet) {
      screen.stop();
      pages.screen = null;
    }
  }
  return ready;
}
