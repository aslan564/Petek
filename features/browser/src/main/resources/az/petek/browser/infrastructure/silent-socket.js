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

// Puts a WebSocket in place of the browser's that never gets through, as on a very slow line: it can be made and listened to, so the
// script that wants one runs on, and nothing is sent. Its address is told to `__petekSocketWanted`.
(() => {
  if (window.__petekSilentSocket) return true;
  window.__petekSilentSocket = true;
  const STATES = { CONNECTING: 0, OPEN: 1, CLOSING: 2, CLOSED: 3 };
  class WebSocket extends EventTarget {
    #state = STATES.CONNECTING;
    #url;
    constructor(url) {
      super();
      const whole = URL.canParse(url, location.href) ? new URL(url, location.href).href.replace(/^http/, 'ws') : '';
      if (!/^wss?:/.test(whole)) throw new DOMException('no address of a WebSocket', 'SyntaxError');
      this.#url = whole;
      try { window.__petekSocketWanted(this.#url.split('?')[0]); } catch (e) { /* a window nobody listens to */ }
      for (const name of ['open', 'message', 'error', 'close']) {
        this[`on${name}`] = null;
        this.addEventListener(name, (event) => { if (typeof this[`on${name}`] === 'function') this[`on${name}`](event); });
      }
      this.binaryType = 'blob';
    }
    get url() { return this.#url; }
    get readyState() { return this.#state; }
    get bufferedAmount() { return 0; }
    get protocol() { return ''; }
    get extensions() { return ''; }
    send() {
      if (this.#state === STATES.CONNECTING) throw new DOMException('Still in CONNECTING state.', 'InvalidStateError');
    }
    close() {
      if (this.#state >= STATES.CLOSING) return;
      this.#state = STATES.CLOSING;
      setTimeout(() => {
        this.#state = STATES.CLOSED;
        this.dispatchEvent(new Event('error'));
        this.dispatchEvent(new CloseEvent('close', { code: 1006, wasClean: false }));
      }, 0);
    }
  }
  for (const [name, value] of Object.entries(STATES)) {
    Object.defineProperty(WebSocket, name, { value, enumerable: true });
    Object.defineProperty(WebSocket.prototype, name, { value, enumerable: true });
  }
  window.WebSocket = WebSocket;
  return true;
})()
