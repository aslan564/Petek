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

// The visible, editable fields of the form a button belongs to: its <form>, or the nearest part of the page around it
// that has fields. An entry of a list, where every entry has a button of the same name, has the fields in the entry or none:
// the ones around the list (its search, its filter) are not what the button sends. Reads only.
(button) => {
  const FIELDS = 'input, textarea, select';
  const SKIPPED = ['hidden', 'submit', 'button', 'reset', 'image', 'file'];
  const visible = (el) => {
    const box = el.getBoundingClientRect();
    const style = getComputedStyle(el);
    return box.width > 0 && box.height > 0 && style.visibility !== 'hidden' && style.display !== 'none';
  };
  // The boxes that pick rows of a list, known by the one in its heading that picks all: they are no part of any form.
  const picksRows = (el) => {
    const list = el.type === 'checkbox' && el.closest('table, [role="grid"], [role="table"]');
    return !!list && !!list.querySelector('th input[type="checkbox"], thead input[type="checkbox"], [role="columnheader"] input[type="checkbox"]');
  };
  // Where a list of choices looks for one: it has no name, so it is not sent, and the hidden field beside it holds what was picked.
  // Typing there only opens the list, over whatever stands below it.
  const looksForChoice = (el) => {
    const list = el.tagName === 'INPUT' && !el.name && el.parentElement.closest('[role="combobox"], [aria-haspopup="listbox"], .dropdown, .select');
    return !!list && !!list.querySelector('input[type="hidden"][name]');
  };
  // A field in a part marked as switched off belongs to a choice nobody made; what is typed there is not kept.
  const usable = (el) => !picksRows(el) && !looksForChoice(el) && !el.closest('[aria-disabled="true"], .field.disabled, .fields.disabled, .form-group.disabled') && !SKIPPED.includes(el.type) && !el.disabled && !el.readOnly && visible(el);
  let fields = button.form ? Array.from(button.form.elements).filter((el) => el.matches(FIELDS) && usable(el)) : [];
  const called = (el) => (el.innerText || el.value || el.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim();
  const PRESSED = 'button, a, [role="button"], input[type="submit"], input[type="button"]';
  // Whether the next part is one of several of its kind that all have such a button, with no field in any of them.
  const isEntry = (part) => Array.from(part.parentElement.children).some((other) => other !== part &&
    other.tagName === part.tagName && other.className === part.className && called(button) !== '' &&
    [other, ...other.querySelectorAll(PRESSED)].some((el) => el.matches(PRESSED) && called(el) === called(button)));
  // Words are compared without marks: "ŞİFRƏ", "Şifrə" and "sifre" are one, whatever the page's language makes of its capitals.
  const plain = (value) => value.toLowerCase().normalize('NFD').replace(/\p{M}/gu, '').replace(/ı/g, 'i').replace(/ə/g, 'e');
  // Two forms of one part without <form>: a heading or a line after a button that surely sends begins the next one. Fewer
  // buttons than the explorer's LooseForms.maySend lets through: a form cut in two by a helper ("Change photo", "Add photo") would never
  // be filled in whole. LooseFormsTest holds these words against that rule.
  const SENDS = new RegExp('^(' + [
    'log ?in', 'sign ?in', 'sign ?up', 'register', 'create', 'save', 'update', 'submit', 'send', 'pay', 'transfer', 'verify', 'subscribe',
    'order', 'place order', 'book', 'add$',
    'daxil ol', 'qeydiyyatdan kec', 'yadda saxla', 'gonder', 'yenile', 'yarat', 'ode', 'sifaris ver', 'abune ol', 'elave et$',
    'войти', 'зарегистрироваться', 'сохранить', 'отправить', 'создать', 'обновить', 'оплатить', 'заказать', 'подписаться', 'добавить$',
    'giris yap', 'kayit ol', 'kaydol', 'kaydet', 'guncelle', 'olustur', 'siparis ver', 'abone ol', 'ekle$',
  ].map(plain).join('|') + ')( |$)');
  // "Send code", "Verify phone" and "Order by date" only help to fill in the form they stand in.
  const HELPS = /^(send|gonder|отправить) .*(code|kod|код)|^verify (your |the |my )?(mobile )?(phone|e-?mail)|^(update|обновить|yenile) (your |the |my )?(photo|picture|фото|sekil)|^order (history|by)/;
  const sends = (el) => visible(el) && SENDS.test(plain(called(el))) && !HELPS.test(plain(called(el)));
  const MOST = 300;
  const isAfter = (el, other) => !!(other.compareDocumentPosition(el) & Node.DOCUMENT_POSITION_FOLLOWING);
  const ownOf = (part, all) => {
    const marks = Array.from(part.querySelectorAll('h1, h2, h3, h4, h5, h6, legend, hr, [role="heading"], [role="separator"]')).slice(0, MOST).filter(visible);
    const others = Array.from(part.querySelectorAll(PRESSED)).slice(0, MOST).filter((el) => el !== button && el.tagName !== 'A' && sends(el));
    const parted = (first, last) => marks.some((mark) => isAfter(mark, first) && isAfter(last, mark));
    const earlier = others.filter((el) => isAfter(button, el) && parted(el, button) && all.some((field) => isAfter(el, field))).pop();
    const own = all.filter((field) => (!earlier || isAfter(field, earlier)) &&
      !(isAfter(field, button) && parted(button, field) && others.some((el) => isAfter(el, field))));
    return own.length > 0 ? own : all;
  };
  let entry = false;
  for (let part = button; fields.length === 0 && !entry && part.parentElement && part !== document.body; part = part.parentElement) {
    if (part !== button) fields = Array.from(part.querySelectorAll(FIELDS)).filter(usable);
    if (fields.length > 0) {
      fields = ownOf(part, fields);
      break;
    }
    entry = isEntry(part) && !Array.from(part.parentElement.querySelectorAll(FIELDS)).some(usable);
  }
  // Nothing around both but the page itself: its fields, without those of its frame (a search, a menu) and other forms.
  if (fields.length === 0 && !entry) {
    const elsewhere = 'header, nav, footer, aside, form, dialog';
    fields = Array.from(document.body.querySelectorAll(FIELDS)).filter((el) => usable(el) && !el.closest(elsewhere));
  }

  const only = (selector) => {
    try { return document.querySelectorAll(selector).length === 1; } catch (e) { return false; }
  };
  // Ids a program makes up anew whenever the page is drawn; the same pattern as Selectors.kt's.
  const MADE_UP = new RegExp('^mantine-[a-z0-9]{6,}|^(?:mui|ember)-?[0-9]+$|[:«]r[0-9a-z]*[:»]|(?:^|-)_r_[0-9a-z]+_|[0-9a-f]{8}-[0-9a-f]{4}-|' +
    '(?:^|[-_])(?=[a-z0-9]*[a-z][0-9]+[a-z]+[0-9])[a-z0-9]{8,}(?:$|[-_])');
  const lasting = (el) => el.id && !MADE_UP.test(el.id) && only(`#${CSS.escape(el.id)}`);
  const selectorOf = (el) => {
    const testId = el.getAttribute('data-testid');
    if (testId && only(`[data-testid="${CSS.escape(testId)}"]`)) return `[data-testid="${CSS.escape(testId)}"]`;
    if (lasting(el)) return `#${CSS.escape(el.id)}`;
    const named = el.id && el.name && `${el.tagName.toLowerCase()}[name="${CSS.escape(el.name)}"]`;
    if (named && only(named)) return named;
    const steps = [];
    for (let at = el; at && at !== document.documentElement; at = at.parentElement) {
      const place = Array.from(at.parentElement.children).filter((other) => other.tagName === at.tagName).indexOf(at) + 1;
      steps.unshift(`${at.tagName.toLowerCase()}:nth-of-type(${place})`);
    }
    return steps.join(' > ');
  };
  const text = (value) => (value || '').replace(/\s+/g, ' ').trim().slice(0, 100);
  const labelOf = (el) => {
    const named = el.labels && el.labels[0];
    // A list inside its label would add everything it offers to the name.
    const own = named && el.tagName === 'SELECT' && named.contains(el)
      ? named.innerText.replace(el.innerText, ' ') : named && named.innerText;
    const label = text(own);
    // Old pages put the label in the cell before the field.
    const cell = el.closest('td');
    const before = cell && cell.previousElementSibling ? text(cell.previousElementSibling.innerText) : '';
    return label || text(el.getAttribute('aria-label')) || text(el.placeholder) || before || text(el.name);
  };
  // What people leave empty by design, or what the page says may stay empty. Each list: English, Azerbaijani, Russian, Turkish.
  const OPTIONAL = new RegExp([
    'optional', 'coupon', 'promo', 'voucher', 'middle name', 'line 2', 'note(?!book)', 'comment', 'remark',
    'isteye bagli', 'vacib deyil', 'mecburi deyil', 'kupon', 'qeyd(?!iyyat)', 'serh',
    'не ?обязательн', 'по желанию', 'промокод', 'купон', 'примечан', 'комментар',
    'istege bagli', 'zorunlu degil', 'opsiyonel', 'indirim kodu', 'aciklama', 'yorum', '(^| )(notu|notunuz|notlar)( |$)',
  ].map((word) => word.normalize('NFD').replace(/\p{M}/gu, '')).join('|'));
  const CALLED = new RegExp('^(((your|full|first|last) ?)?(name|title|subject)|' +
    'ad|adiniz|ad(,| ve)? ?soyad|basliq|movzu|имя|фио|название|заголовок|тема|isim|isminiz|baslik|konu)$');
  // An empty search is a search for everything, also in a form of its own.
  const SEARCH = /search|filter|axtar|suzgec|поиск|фильтр|filtre|(^| )(ara|arama)($| )/;
  // "0,00", "1 000", "250": a number stands in the field, or shows how to write one. A date or a phone number does not match.
  const NUMBER = /^(\d{1,3}([ .,]\d{3})+|\d+)([.,]\d{1,2})?$/;
  const numeric = (el) => el.type === 'text' && !/^(cc-|one-time-code|tel)/.test(el.autocomplete || '') &&
    (/^(numeric|decimal)$/.test(el.inputMode || '') || /^\^?(\\d|\[0-9\])/.test(el.pattern || '') ||
      NUMBER.test((el.value || el.placeholder || '').trim()));
  // A password some pages ask for in a plain text field (HtmlScanner in the explorer says the same).
  const PASSWORD = /password|passwd|passphrase|pwd|parol|sifre|парол|contrase|passwort|(^|[^a-z])pass($|[^a-z])/;
  const typeOf = (el, says) => {
    if (el.tagName !== 'INPUT') return el.tagName.toLowerCase();
    return el.type === 'text' && PASSWORD.test(plain(says)) ? 'password' : el.type;
  };
  // The row, card or form a field stands in, in words. One that holds the same field twice is a list of several things.
  const besideOf = (el, label) => {
    const part = el.closest('tr, li, article, fieldset, dialog, [role="row"], [role="listitem"], [role="dialog"], form');
    if (!part) return '';
    const inside = Array.from(part.querySelectorAll(FIELDS)).filter((other) => usable(other) && other.type !== 'password');
    if (inside.filter((other) => other.type === el.type && labelOf(other) === label).length > 1) return '';
    return [part.innerText, ...inside.map((other) => other.value)].join(' ').replace(/\s+/g, ' ').trim().slice(0, 1000);
  };
  const chosen = new Set();
  return fields.filter((el) => {
    if (el.type !== 'radio') return true;
    if (chosen.has(el.name)) return false;
    chosen.add(el.name);
    return true;
  }).slice(0, 60).map((el) => {
    const label = labelOf(el);
    const says = [label, el.name, el.placeholder, el.id].join(' ');
    // A form of one field asks for that field, whatever it is called: a comment form without a comment is empty.
    const alone = fields.filter((other) => !['checkbox', 'radio'].includes(other.type)).length === 1;
    const optional = el.type === 'search' || SEARCH.test(plain(says)) || (!el.required && !alone && OPTIONAL.test(plain(says)));
    const starred = /\*/.test(label) || el.getAttribute('aria-required') === 'true';
    const options = el.tagName === 'SELECT' ? Array.from(el.options).filter((o) => !o.disabled && o.value !== '') : [];
    const type = typeOf(el, says);
    return {
      selector: selectorOf(el),
      type,
      label,
      names: text([el.name, el.id, el.placeholder].join(' ')),
      example: text(el.placeholder),
      optional,
      required: !optional && (el.required || starred || CALLED.test(plain(label.replace(/[*:]/g, '').trim()))),
      options: options.map((o) => o.value),
      optionLabels: options.map((o) => text(o.text)),
      value: type === 'password' ? '' : text(el.value),
      numeric: numeric(el),
      min: el.min || '',
      max: el.max || '',
      length: el.maxLength > 0 ? el.maxLength : 0,
      exact: type === 'password' || el.value === text(el.value),
      beside: besideOf(el, label),
    };
  });
}
