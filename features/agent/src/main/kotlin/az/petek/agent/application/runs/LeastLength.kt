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

package az.petek.agent.application.runs

import az.petek.browser.domain.FormField

/** A text the site turned down for being too short, made as long as the site said it must be. */
internal object LeastLength {
    private const val FILLER = " This is a longer text of a test."
    private const val MOST = 1_000
    private const val COUNT = "(\\d{1,4})[\\s-]*(?:characters?|chars|letters|symbols|simvol|hərf|символ|знак|букв|karakter|harf)"
    private const val LEAST = "at least|min(?!u?te)\\p{L}*|no fewer than|not less than|ən az|не менее|не короче|минимум|минимальн|en az"

    /** The number stands before or after the words; "at most" and "from 5 to 20" name another one first or none at all. */
    private val SAID =
        Regex("(?:$LEAST)[^\\d\\n]{0,30}$COUNT|$COUNT[^\\d\\n]{0,20}(?:$LEAST|long(?:er)?(?!\\p{L}))", RegexOption.IGNORE_CASE)

    fun saidIn(lines: Collection<String>): Int? =
        lines
            .firstNotNullOfOrNull { SAID.find(it) }
            ?.groupValues
            ?.drop(1)
            ?.firstOrNull { it.isNotEmpty() }
            ?.toInt()
            ?.takeIf { it in 1..MOST }

    /** [values] with [text] made [least] long in the long text fields of [fields], or in the plain ones when there are none. */
    fun lengthened(
        fields: List<FormField>,
        values: Map<String, String>,
        text: String,
        least: Int,
    ): Map<String, String> {
        val plain = fields.filter { values[it.selector] == text }
        val long = plain.filter { it.type == "textarea" }.ifEmpty { plain }
        return values + long.associate { it.selector to longer(text, least) }
    }

    private fun longer(
        text: String,
        least: Int,
    ): String =
        if (text.length >=
            least
        ) {
            text
        } else {
            (text + FILLER.repeat((least - text.length) / FILLER.length + 1)).take(least).replace(Regex("\\s$"), ".")
        }
}
