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

// Watches what a press can bring about inside a page: parts that come, go or change, another address, a window, a copied or
// kept value, sound, scrolling, a question to the browser, a focus elsewhere. Requests are seen outside of it. `known` lists what
// changes by itself (`moving()` of a watch nobody pressed anything under): a clock or a carousel is no answer to a press.
// `begin(selector)` starts the counting right before the press and `answer()` tells the first thing that happened since, or null; `maybe()` says
// whether something known came right with the press, which may have been its doing.
(known) => {
  if (window.__petekPress) window.__petekPress.stop();
  const NOT_SEEN = ['SCRIPT', 'STYLE', 'LINK', 'META', 'TITLE', 'HEAD', 'NOSCRIPT', 'TEMPLATE'];
  const own = new Set(known || []);
  const answers = [];
  const changes = [];
  // Whether something that also comes by itself came right with the press: that may have been the button's doing.
  let maybe = false;
  let pressedAt = -1;
  const AT_ONCE = 100;
  const withThePress = () => counting && pressedAt >= 0 && performance.now() - pressedAt < AT_ONCE;
  const onPress = () => { pressedAt = performance.now(); };
  ['pointerdown', 'click'].forEach((name) => window.addEventListener(name, onPress, true));
  let counting = false;
  let pressed = null;
  let seenBefore = new Set();
  let valuesBefore = '';
  const seen = (el) => !!el && el.isConnected && !NOT_SEEN.includes(el.tagName) &&
    (!el.checkVisibility || el.checkVisibility({ checkVisibilityCSS: true, checkOpacity: true }));
  // Only a watch without a press learns what moves by itself: what comes while the pointer arrives is no proof of that.
  const learns = !known;
  const MOST = 4000;
  const cut = (key) => (key.length > 400 ? key.slice(0, 400) : key);
  const learn = (key) => { if (own.size < MOST) own.add(cut(key)); };
  const tell = (what, key) => {
    if (learns) learn(key);
    else if (own.has(cut(key))) maybe = maybe || withThePress();
    else if (counting && answers.length < 5) answers.push(what);
  };
  const elementOf = (node) => (node.nodeType === Node.ELEMENT_NODE ? node : node.parentElement);
  const path = (el) => {
    const parts = [];
    for (let at = el; at && at.parentElement; at = at.parentElement) {
      parts.unshift(at.tagName + ':' + Array.prototype.indexOf.call(at.parentElement.children, at));
    }
    return parts.join('>');
  };
  // The slides of a carousel change one after the other: what moves in one of them moves in all.
  const placeOf = (el) => (el.parentElement && el.parentElement !== document.body && el.parentElement.children.length > 1 &&
    Array.from(el.parentElement.children).every((one) => one.tagName === el.tagName) ? `${path(el.parentElement)}>*` : path(el));
  const looksOf = (node) => (node.nodeType === Node.ELEMENT_NODE ? `${node.tagName}.${node.getAttribute('class') || ''}` : '#text');
  // What a part says tells one notice from another where notices come by themselves; a number in it does not.
  const saysOf = (node) => (node.textContent || '').slice(0, 200).replace(/\d+/g, '#').replace(/\s+/g, ' ').trim().slice(0, 60);
  const keysOf = (change, el) => (change.type === 'childList'
    ? [...change.addedNodes, ...change.removedNodes].map((node) => `part ${path(el)}|${looksOf(node)}|${saysOf(node)}`)
    : [`look ${placeOf(el)} ${change.attributeName || ''}`]);
  // The ring a pressed button draws around the pointer comes with every press, whatever the button does. A sign that stood in it
  // before and is gone was swapped for another.
  const isRipple = (change) => pressed && change.type === 'childList' && pressed.contains(change.target) &&
    !Array.from(change.removedNodes).some((node) => seenBefore.has(node)) &&
    [...change.addedNodes, ...change.removedNodes].every((node) => !(node.textContent || '').trim() &&
      !(node.querySelector && (node.matches('svg, img') || node.querySelector('svg, img'))));
  // A clock goes on whatever is pressed: the same words with another number.
  const words = (nodes) => Array.from(nodes).map((node) => (node.nodeType === Node.TEXT_NODE ? node.data.replace(/\d+/g, '#') : '<>')).join('');
  const isTick = (change) => (change.type === 'characterData' ? change.oldValue.replace(/\d+/g, '#') === change.target.data.replace(/\d+/g, '#')
    : change.type === 'childList' && !words(change.addedNodes).includes('<>') && words(change.addedNodes) === words(change.removedNodes));
  // What the pressed button only wears while it is held down is no answer; what it keeps is.
  const wornBefore = new Map();
  const isSeen = (change) => {
    const el = elementOf(change.target);
    if (change.type === 'attributes' && change.target === pressed &&
      (pressed.getAttribute(change.attributeName) || '') === (wornBefore.get(change.attributeName) || '')) return false;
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
      if (learns) keys.forEach(learn);
      else if (keys.every((key) => own.has(cut(key)))) maybe = maybe || (withThePress() && !isTick(change));
      else if (counting && !isRipple(change) && changes.length < 2000) changes.push(change);
    }
  });
  const observe = (root) => {
    observer.observe(root, { subtree: true, childList: true, attributes: true, characterData: true, attributeOldValue: true, characterDataOldValue: true });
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
  hook(window, 'postMessage');
  hook(WebSocket.prototype, 'send');
  hook(Worker.prototype, 'postMessage');
  ['share', 'vibrate', 'getBattery', 'requestMIDIAccess'].forEach((name) => hook(navigator, name));
  if (navigator.clipboard) ['write', 'writeText', 'read', 'readText'].forEach((name) => hook(navigator.clipboard, name));
  hook(document, 'execCommand');
  // The browser asks the person first, in a window no script sees.
  if (navigator.geolocation) ['getCurrentPosition', 'watchPosition'].forEach((name) => hook(navigator.geolocation, name, true));
  if (window.Notification) hook(Notification, 'requestPermission');
  if (navigator.mediaDevices) ['getUserMedia', 'getDisplayMedia'].forEach((name) => hook(navigator.mediaDevices, name));
  if (window.AudioScheduledSourceNode) hook(AudioScheduledSourceNode.prototype, 'start');
  if (window.HTMLMediaElement) hook(HTMLMediaElement.prototype, 'play');
  // What the browser asks the person, or does for them, in a window of its own.
  ['showOpenFilePicker', 'showSaveFilePicker', 'showDirectoryPicker'].forEach((name) => hook(window, name));
  if (navigator.credentials) ['get', 'create'].forEach((name) => hook(navigator.credentials, name));
  for (const device of ['bluetooth', 'usb', 'serial', 'hid']) hook(navigator[device], device === 'usb' || device === 'bluetooth' || device === 'hid' ? 'requestDevice' : 'requestPort');
  for (const [name, does] of [['PaymentRequest', 'show'], ['EyeDropper', 'open'], ['SpeechRecognition', 'start'], ['webkitSpeechRecognition', 'start'],
    ['HTMLVideoElement', 'requestPictureInPicture'], ['BroadcastChannel', 'postMessage'], ['IDBObjectStore', 'put'], ['IDBObjectStore', 'add'],
    ['IDBObjectStore', 'delete']]) if (window[name]) hook(window[name].prototype, does);
  if (window.speechSynthesis) hook(Object.getPrototypeOf(speechSynthesis), 'speak');
  ['requestFullscreen', 'scrollIntoView', 'scrollTo', 'scrollBy'].forEach((name) => hook(Element.prototype, name));
  ['scrollTo', 'scrollBy', 'scroll'].forEach((name) => hook(window, name));
  // A link made by the page to save a file, or its hidden file field.
  hook(HTMLElement.prototype, 'click');
  const onClick = (event) => { if (!event.isTrusted && event.target.closest && event.target.closest('a[download]')) tell('a file', 'file'); };
  window.addEventListener('click', onClick, true);
  hook(HTMLInputElement.prototype, 'showPicker', true);
  const bare = (address) => address.replace(/#$/, '');
  const here = bare(location.href);
  // Led to where one is already, a page has nothing to show: such a button is not dead. `#` alone leads nowhere.
  const onNavigate = (event) => {
    if (bare(event.destination.url) !== here) tell('another address', 'address');
    else if (counting && !event.destination.url.endsWith('#')) maybe = true;
  };
  if (window.navigation) navigation.addEventListener('navigate', onNavigate);
  const values = () => JSON.stringify(Array.from(document.querySelectorAll('input, textarea, select, details, dialog, progress, video, audio'))
    .map((el) => [el.value, el.checked, el.open, el.paused, el.type]));
  // What the page keeps, by name: a chosen language or look may show only on the next page.
  const kept = () => {
    const all = new Map();
    try {
      for (const store of [localStorage, sessionStorage]) for (const name of Object.keys(store)) all.set(`kept ${name}`, store.getItem(name));
      document.cookie.split('; ').forEach((one) => all.set(`cookie ${one.split('=')[0]}`, one));
    } catch (e) { /* a page without a site of its own keeps nothing */ }
    return all;
  };
  let keptBefore = kept();
  const keptAnew = () => {
    const now = kept();
    return [...new Set([...now.keys(), ...keptBefore.keys()])].filter((name) => now.get(name) !== keptBefore.get(name));
  };
  // The parts that change by themselves: one within a line moves the rest of the line.
  const movingParts = () => {
    const places = Array.from(own).map((key) => /^(?:part|look) ([^\s|>]+:\d+(?:>[^\s|>]+:\d+)*)/.exec(key)).filter(Boolean).map((found) => found[1]);
    return [...new Set(places)]
      .map((place) => place.split('>').reduce((at, part) => at && at.children[Number(part.split(':').pop())], document.documentElement))
      .map((el) => { while (el && el.parentElement && getComputedStyle(el).display.startsWith('inline')) el = el.parentElement; return el; })
      .filter((el) => el && el !== document.body);
  };
  // As wide as such a part, as the next slide may be longer, but only as high as what stands in it: notices come up in a part
  // as large as the screen.
  const shownIn = (el) => {
    const texts = Array.from(el.childNodes).filter((node) => node.nodeType === Node.TEXT_NODE && node.data.trim()).map((node) => {
      const range = document.createRange();
      range.selectNodeContents(node);
      return range.getBoundingClientRect();
    });
    const parts = Array.from(el.children).filter(seen).map((child) => child.getBoundingClientRect());
    const box = el.getBoundingClientRect();
    // A large part with nothing in it is where notices come up, not something that moves.
    if (el.children.length === 0) return texts.length === 0 && !el.matches('canvas, video, img, svg') && box.width * box.height > innerWidth * innerHeight / 4 ? [] : [box];
    const within = [...texts, ...parts].filter((one) => one.width > 0 && one.height > 0);
    if (within.length === 0) return [];
    const top = Math.min(...within.map((one) => one.y));
    return [{ x: box.x, y: top, width: box.width, height: Math.max(...within.map((one) => one.y + one.height)) - top }];
  };
  // A part that is there but shows nothing yet: folded up to no height, drawn to nothing, or put beside the screen.
  const isOpen = (el) => {
    const box = el.getBoundingClientRect();
    return box.width >= 2 && box.height >= 2 && box.right + scrollX > 0 && box.bottom + scrollY > 0;
  };
  // Words a style puts before or after a part, as a hint does: no part of the page itself.
  const hintsOf = (el) => ['::before', '::after'].map((which) => {
    const style = getComputedStyle(el, which);
    if (!/[\p{L}\d]/u.test(style.content.replace(/^(none|normal)$/, '')) || style.display === 'none' || style.visibility === 'hidden' || Number(style.opacity) < 0.1) return '';
    return style.transform === 'matrix(0, 0, 0, 0, 0, 0)' ? '' : style.content;
  }).join('|');
  const nearest = (el) => {
    const near = [el, ...Array.from(el.querySelectorAll('*')).slice(0, 20)];
    for (let at = el.parentElement, up = 0; at && up < 3; at = at.parentElement, up++) near.push(at);
    return near;
  };
  let coming = null;
  let openBefore = new Set();
  let hintsBefore = '';
  let aroundIt = [];
  window.__petekPress = {
    moving: () => { keptAnew().forEach(learn); return Array.from(own); },
    boxes: () => movingParts().flatMap(shownIn).map((box) => [box.x, box.y, box.width, box.height]),
    // The pointer comes: `shown` tells whether that alone brought up something, as over a menu.
    comes: (selector) => {
      coming = document.querySelector(selector);
      openBefore = new Set(Array.from(document.querySelectorAll('*')).filter((el) => seen(el) && isOpen(el)));
      hintsBefore = coming ? nearest(coming).map(hintsOf).join() : '';
      aroundIt = [];
      for (let at = coming; at && at !== document.body; at = at.parentElement) {
        const box = at.getBoundingClientRect();
        if (at !== coming && box.width * box.height > innerWidth * innerHeight / 2) break;
        aroundIt.push([box.x, box.y, box.width, box.height]);
      }
    },
    // The control and what it stands in, as they were before the pointer came: such a row is coloured under it.
    around: () => aroundIt,
    shown: () => {
      const parts = movingParts();
      if (coming && coming.isConnected && nearest(coming).map(hintsOf).join() !== hintsBefore) return true;
      return Array.from(document.querySelectorAll('*'))
        .some((el) => seen(el) && isOpen(el) && (el.textContent.trim() || el.matches('img, svg, canvas')) && !openBefore.has(el) && !parts.some((part) => part.contains(el)));
    },
    begin: (selector) => {
      pressed = document.querySelector(selector);
      seenBefore = new Set(Array.from(document.querySelectorAll('*')).filter(seen));
      valuesBefore = values();
      keptBefore = kept();
      Array.from(pressed ? pressed.attributes : []).forEach((one) => wornBefore.set(one.name, one.value));
      maybe = false;
      pressedAt = -1;
      // One wanted before the press is none of the button's.
      window.__petekWanted = false;
      observer.takeRecords();
      counting = true;
    },
    answer: () => {
      if (answers.length > 0) return answers[0];
      if (window.__petekWanted) return 'a call';
      // One not to be seen yet is looked at again: a notice may fade in.
      if (changes.some(isSeen)) return 'the page changed';
      if (values() !== valuesBefore) return 'a field changed';
      return keptAnew().some((name) => !own.has(cut(name))) ? 'something was kept' : null;
    },
    maybe: () => maybe,
    stop: () => {
      observer.disconnect();
      undo.forEach((back) => back());
      EVENTS.forEach((name) => document.removeEventListener(name, onEvent, true));
      if (window.navigation) navigation.removeEventListener('navigate', onNavigate);
      window.removeEventListener('click', onClick, true);
      ['pointerdown', 'click'].forEach((name) => window.removeEventListener(name, onPress, true));
      delete window.__petekPress;
    },
  };
}
