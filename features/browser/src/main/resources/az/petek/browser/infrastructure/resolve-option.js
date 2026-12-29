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

// Finds the <option> the caller means: exact label first, then exact value, then a case-insensitive label, then the
// one option whose label is the same with case and accents folded, then the one option whose label is the wanted text
// with a remark in brackets, or is the wanted text without its first letter. Another option that only holds the wanted
// words ("Office manager" for "Manager", "Archive old" for "Archive") is another choice and is never taken. Folding
// decomposes (NFKD), drops combining marks and lowercases, so an Azerbaijani or Turkish capital "İ" (lowercased by
// JavaScript to "i" plus a combining dot) still matches "i", and "ı" matches "i". Returns its index and label, or the
// labels that exist when nothing (or more than one option) matches: those containing the wanted text first, so a long
// list (every person of a company) still shows the likely ones within what the caller keeps of the answer.
(select, wanted) => {
  if (!(select instanceof HTMLSelectElement)) return { error: 'not a <select> element' };
  const options = Array.from(select.options);
  const label = (option) => (option.label || option.text || '').replace(/\s+/g, ' ').trim();
  const fold = (text) =>
    text.normalize('NFKD').replace(/\p{M}+/gu, '').replace(/ı/g, 'i').toLowerCase().normalize('NFKD').replace(/\p{M}+/gu, '');
  const needle = String(wanted).replace(/\s+/g, ' ').trim();
  const folded = fold(needle);
  let index = options.findIndex((option) => label(option) === needle);
  if (index < 0) index = options.findIndex((option) => option.value === String(wanted));
  if (index < 0) index = options.findIndex((option) => label(option).toLowerCase() === needle.toLowerCase());
  const only = (test) => {
    const found = options.flatMap((option, at) => (test(fold(label(option))) ? [at] : []));
    return found.length === 1 ? found[0] : -1;
  };
  if (index < 0) index = only((text) => text === folded);
  // "auditor" and "observer" both mean "Auditor (observer)": the name and the remark are each a whole of their own.
  const parts = (text) => text.split(/[()]/).map((part) => part.trim());
  if (index < 0 && folded.length >= 3) index = only((text) => text.includes('(') && parts(text).includes(folded));
  // "t support" for "IT support": a label whose first letter was lost.
  if (index < 0 && folded.length >= 6 && folded.includes(' ')) index = only((text) => text.slice(1) === folded);
  if (index >= 0) return { index, label: label(options[index]) };
  const labels = options.map(label);
  const near = labels.filter((text) => folded && fold(text).includes(folded));
  return { available: near.concat(labels.filter((text) => !near.includes(text))) };
}
