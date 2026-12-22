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

// Numbers the visible interactive elements of the page for the agent (see SnapshotParser for the result shape).
// Refs from earlier snapshots are removed first, so `[data-petek-ref="N"]` always means "N in the latest snapshot".
// Secret fields never leave the page: a password value is reported as "******".
({ maxElements, maxNameChars, maxValueChars, maxTextChars, maxDialogChars }) => {
  const REF = 'data-petek-ref';
  const INTERACTIVE = [
    'a[href]',
    'button',
    'input:not([type="hidden" i])',
    'select',
    'textarea',
    '[role~="button" i]',
    '[role~="link" i]',
    '[role~="checkbox" i]',
    '[role~="radio" i]',
    '[role~="tab" i]',
    '[role~="menuitem" i]',
    '[role~="option" i]',
    '[role~="combobox" i]',
    '[role~="switch" i]',
    '[contenteditable]:not([contenteditable="false" i])',
    '[onclick]',
  ].join(',');
  const DIALOG = 'dialog[open],[role~="dialog" i],[role~="alertdialog" i],[aria-modal="true" i]';
  const FORM_FIELDS = new Set(['INPUT', 'SELECT', 'TEXTAREA']);
  const BUTTON_INPUTS = new Set(['submit', 'button', 'reset', 'image']);

  const collapse = (text) => (text == null ? '' : String(text)).replace(/\s+/g, ' ').trim();
  const clip = (text, max) => (text.length > max ? text.slice(0, max - 1) + '…' : text);
  const textOf = (el) => collapse(el.innerText !== undefined ? el.innerText : el.textContent);

  const HEADING = 'h1,h2,h3,h4,h5,h6,legend,[role~="heading" i]';
  const candidates = [];
  const sections = new Map();
  let section = null;
  const dialogs = [];
  const shadowRoots = [];
  const walk = (root) => {
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT);
    for (let node = walker.currentNode; node; node = walker.nextNode()) {
      if (node.nodeType !== Node.ELEMENT_NODE) continue;
      if (node.hasAttribute(REF)) node.removeAttribute(REF);
      // The last heading before an element in document order names the part of the page it belongs to.
      if (node.matches(HEADING) && (typeof node.checkVisibility !== 'function' || node.checkVisibility())) {
        section = collapse(textOf(node)) || section;
      }
      if (node.matches(INTERACTIVE)) {
        candidates.push(node);
        if (section) sections.set(node, section);
      }
      if (node.matches(DIALOG)) dialogs.push(node);
      if (node.shadowRoot) {
        shadowRoots.push(node.shadowRoot);
        walk(node.shadowRoot);
      }
    }
  };
  if (document.documentElement) walk(document.documentElement);

  const isVisible = (el) => {
    if (typeof el.checkVisibility === 'function' &&
        !el.checkVisibility({ checkVisibilityCSS: true, visibilityProperty: true })) {
      return false;
    }
    const rect = el.getBoundingClientRect();
    return rect.width > 0 && rect.height > 0;
  };

  const isSecret = (el) =>
    el.tagName === 'INPUT' &&
    ((el.getAttribute('type') || '').toLowerCase() === 'password' ||
      /password/i.test(el.getAttribute('autocomplete') || ''));


  const labelledBy = (el) => {
    const ids = (el.getAttribute('aria-labelledby') || '').split(/\s+/).filter(Boolean);
    const root = el.getRootNode();
    return ids
      .map((id) => (root.getElementById ? root.getElementById(id) : null) || document.getElementById(id))
      .filter(Boolean)
      .map(textOf)
      .join(' ');
  };

  const altInside = (el) => (el.querySelector('img[alt]') || { getAttribute: () => '' }).getAttribute('alt');

  // The accessible name in the order of W3C accname and HTML-AAM, as Chromium computes it: aria-labelledby, aria-label,
  // the element's own label (a <label>, a button input's value, an image's alt), its content (not for form fields),
  // then title and placeholder. A title that does not become the name is the element's description.
  const nameParts = (el) => {
    const field = FORM_FIELDS.has(el.tagName);
    const button = el.tagName === 'INPUT' && BUTTON_INPUTS.has(el.type);
    return [
      ['labelledby', () => labelledBy(el)],
      ['aria-label', () => el.getAttribute('aria-label')],
      ['label', () => (el.labels ? Array.from(el.labels).map(textOf).join(' ') : '')],
      ['value', () => (button ? el.value : '')],
      ['alt', () => el.getAttribute('alt')],
      ['content', () => (field ? '' : textOf(el) || altInside(el))],
      ['title', () => el.getAttribute('title')],
      ['placeholder', () => (field && !button ? el.getAttribute('placeholder') : '')],
    ];
  };

  const named = (el) => {
    for (const [source, read] of nameParts(el)) {
      const name = collapse(read());
      if (name) return { source, name };
    }
    return { source: null, name: '' };
  };

  const describedBy = (el) => {
    const ids = (el.getAttribute('aria-describedby') || '').split(/\s+/).filter(Boolean);
    const root = el.getRootNode();
    return ids
      .map((id) => (root.getElementById ? root.getElementById(id) : null) || document.getElementById(id))
      .filter(Boolean)
      .map(textOf)
      .join(' ');
  };

  const descriptionOf = (el, nameSource, name) => {
    const sources = [
      () => describedBy(el),
      () => el.getAttribute('aria-description'),
      () => (nameSource === 'title' ? '' : el.getAttribute('title')),
    ];
    for (const source of sources) {
      const text = collapse(source());
      if (text && text !== name) return clip(text, maxNameChars);
    }
    return null;
  };

  const roleOf = (el) => {
    const explicit = (el.getAttribute('role') || '').trim().split(/\s+/)[0];
    if (explicit) return explicit.toLowerCase();
    switch (el.tagName) {
      case 'A': return 'link';
      case 'BUTTON': return 'button';
      case 'TEXTAREA': return 'textbox';
      case 'SELECT': return el.multiple || el.size > 1 ? 'listbox' : 'combobox';
      case 'INPUT':
        switch ((el.type || 'text').toLowerCase()) {
          case 'checkbox': return 'checkbox';
          case 'radio': return 'radio';
          case 'submit': case 'button': case 'reset': case 'image': case 'file': return 'button';
          case 'range': return 'slider';
          case 'number': return 'spinbutton';
          case 'search': return 'searchbox';
          default: return 'textbox';
        }
      default:
        return el.isContentEditable ? 'textbox' : 'clickable';
    }
  };

  const valueOf = (el) => {
    if (el.tagName === 'INPUT') {
      if (isSecret(el)) return el.value ? '******' : '';
      const type = (el.type || 'text').toLowerCase();
      if (type === 'checkbox' || type === 'radio') return el.checked ? 'checked' : 'unchecked';
      if (BUTTON_INPUTS.has(type) || type === 'file') return null;
      return clip(el.value, maxValueChars);
    }
    if (el.tagName === 'TEXTAREA') return clip(el.value, maxValueChars);
    if (el.tagName === 'SELECT') {
      return clip(Array.from(el.selectedOptions).map((o) => collapse(o.label || o.text)).join(', '), maxValueChars);
    }
    const checked = el.getAttribute('aria-checked');
    if (checked !== null) return checked === 'true' ? 'checked' : 'unchecked';
    return null;
  };

  const isEnabled = (el) => !(el.matches(':disabled') || el.getAttribute('aria-disabled') === 'true');

  // `closest` stops at a shadow root, so the search goes on from its host.
  const inDialog = (el) => {
    for (let node = el; node; node = node.getRootNode().host) if (node.closest(DIALOG)) return true;
    return false;
  };
  const inView = (el) => {
    const rect = el.getBoundingClientRect();
    return rect.bottom > 0 && rect.right > 0 && rect.top < window.innerHeight && rect.left < window.innerWidth;
  };

  // A page with more elements than fit keeps its dialogs' ones, wherever in the page they stand.
  const visible = candidates.filter(isVisible).map((el) => ({ el, dialog: inDialog(el) }));
  let room = maxElements - Math.min(maxElements, visible.filter((it) => it.dialog).length);
  const kept = visible.length <= maxElements ? visible : visible.filter((it) => it.dialog || room-- > 0).slice(0, maxElements);

  const elements = [];
  for (const { el, dialog } of kept) {
    const ref = elements.length + 1;
    el.setAttribute(REF, String(ref));
    const { source, name } = named(el);
    const heading = sections.get(el);
    elements.push({
      ref,
      role: roleOf(el),
      name: clip(name, maxNameChars),
      description: descriptionOf(el, source, name),
      section: heading ? clip(heading, maxNameChars) : null,
      tag: el.tagName.toLowerCase(),
      testId: el.getAttribute('data-testid'),
      value: valueOf(el),
      enabled: isEnabled(el),
      inDialog: dialog,
      inView: inView(el),
    });
  }

  // `document.body.innerText` never includes shadow trees; their rendered text follows the body's.
  const hasBox = (el) => typeof el.checkVisibility !== 'function' || el.checkVisibility();
  const renderedText = (nodes) => {
    const parts = [];
    for (const node of nodes) {
      if (node.nodeType === Node.TEXT_NODE) {
        parts.push(node.textContent);
      } else if (node.nodeType === Node.ELEMENT_NODE) {
        if (node.tagName === 'SLOT') {
          if (node.assignedNodes().length === 0) parts.push(renderedText(node.childNodes));
        } else if (hasBox(node)) {
          parts.push(node.innerText ?? node.textContent ?? '');
        } else if (getComputedStyle(node).display === 'contents') {
          parts.push(renderedText(node.childNodes));
        }
      }
    }
    return parts.join('\n');
  };
  const shadowText = shadowRoots
    .filter((root) => hasBox(root.host) || getComputedStyle(root.host).display === 'contents')
    .map((root) => renderedText(root.childNodes));

  const visibleText = [document.body ? document.body.innerText : '', ...shadowText]
    .join('\n')
    .split('\n')
    .map(collapse)
    .filter((line) => line.length > 0)
    .join('\n')
    .slice(0, maxTextChars);

  // Outermost dialogs only: a dialog inside another is part of its text already.
  const dialogText = dialogs
    .filter((el) => isVisible(el) && !(el.parentElement && el.parentElement.closest(DIALOG)))
    .map(textOf)
    .filter((text) => text.length > 0)
    .join('\n')
    .slice(0, maxDialogChars);

  return { url: location.href, title: document.title, elements, visibleText, dialogText };
}
