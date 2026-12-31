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

package az.petek.agent.domain

import az.petek.evidence.domain.PAGE_CODE_FAILED

/** What a page reports about itself while a tester's action on it completes. */
object PageErrors {
    private const val UNCAUGHT = "uncaught: "
    private const val MAX_ERRORS = 3
    private const val MAX_CHARS = 200

    /** The words an error message starts with, in the languages the target sites are written in. */
    private const val WORDS = "error|failed|xəta|səhv|ошибка|сбой|hata(?!y(?!\\p{L}))"

    /** `Error: payment failed`, `Xəta! ...`: a word alone (a menu entry "Errors") is no message. */
    private val MESSAGE = Regex("^[^\\p{L}\\p{N}]{0,3}($WORDS)\\s*[:!–-]\\s*\\S.*", RegexOption.IGNORE_CASE)
    private val WORD = Regex("(?<!\\p{L})($WORDS)", RegexOption.IGNORE_CASE)

    /** The uncaught errors among the browser's console [errors], their first line once each. */
    fun uncaught(errors: List<String>): List<String> =
        errors
            .filter { it.startsWith(UNCAUGHT) }
            .map { "$PAGE_CODE_FAILED${firstLine(it.removePrefix(UNCAUGHT))}" }
            .distinct()
            .take(MAX_ERRORS)

    /** Whether a scenario's own words [text] speak of an error, so one on the page may be what it asks for. */
    fun speaksOfErrors(text: String): Boolean = WORD.containsMatchIn(text)

    /** The error messages [visibleText] shows; none when the scenario's own words ([expected]) speak of an error. */
    fun shown(
        visibleText: String,
        expected: String,
    ): List<String> {
        if (speaksOfErrors(expected)) return emptyList()
        return visibleText
            .lines()
            .map { it.trim() }
            .filter(MESSAGE::matches)
            .map { "the page shows \"${firstLine(it)}\"" }
            .distinct()
            .take(MAX_ERRORS)
    }

    private fun firstLine(text: String): String =
        text
            .lineSequence()
            .first()
            .trim()
            .take(MAX_CHARS)
}
