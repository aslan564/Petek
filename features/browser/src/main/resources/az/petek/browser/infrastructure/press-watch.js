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

// Watches everything a press can bring about: parts that come, go or change, requests, another address, a dialog, a window, a
// copied text, a kept value, sound, scrolling, a focus elsewhere. `known` lists what changes by itself (`moving()` of a watch
// nobody pressed anything under): a clock or a carousel is no answer to a press. `begin(selector)` starts the counting right
// before the press and `answer()` tells the first thing that happened since, or null.
(known) => {
  if (window.__petekPress) window.__petekPress.stop();
  const NOT_SEEN = ['SCRIPT', 'STYLE', 'LINK', 'META', 'TITLE', 'HEAD', 'NOSCRIPT', 'TEMPLATE'];
  const own = new Set(known || []);
  const answers = [];
  const changes = [];
  let counting = false;
  let pressed = null;
  let seenBefore = new Set();
  let valuesBefore = '';
  const seen = (el) => !!el && el.isConnected && !NOT_SEEN.includes(el.tagName) &&
    (!el.checkVisibility || el.checkVisibility({ checkVisibilityCSS: true, checkOpacity: true }));
  // Only a watch without a press learns what moves by itself: what comes while the pointer arrives is no proof of that.
  const learns = !known;
  const tell = (what, key) => {
    if (learns) own.add(key);
    else if (counting && !own.has(key) && answers.length < 5) answers.push(what);
  };
  const elementOf = (node) => (node.nodeType === Node.ELEMENT_NODE ? node : node.parentElement);
  const path = (el) => {
    const parts = [];
    for (let at = el; at && at.parentElement; at = at.parentElement) {
      parts.unshift(at.tagName + Array.prototype.indexOf.call(at.parentElement.children, at));
    }
    return parts.join('>');
  };
  // The slides of a carousel change one after the other: what moves in one of them moves in all.
  const placeOf = (el) => (el.parentElement && el.parentElement !== document.body ? `${path(el.parentElement)}>*` : path(el));
  const looksOf = (node) => (node.nodeType === Node.ELEMENT_NODE ? `${node.tagName}.${node.getAttribute('class') || ''}` : '#text');
  const keysOf = (change, el) => (change.type === 'childList'
    ? [...change.addedNodes, ...change.removedNodes].map((node) => `part ${path(el)}|${looksOf(node)}`)
    : [`look ${placeOf(el)} ${change.attributeName || ''}`]);
  const isSeen = (change) => {
    const el = elementOf(change.target);
    if (change.type !== 'childList') return seenBefore.has(el) || seen(el);
    const said = (node) => node.nodeType === Node.TEXT_NODE && node.data.trim().length > 0;
    return Array.from(change.addedNodes).some((node) => (node.nodeType === Node.ELEMENT_NODE ? seen(node) : said(node) && seen(el))) ||
      Array.from(change.removedNodes).some((node) => (node.nodeType === Node.ELEMENT_NODE ? seenBefore.has(node) : said(node) && seenBefore.has(el)));
  };
  const observer = new MutationObserver((list) => {
    for (const change of list) {
      const el = elementOf(change.target);
      if (!el || (change.type === 'attributes' && change.oldValue === change.target.getAttribute(change.attributeName))) continue;
      const keys = keysOf(change, el);
      if (learns) keys.forEach((key) => own.add(key));
      else if (counting && !keys.every((key) => own.has(key)) && changes.length < 2000) changes.push(change);
    }
  });
  const observe = (root) => {
    observer.observe(root, { subtree: true, childList: true, attributes: true, characterData: true, attributeOldValue: true });
    root.querySelectorAll('*').forEach((el) => el.shadowRoot && observe(el.shadowRoot));
  };
  observe(document);
  const EVENTS = ['scroll', 'input', 'change', 'invalid', 'play', 'copy', 'toggle', 'submit', 'focusin', 'fullscreenchange'];
  const onEvent = (event) => {
    // The press itself puts the focus on what was pressed.
    if (event.type === 'focusin' && pressed && (event.target.contains(pressed) || pressed.contains(event.target))) return;
    tell(event.type, `event ${event.type}`);
  };
  EVENTS.forEach((name) => document.addEventListener(name, onEvent, true));
  const requests = new PerformanceObserver((list) => list.getEntries().forEach((entry) => {
    tell('a request', `request ${entry.name.split('?')[0]}`);
  }));
  requests.observe({ type: 'resource' });
  const undo = [];
  // `held` calls are told and not made: a print dialog or a file window would stand in the way of the next press.
  const hook = (object, name, held) => {
    const real = object && object[name];
    if (typeof real !== 'function') return;
    const mine = function (...given) {
      tell(name, `call ${name}`);
      return held ? null : real.apply(this, given);
    };
    try {
      object[name] = mine;
      undo.push(() => { if (object[name] === mine) object[name] = real; });
    } catch (e) { /* a call that cannot be watched is not told */ }
  };
  ['open', 'print'].forEach((name) => hook(window, name, true));
  ['alert', 'confirm', 'prompt', 'fetch', 'postMessage'].forEach((name) => hook(window, name));
  hook(XMLHttpRequest.prototype, 'send');
  hook(WebSocket.prototype, 'send');
  hook(Worker.prototype, 'postMessage');
  ['share', 'sendBeacon', 'vibrate'].forEach((name) => hook(navigator, name));
  if (navigator.clipboard) ['write', 'writeText', 'read', 'readText'].forEach((name) => hook(navigator.clipboard, name));
  hook(document, 'execCommand');
  ['setItem', 'removeItem', 'clear'].forEach((name) => hook(Storage.prototype, name));
  if (window.speechSynthesis) hook(Object.getPrototypeOf(speechSynthesis), 'speak');
  ['requestFullscreen', 'scrollIntoView', 'scrollTo', 'scrollBy'].forEach((name) => hook(Element.prototype, name));
  ['scrollTo', 'scrollBy', 'scroll'].forEach((name) => hook(window, name));
  // A link made by the page to save a file, or its hidden file field.
  hook(HTMLElement.prototype, 'click');
  hook(HTMLInputElement.prototype, 'showPicker', true);
  ['clearRect', 'fillRect', 'drawImage', 'stroke', 'fill'].forEach((name) => hook(CanvasRenderingContext2D.prototype, name));
  const bare = (address) => address.replace(/#$/, '');
  const here = bare(location.href);
  const onNavigate = (event) => { if (bare(event.destination.url) !== here) tell('another address', 'address'); };
  if (window.navigation) navigation.addEventListener('navigate', onNavigate);
  const values = () => JSON.stringify(Array.from(document.querySelectorAll('input, textarea, select, details, dialog, progress, video, audio'))
    .map((el) => [el.value, el.checked, el.open, el.paused, el.type]));
  window.__petekPress = {
    moving: () => Array.from(own),
    begin: (selector) => {
      pressed = document.querySelector(selector);
      seenBefore = new Set(Array.from(document.querySelectorAll('*')).filter(seen));
      valuesBefore = values();
      observer.takeRecords();
      counting = true;
    },
    answer: () => {
      if (answers.length > 0) return answers[0];
      if (changes.splice(0).some(isSeen)) return 'the page changed';
      return values() === valuesBefore ? null : 'a field changed';
    },
    stop: () => {
      observer.disconnect();
      requests.disconnect();
      undo.forEach((back) => back());
      EVENTS.forEach((name) => document.removeEventListener(name, onEvent, true));
      if (window.navigation) navigation.removeEventListener('navigate', onNavigate);
      delete window.__petekPress;
    },
  };
}
