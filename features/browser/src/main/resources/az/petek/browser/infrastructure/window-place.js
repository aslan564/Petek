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

// Where the given elements, or the text when there are none given, stand in the window as it is scrolled now: visible at all,
// wholly inside, and what lies over them. Of several the one a visitor sees best is told. Reads only.
(elements, text) => {
  // In a page in Azerbaijani a style shows "Initialize" as "INİTİALİZE" and "qızıl" as "QIZIL", so "ı" is an "i" too.
  const fold = (value) => value.toLowerCase().replace(/i\u0307|ı/g, 'i');
  const collapse = (value) => fold((value || '').replace(/\s+/g, ' ').trim());
  // The same letter by letter, so that a place found in it is the place in the text itself.
  const inPlace = (value) => (value || '').replace(/[\s\S]/g, (one) => {
    const plain = /\s/.test(one) ? ' ' : fold(one);
    return plain.length === 1 ? plain : one;
  });
  const shown = (el) => typeof el.checkVisibility !== 'function' ||
    el.checkVisibility({ checkVisibilityCSS: true, visibilityProperty: true });

  // Each candidate: the element and the box that has to be in the window.
  const found = [];
  if (elements) {
    for (const el of elements) if (shown(el)) found.push([el, el.getBoundingClientRect()]);
  } else {
    const wanted = collapse(text);
    const says = (el) => collapse(el.matches('input[type="submit"], input[type="button"], input[type="reset"]') ? el.value : el.innerText);
    const visit = (el) => {
      const inner = Array.from(el.children).filter((child) => shown(child) && says(child).includes(wanted));
      if (inner.length > 0) return inner.forEach(visit);
      // The words themselves when one text holds them: a paragraph may be longer than the window.
      for (const node of el.childNodes) {
        if (node.nodeType !== Node.TEXT_NODE) continue;
        const at = inPlace(node.textContent).indexOf(inPlace(text.trim()));
        if (at < 0) continue;
        const range = document.createRange();
        range.setStart(node, at);
        range.setEnd(node, Math.min(node.textContent.length, at + text.trim().length));
        return found.push([el, range.getBoundingClientRect()]);
      }
      return found.push([el, el.getBoundingClientRect()]);
    };
    if (wanted && document.body && says(document.body).includes(wanted)) visit(document.body);
  }

  const SLACK = 1;
  const SPOTS = [[0.5, 0.5], [0.25, 0.25], [0.75, 0.25], [0.25, 0.75], [0.75, 0.75]];
  const named = (el) => {
    const words = (el.getAttribute('aria-label') || el.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 40);
    return `<${el.tagName.toLowerCase()}>${words ? ` "${words}"` : ''}`;
  };
  const over = (el, box) => {
    const root = el.getRootNode();
    const above = SPOTS.map(([x, y]) => {
      const hit = (root.elementFromPoint ? root : document).elementFromPoint(box.left + box.width * x, box.top + box.height * y);
      if (!hit) return null;
      const label = hit.closest('label');
      return el.contains(hit) || hit.contains(el) || (label && label.control === el) ? null : hit;
    });
    const covering = above.filter(Boolean);
    // One spot alone may be a round corner or a badge on the edge; its middle is what a visitor aims at.
    return above[0] || covering.length > 1 ? named(covering[0]) : null;
  };

  const RANK = ['visible', 'inside', 'free'];
  let best = { visible: false, inside: false, coveredBy: null, rank: -1 };
  for (const [el, box] of found) {
    if (box.width <= 0 || box.height <= 0) continue;
    const inside = box.left >= -SLACK && box.top >= -SLACK && box.right <= window.innerWidth + SLACK && box.bottom <= window.innerHeight + SLACK;
    const coveredBy = inside ? over(el, box) : null;
    const rank = RANK.indexOf(inside ? (coveredBy ? 'inside' : 'free') : 'visible');
    if (rank > best.rank) best = { visible: true, inside, coveredBy, rank };
  }
  return { visible: best.visible, inside: best.inside, coveredBy: best.coveredBy };
}
