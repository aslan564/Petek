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

// Runs before the first script of every page of a copy of the browser in which buttons are pressed. A call to another person goes
// past every proxy, and what a worker writes past every route, so they are only noted (`__petekWanted`). A window a page opens by
// itself has no route yet when it begins, and a browser stops most of them too; `press-watch.js` notes those of a press. A
// message to be sent later is seen by no route either: the page is told, as in most browsers, that there is no such thing. A
// page asks for leave to notify when nobody has said no.
(() => {
  for (const name of ['RTCPeerConnection', 'webkitRTCPeerConnection', 'WebTransport', 'WebSocketStream', 'Worker', 'SharedWorker']) {
    if (!window[name]) continue;
    window[name] = class {
      constructor() {
        window.__petekWanted = true;
        throw new DOMException('not opened', 'SecurityError');
      }
    };
  }
  window.open = () => null;
  delete window.fetchLater;
  if (window.Notification) Object.defineProperty(Notification, 'permission', { get: () => 'default' });
})()
