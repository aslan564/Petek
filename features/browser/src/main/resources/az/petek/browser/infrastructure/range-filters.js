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

// Pairs of open fields that narrow the page to the numbers between them ("Min" and "Max", "Price from" and "to"), with the
// words they stand with and the button that applies them. Fields of a form that sends something are left out. Reads only.
() => {
  const flat = (value) => (value || '').replace(/\s+/g, ' ').trim();
  const visible = (el) => {
    if (typeof el.checkVisibility === 'function' && !el.checkVisibility({ checkVisibilityCSS: true, visibilityProperty: true })) return false;
    const box = el.getBoundingClientRect();
    return box.width > 0 && box.height > 0;
  };
  const only = (selector) => { try { return document.querySelectorAll(selector).length === 1; } catch (e) { return false; } };
  const selectorOf = (el) => {
    if (el.id && only('#' + CSS.escape(el.id))) return '#' + CSS.escape(el.id);
    const parts = [];
    for (let at = el; at && at !== document.documentElement; at = at.parentElement) {
      const place = at.parentElement ? Array.from(at.parentElement.children).filter((it) => it.tagName === at.tagName).indexOf(at) + 1 : 1;
      parts.unshift(`${at.tagName.toLowerCase()}:nth-of-type(${place})`);
    }
    return parts.join(' > ');
  };
  const LEAST = /^(min|minimum|minimal|from|least|lowest|gte|over|above|ən az|dan|dən|от|мин|en az|en düşük)$/i;
  const MOST = /^(max|maximum|maksimum|maksimal|to|most|highest|lte|under|below|up to|ən çox|dək|qədər|до|макс|en çok|en yüksek)$/i;
  // "priceMin", "price_min" and "Price: min" hold the same words.
  const wordsOf = (text) => flat(text).replace(/(\p{Ll})(\p{Lu})/gu, '$1 $2').split(/[^\p{L}\p{N}]+/u).filter((word) => word);
  const has = (text, end) => {
    const words = wordsOf(text);
    return words.some((word, i) => end.test(word) || (i > 0 && end.test(words[i - 1] + ' ' + word)));
  };
  const labelOf = (el) => (el.labels && el.labels[0] ? flat(el.labels[0].innerText) : '');
  const signs = (el) => [labelOf(el), flat(el.getAttribute('aria-label')), flat(el.placeholder), flat(el.name), flat(el.id)].filter((said) => said);
  // An id may be another one each time the field is drawn, so it only speaks where nothing else does.
  const saidBy = (el) => { const all = signs(el); return all.length > 1 && all[all.length - 1] === flat(el.id) ? all.slice(0, -1) : all; };
  // The first of its signs that names an end decides: a label counts more than a name in the code.
  const endOf = (el) => {
    for (const said of signs(el)) {
      const least = has(said, LEAST);
      const most = has(said, MOST);
      if (least !== most) return least ? 'least' : 'most';
    }
    return '';
  };
  const fields = Array.from(document.querySelectorAll('input')).filter((el) =>
    ['text', 'number', 'tel'].includes(el.type) && !el.disabled && !el.readOnly && visible(el) &&
    !(el.form && el.form.method === 'post') && !el.closest('td, [role="gridcell"]'));
  const APPLY = /^((apply|show|filter|search|go|ok|done|update)( (filters?|results?|now))?|tətbiq et|göstər|filtrlə|süz|axtar|применить( фильтры?)?|показать|найти|uygula|filtrele|göster|ara)[\s.…:!]*$/i;
  const MOST_WORDS = 160;
  const found = [];
  for (const least of fields.filter((el) => endOf(el) === 'least')) {
    let box = least.parentElement;
    while (box && !fields.some((el) => el !== least && box.contains(el))) box = box.parentElement;
    if (!box) continue;
    const inside = fields.filter((el) => box.contains(el));
    // Nothing else may stand with the two, or nobody knows which belong together.
    if (inside.length !== 2 || endOf(inside.find((el) => el !== least)) !== 'most') continue;
    const most = inside.find((el) => el !== least);
    // The words around the pair, as far out as nothing else is asked there.
    let around = box;
    const alone = (el) => !Array.from(el.querySelectorAll('input, select, textarea, table, [role="grid"]')).some((it) => it !== least && it !== most && it.type !== 'hidden' && visible(it));
    while (around.parentElement && around.parentElement !== document.body && flat(around.parentElement.innerText).length <= MOST_WORDS && alone(around.parentElement)) around = around.parentElement;
    const name = Array.from(new Set(saidBy(least).concat(saidBy(most), flat(around.innerText)))).join(' ').slice(0, 400);
    const buttons = Array.from((least.form || around).querySelectorAll('button, input[type="submit"]')).filter((el) => visible(el));
    const applies = buttons.filter((el) => APPLY.test(flat(el.innerText || el.value)));
    const sends = buttons.filter((el) => el.type === 'submit' && least.form);
    const submit = applies.length === 1 ? applies[0] : sends.length === 1 ? sends[0] : null;
    found.push({
      name, least: selectorOf(least), most: selectorOf(most),
      submit: submit ? selectorOf(submit) : applies.length + sends.length > 0 ? '' : null,
      takesText: least.type !== 'number' && most.type !== 'number',
    });
  }
  return { ranges: found.slice(0, 6) };
}
