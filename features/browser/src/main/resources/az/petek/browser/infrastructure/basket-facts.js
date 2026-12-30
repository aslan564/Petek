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

// What a shop lets a visitor put into a basket, and what a basket holds: every product or line with its texts, its quantity and
// the buttons that belong to it alone, the button that opens the basket with the number on it and the field for a code.
// A button that buys at once or sends the order is none of them. The buttons are marked (`data-petek-basket`) so that they can be pressed. Presses nothing.
() => {
  if (!/html/i.test(document.contentType)) return null;
  const MARK = 'data-petek-basket';
  document.querySelectorAll(`[${MARK}]`).forEach((el) => el.removeAttribute(MARK));
  let marks = 0;
  const mark = (el) => {
    if (!el) return null;
    if (!el.hasAttribute(MARK)) el.setAttribute(MARK, String(++marks));
    return Number(el.getAttribute(MARK));
  };
  const flat = (text) => (text || '').replace(/\s+/g, ' ').trim();
  const shown = (el) => {
    const box = el.getBoundingClientRect();
    return (!el.checkVisibility || el.checkVisibility({ checkVisibilityCSS: true })) && box.width > 1 && box.height > 1;
  };
  const able = (el) => !el.disabled && el.getAttribute('aria-disabled') !== 'true' && !/\bdisabled\b/.test(el.className);
  const said = (el) => flat(el.getAttribute('aria-label') || el.innerText || el.value || el.getAttribute('title'));
  // What a button without words is, by the names its makers gave it and its picture.
  const drawn = (el) => [el, ...el.querySelectorAll('svg, i, img, use, span')].map((it) =>
    [it.getAttribute('class'), it.id, it.getAttribute('alt'), it.getAttribute('data-icon'), it.getAttribute('href'), it.getAttribute('src')].filter(Boolean).join(' ')).join(' ');

  const MONEY = /(?:[$€£₼₽₺]|(?<!\p{L})(?:azn|usd|eur|gbp|rub|try|man|manat|руб|tl)(?!\p{L})\.?)\s*\d|\d\s*(?:[$€£₼₽₺]|(?:azn|usd|eur|gbp|rub|try|man|manat|руб|tl)(?!\p{L}))/iu;
  const CART = /(?:^|[^\p{L}])(?:shopping[-_ ]?)?(?:cart|basket|bag|minicart|səbət\p{L}*|корзин\p{L}*|sepet\p{L}*)(?![\p{Ll}])/iu;
  const ADD = /^[^\p{L}]*(?:add(?: to (?:the |your |my )?(?:cart|basket|bag|order))?|(?:put|add) (?:it )?(?:to|in|into) (?:the |your |my )?(?:cart|basket|bag)|(?:səbətə )?(?:əlavə et|at)|səbətə|(?:добавить )?в корзину|добавить|sepete (?:ekle|at)|ekle)[^\p{L}]*$/iu;
  const PLUS = /^(?:\+|(?:increase|increment|more|artır|увеличить|artır)(?!\p{L}).*)$/iu;
  const MINUS = /^(?:[-−–]|(?:decrease|decrement|less|azalt|уменьшить|azalt)(?!\p{L}).*)$/iu;
  const REMOVE = /^(?:[×✕✖x🗑️]+|(?:remove|delete|sil|çıxar|удалить|убрать|kaldır)(?!\p{L}).*)$/iu;
  const REMOVE_DRAWN = /trash|remove|delete|\bbin\b|zmdi-close|x-mark|lucide-x\b/i;
  const PAY = /check ?out|(?:proceed|go) to (?:payment|pay)|sifarişi rəsmiləşdir|ödənişə keç|оформ(?:ить|лению)|к оплате|ödemeye geç|alışverişi tamamla/iu;
  // All the words a button that opens the basket has: with any other ("Complete the basket") it may be the one that orders.
  const NAMES_IT = /^(?:cart|basket|bag|minicart|səbət\p{L}*|zənbil\p{L}*|корзин\p{L}*|sepet\p{L}*)$/iu;
  const BESIDE_IT = /^(?:view|open|show|see|go|to|my|your|the|in|is|shopping|mini|toggle|with|contains|icon|drawer|menu|count|empty|items?|products?|total|x|pcs|usd|eur|gbp|rub|try|azn|man|manat|ман|руб|р|tl|bax|aç|keç|göstər|mənim|cəmi|ədəd|məhsul\p{L}*|boşdur|boş|alış|veriş|git|görüntüle|göster|benim|adet|ürün\p{L}*|boş|открыть|показать|перейти|посмотреть|в|моя|ваша|товар\p{L}*|шт|пуста)$/iu;
  // Nothing but these words sends a code: any other button near its field may place the order.
  const APPLY = /^[^\p{L}]*(?:apply|redeem|use|tətbiq et|istifadə et|применить|активировать|uygula|kullan)(?: (?:the |your |this )?(?:code|coupon|promo(?: ?code)?|voucher|discount|kod\p{L}*|kupon\p{L}*|промокод|купон))?[^\p{L}]*$/iu;
  const CODE = /coupon|promo|voucher|discount code|gift code|endirim kod|kupon|промокод|купон|indirim kod/iu;

  const presses = Array.from(document.querySelectorAll('button, a[href], [role="button"], input[type="button"], input[type="submit"]')).filter(shown).slice(0, 600);
  const kindOf = (el) => {
    const words = said(el);
    if (ADD.test(words)) return 'add';
    if (PLUS.test(words)) return 'plus';
    if (MINUS.test(words)) return 'minus';
    if (REMOVE.test(words) || (!words && REMOVE_DRAWN.test(drawn(el)))) return 'remove';
    return null;
  };
  const own = presses.map((el) => ({ el, kind: kindOf(el) })).filter((it) => it.kind);
  // The texts under an element one by one: "$24.99" and "8 in stock" side by side are two of them.
  // A price that is crossed out is the one from before.
  const struck = (el, row) => {
    for (let at = el; at && row.contains(at); at = at.parentElement) {
      if (/^(?:del|s|strike)$/i.test(at.tagName) || getComputedStyle(at).textDecorationLine.includes('line-through')) return true;
    }
    return false;
  };
  const ownText = (el) => flat(Array.from(el.childNodes).filter((it) => it.nodeType === 3).map((it) => it.nodeValue).join(''));
  const textsOf = (row) => [row, ...row.querySelectorAll('*')].filter((el) => !el.closest('script, style, noscript, option') && shown(el))
    .map((el) => [el, ownText(el)]).filter(([el, text]) => text && !(/\d/.test(text) && struck(el, row))).map(([, text]) => text);
  const count = (row, kind) => own.filter((it) => it.kind === kind && row.contains(it.el)).length;
  const rowOf = (el) => {
    for (let at = el.parentElement, up = 0; at && at !== document.body && up < 8; at = at.parentElement, up++) {
      if (at.getElementsByTagName('*').length > 400) return null;
      if (['add', 'plus', 'minus', 'remove'].some((kind) => count(at, kind) > 1)) return null;
      const texts = textsOf(at);
      if (texts.some((it) => MONEY.test(it)) && texts.some((it) => /\p{L}{3}/u.test(it) && !MONEY.test(it))) return at;
    }
    return null;
  };
  const rows = new Map();
  for (const { el, kind } of own) {
    const row = rowOf(el);
    if (!row) continue;
    // A part of a row that is a row by itself already ("$5 each" beside the buttons) belongs to the wider one.
    const known = Array.from(rows.keys()).find((it) => it.contains(row) || row.contains(it));
    const parts = known ? rows.get(known) : {};
    if (known && known !== row && row.contains(known)) rows.delete(known);
    rows.set(known && known.contains(row) ? known : row, { ...parts, [kind]: el });
  }
  const numeric = (el) => (el.tagName === 'SELECT' ? Array.from(el.options).every((it) => /^\d+$/.test(flat(it.textContent))) : /^(?:number|text|tel)$/.test(el.type));
  const read = Array.from(rows, ([row, parts]) => {
    const field = Array.from(row.querySelectorAll('input, select')).filter((el) => shown(el) && numeric(el));
    const texts = textsOf(row);
    const heading = row.querySelector('h1, h2, h3, h4, h5, h6, a[href], strong, b');
    const buttons = new Set(own.map((it) => said(it.el)));
    const name = (heading && !MONEY.test(said(heading)) && /\p{L}{3}/u.test(said(heading)) && !buttons.has(said(heading)) && flat(heading.innerText)) ||
      texts.find((it) => /\p{L}{3}/u.test(it) && !MONEY.test(it) && !buttons.has(it)) || '';
    // Without a field the number stands between the buttons that change it.
    const between = !field.length && (parts.plus || parts.minus) ? texts.find((it) => /^\d{1,4}$/.test(it)) : undefined;
    return {
      name,
      texts,
      quantity: field.length === 1 ? flat(field[0].value) : between || null,
      field: field.length === 1 && field[0].tagName === 'INPUT' && !field[0].readOnly && able(field[0]) ? mark(field[0]) : null,
      ...Object.fromEntries(['add', 'plus', 'minus', 'remove'].map((kind) => [kind, parts[kind] && able(parts[kind]) ? mark(parts[kind]) : null])),
    };
  });

  const others = presses.filter((el) => !own.some((it) => it.el === el) && !Array.from(rows.keys()).some((row) => row.contains(el)));
  const number = (el) => {
    const digits = textsOf(el).filter((it) => /^\(?\d{1,4}\)?$/.test(it));
    if (digits.length === 1) return Number(digits[0].replace(/\D/g, ''));
    const inWords = /\((\d{1,4})\)|(?:cart|basket|bag|səbət\p{L}*|корзин\p{L}*|sepet\p{L}*)[^\p{L}\d]{0,3}(\d{1,4})$/iu.exec(said(el));
    return inWords ? Number(inWords[1] || inWords[2]) : null;
  };
  const opens = (el) => {
    if (el.type === 'submit' && el.form || PAY.test(said(el))) return false;
    // "Basket is empty" is what it holds, "Empty basket" what the button does.
    const words = said(el).match(/\p{L}+/gu) || [];
    if (/^(?:empty|boş|пуста)$/iu.test(words[0] || '') || /(?<!\p{L})(?:submit|check-?_?out|order|pay)(?!\p{Ll})/iu.test(drawn(el))) return false;
    return words.every((it) => NAMES_IT.test(it) || BESIDE_IT.test(it)) && (words.some((it) => NAMES_IT.test(it)) || CART.test(drawn(el)));
  };
  const openers = others.filter((el) => able(el) && opens(el));
  const opener = openers.find((el) => number(el) !== null) || openers[0];
  const code = Array.from(document.querySelectorAll('input')).find((el) => shown(el) && able(el) &&
    CODE.test([el.placeholder, el.name, el.id, el.getAttribute('aria-label'), el.labels && Array.from(el.labels).map((it) => it.textContent).join(' ')].filter(Boolean).join(' ')));
  let apply = null;
  for (let at = code && code.parentElement, up = 0; at && !apply && up < 3; at = at.parentElement, up++) {
    const behind = (el) => code.compareDocumentPosition(el) & Node.DOCUMENT_POSITION_FOLLOWING;
    apply = others.find((el) => at.contains(el) && behind(el) && APPLY.test(said(el))) || null;
  }
  return {
    rows: read.slice(0, 60),
    opener: opener ? { ref: mark(opener), number: number(opener) } : null,
    code: code && apply ? { field: mark(code), apply: mark(apply) } : null,
  };
}
