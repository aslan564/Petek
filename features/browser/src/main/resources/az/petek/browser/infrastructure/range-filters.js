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
// words they stand with and the button that applies them. A form that posts, or that leads to
// another page than this one, is left out. Reads only.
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
  // Words that say nothing about what the pair is for, beside those that name its ends.
  const EMPTY = /^(filter|filters|range|between|and|usd|eur|azn|gbp|rub|try|tl|manat|руб|aralıq|aralığı|arası|фильтр|между|диапазон|aralık|filtre)$/i;
  /** What [text] is about: "price" of "Price from ($)". */
  const about = (text) => {
    const words = wordsOf(text).filter((word) => !/^\d+$/.test(word) && !EMPTY.test(word));
    const left = words.filter((word, i) => !LEAST.test(word) && !MOST.test(word) &&
      !(i > 0 && has(words[i - 1] + ' ' + word, TWO)) && !(i + 1 < words.length && has(word + ' ' + words[i + 1], TWO)));
    return left.join(' ').toLowerCase();
  };
  const has = (text, end) => {
    const words = wordsOf(text);
    return words.some((word, i) => end.test(word) || (i > 0 && end.test(words[i - 1] + ' ' + word)));
  };
  const TWO = /^(up to|ən az|ən çox|en az|en çok|en düşük|en yüksek)$/i;
  const labelOf = (el) => flat(Array.from(el.labels || []).map((label) => label.innerText).join(' '));
  const shown = (el) => [labelOf(el), flat(el.getAttribute('aria-label')), flat(el.placeholder)];
  const signs = (el) => shown(el).concat(flat(el.name), flat(el.id)).filter((said) => said);
  // The first of its signs that names an end decides: a label counts more than a name in the code.
  const endOf = (el) => {
    for (const said of signs(el)) {
      const least = has(said, LEAST);
      const most = has(said, MOST);
      if (least !== most) return least ? 'least' : 'most';
    }
    return '';
  };
  const MOST_FIELDS = 300;
  const here = (address) => { const to = new URL(address || location.href, document.baseURI); return to.origin === location.origin && to.pathname === location.pathname; };
  // `form.action` may be a field of that name.
  const staysHere = (form) => { try { return here(form.getAttribute('action')); } catch (e) { return false; } };
  // A form may name what it does in a hidden field, and then it is no filter.
  const DEED = /^_?(method|action|do|cmd|command|op|operation)$/i;
  const posts = (form) => (form.getAttribute('method') || '').toLowerCase() === 'post' ||
    Array.from(document.querySelectorAll('input[type="hidden"]')).some((el) => el.form === form && DEED.test(el.name));
  const fields = Array.from(document.querySelectorAll('input')).slice(0, MOST_FIELDS).filter((el) =>
    ['text', 'number', 'tel'].includes(el.type) && !el.disabled && !el.readOnly && visible(el) &&
    !(el.form && (posts(el.form) || !staysHere(el.form))) && !el.closest('td, [role="gridcell"]'));
  const APPLY = /^((apply|show|search|filter|find)( (now|filters?|results?))?|go|tətbiq et|göstər|axtar|tap|süz|filtrlə|применить( фильтры?)?|показать|найти|искать|поиск|фильтровать|uygula|filtrele|göster|ara|bul|süzgeçle|listele)[\s.…:!]*$/i;
  const CLEAR = /^(clear|reset)( (all|filters?))?$|^(sıfırla|təmizlə|очистить|сбросить|temizle|[×✕✖x])$/i;
  const namedBy = (el) => flat(el.innerText || el.value || el.getAttribute('aria-label') || el.title);
  const PRESSED = 'a, button, select, [role="button"], input[type="button"], input[type="submit"]';
  const blockOf = (el) => { let at = el; while (at.parentElement && getComputedStyle(at).display.startsWith('inline')) at = at.parentElement; return at; };
  // The lines of [around] that stand before the field [least], and what stands behind [most] up to the first thing to press.
  const linesOf = (around, least, most) => {
    const before = [];
    let behind = '';
    let last = null;
    const walk = document.createTreeWalker(around, NodeFilter.SHOW_TEXT);
    for (let node = walk.nextNode(); node; node = walk.nextNode()) {
      const el = node.parentElement;
      if (!flat(node.data) || !visible(el) || el.closest('script, style')) continue;
      // Their labels are words of their own, and would hide the line over them.
      const label = el.closest('label');
      if (label && [least, most].some((it) => Array.from(it.labels || []).includes(label))) continue;
      const pressed = el.closest(PRESSED);
      if (pressed && CLEAR.test(namedBy(pressed))) continue;
      if (most.compareDocumentPosition(node) & Node.DOCUMENT_POSITION_FOLLOWING) {
        if (pressed) break;
        behind += ' ' + flat(node.data);
      } else if (least.compareDocumentPosition(node) & Node.DOCUMENT_POSITION_PRECEDING) {
        const block = pressed || blockOf(el);
        if (block === last) before[before.length - 1].text += node.data; else before.push({ text: node.data, pressed: !!pressed });
        last = block;
      }
    }
    return { before, behind: flat(behind) };
  };
  // "24 items", "7", "$10 – $50": how many there are, or what is chosen.
  const COUNT = /^[^\p{L}]*\d[^\p{L}]*$|^\d[\d\s.,]*(items?|results?|products?|rows?|entries|records?|nəticə|məhsul|товаров|результатов|ürün|sonuç)( found)?$/iu;
  // A unit on a line of its own belongs to what stands around it.
  const UNIT = /^[^\p{L}\/]*(per\s|[\p{L}]*\s*\/\s*\S|(m²|m2|sqm|nightly|weekly|monthly|yearly)[^\p{L}]*$)/iu;
  const within = (words, all) => (' ' + all + ' ').includes(' ' + words + ' ');
  /**
   * What the pair is for: its own words, else the nearest line before it, else its name in the code; empty when one of them says
   * more than the other. "Price" with "per night" behind the fields is about something else than a price.
   */
  const subjectOf = (around, least, most) => {
    const once = (all) => Array.from(new Set(all.filter((said) => said)));
    const own = once(shown(least).concat(shown(most)).map(about));
    const lines = linesOf(around, least, most);
    const telling = lines.before.filter((line) => !COUNT.test(flat(line.text)));
    const nearest = telling.filter((line) => about(line.text)).pop();
    const near = nearest ? about(nearest.text) : '';
    if (own.length > 1 || (!COUNT.test(lines.behind) && about(lines.behind))) return '';
    // A heading that can be pressed may as well be another filter's button.
    // "7 nights" is neither a count nor a name.
    if (!own.length && nearest && (nearest.pressed || /^\d/.test(flat(nearest.text)))) return '';
    if (telling.some((line) => about(line.text) && UNIT.test(flat(line.text)))) return '';
    const more = (line) => about(line.text) !== own[0] && within(own[0], about(line.text));
    if (own.length && telling.some(more)) return '';
    // Counted in thousands, a number is not what it says.
    if (telling.map((line) => line.text).concat(shown(least), shown(most)).some((text) => /(^|\D)000(\D|$)/.test(text))) return '';
    const coded = once([about(least.name), about(most.name)]);
    const said = own[0] || near;
    if (!said) return coded.length === 1 ? coded[0] : '';
    // "filter.v.price" is the price; a name of one or two letters says nothing.
    return coded.every((name) => name.split(' ').every((word) => /^\p{L}{1,2}$/u.test(word) || within(word, said))) ? said : '';
  };
  const MOST_WORDS = 160;
  const MOST_PARENTS = 8;
  const MOST_RANGES = 6;
  const found = [];
  for (const least of fields.filter((el) => endOf(el) === 'least')) {
    if (found.length === MOST_RANGES) break;
    let box = least.parentElement;
    for (let up = 0; box && up < MOST_PARENTS && !fields.some((el) => el !== least && box.contains(el)); up++) box = box.parentElement;
    if (!box) continue;
    const inside = fields.filter((el) => box.contains(el));
    // Nothing else may stand with the two, or nobody knows which belong together.
    if (inside.length !== 2 || endOf(inside.find((el) => el !== least)) !== 'most') continue;
    const most = inside.find((el) => el !== least);
    if (least.form !== most.form) continue;
    // The words around the pair, as far out as nothing else is asked there.
    let around = box;
    const alone = (el) => !Array.from(el.querySelectorAll('input, select, textarea, table, [role="grid"]')).some((it) => it !== least && it !== most && it.type !== 'hidden' && visible(it));
    for (let up = 0; up < MOST_PARENTS && around.parentElement && around.parentElement !== document.body && flat(around.parentElement.innerText).length <= MOST_WORDS && alone(around.parentElement); up++) around = around.parentElement;
    const name = subjectOf(around, least, most).slice(0, 80);
    // Every button that sends the form counts, a hidden one, a picture and one outside of it too: Enter would press it.
    const form = least.form;
    const buttons = Array.from((form ? document : around).querySelectorAll('button, [role="button"], input[type="button"], input[type="submit"], input[type="image"]'))
      .filter((el) => !form || el.form === form || form.contains(el));
    const applies = buttons.filter((el) => visible(el) && APPLY.test(namedBy(el)) &&
      !(el.getAttribute('formmethod') || '').match(/post/i) && (!el.hasAttribute('formaction') || here(el.getAttribute('formaction'))));
    // A script may answer Enter as if a button beside the fields were pressed.
    const sends = buttons.filter((el) => (form && (el.type === 'submit' || el.type === 'image')) || (visible(el) && !CLEAR.test(namedBy(el))));
    const submit = applies.length === 1 ? selectorOf(applies[0]) : applies.length + sends.length > 0 ? '' : null;
    found.push({
      name, least: selectorOf(least), most: selectorOf(most),
      submit,
      takesText: least.type !== 'number' && most.type !== 'number',
    });
  }
  return { ranges: found };
}
