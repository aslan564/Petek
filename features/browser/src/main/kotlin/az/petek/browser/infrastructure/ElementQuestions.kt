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

package az.petek.browser.infrastructure

/** Page functions that are asked about one element. */
internal object ElementQuestions {
    /** Whether an element is an `<input type="file">`, which takes a file without a chooser. */
    const val IS_FILE_FIELD = "e => e instanceof HTMLInputElement && e.type === 'file'"

    /** Whether a box is ticked now; the attribute itself stays as the page was sent. */
    const val CHECKED =
        "el => el.checked === undefined ? el.getAttribute('checked') : (el.checked ? '' : null)"

    /** What stands in a field now, a choice by its words; null for anything else, and for a password. */
    const val FIELD_VALUE =
        "el => el.tagName === 'SELECT' ? Array.from(el.selectedOptions, o => o.text.trim()).join(', ') : " +
            "el.tagName === 'TEXTAREA' || " +
            "(el.tagName === 'INPUT' && !['password', 'checkbox', 'radio', 'file'].includes(el.type)) ? el.value : null"

    /** Whether an element is a list of choices. */
    const val IS_CHOICE = "e => e.tagName === 'SELECT'"
}
