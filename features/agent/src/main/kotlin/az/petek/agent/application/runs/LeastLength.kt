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
    private const val COUNT = "(\\d{1,4})[\\s,-]*(?:characters?|chars|letters|symbols|simvol|hərf|символ|знак|букв|karakter|harf)"
    private const val LEAST =
        "at least|min(?!u?te)\\p{L}{0,8}|(?:no|not|not be|cannot be|never be|n['’]t be) (?:less|fewer|shorter) than|longer than|ən az|" +
            "не (?:должн\\p{L}{1,3} быть )?(?:менее|короче)|минимум|минимальн|en az"

    /** "50 characters or longer", "50 simvoldan az olmamalıdır", "50 karakterden kısa olamaz". */
    private const val LEAST_AFTER =
        "long(?:er)?(?!\\p{L})|or more|" +
            "(?:dan|dən|den) (?:az|kısa) ol(?:mama|ama|masın|maz|a bilməz)"

    /** "no more than 500 characters long" is the other end of the rule; what stands beside it still counts. */
    private val MOST_SAID =
        Regex(
            "(?:at most|no more than|up to|(?:no|not|never|n['’]t)(?: be)? longer than|" +
                "(?<!no |not |not be |never be |n['’]t be )(?:less|fewer|shorter) than|ma(?:x|ks)\\p{L}{0,6}|ən çox|не более|не длиннее|максимум|en fazla)[^\\d\\n]{0,15}$COUNT(?: long)?",
            RegexOption.IGNORE_CASE,
        )
    private const val LONGEST_LINE = 300

    /** The number stands before or after the words; "at most" and "from 5 to 20" name another one first or none at all. */
    private val SAID =
        Regex(
            "(?:(?<!\\p{L})|(?=n['’]t be ))(?:$LEAST)[^\\d\\n]{0,30}$COUNT|$COUNT[^\\d\\n]{0,20}(?:(?<!\\p{L})(?:$LEAST)|$LEAST_AFTER)",
            RegexOption.IGNORE_CASE,
        )

    /** The most of several: a page may tell the least of a password, too. */
    fun saidIn(lines: Collection<String>): Int? =
        lines
            .filter { it.length <= LONGEST_LINE }
            .mapNotNull { SAID.find(it.replace(MOST_SAID, " characters")) }
            .mapNotNull { said ->
                said.groupValues
                    .drop(1)
                    .firstOrNull { it.isNotEmpty() }
                    ?.toInt()
                    ?.let { if ("longer than" in said.value.lowercase()) it + 1 else it }
            }.filter { it in 1..MOST }
            .maxOrNull()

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
