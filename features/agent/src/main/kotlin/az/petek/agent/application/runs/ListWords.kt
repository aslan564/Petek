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

import az.petek.browser.domain.ListRow

/** The word of a row a tester types into the search of its list. */
internal object ListWords {
    /** A longer one is no word of a language, and an index may cut it. */
    private val WORD = Regex("(?<!\\p{L})\\p{L}{4,24}(?!\\p{L})")

    /** The letters i and ı change with the language's capitals. */
    private const val LOCAL = "iıİI"
    private const val MOST_OTHERS = 4
    private val PLAIN_LETTERS = ('a'..'z').toSet() - 'i'

    /** The longest word of [row]'s cell in [column], else of its title or its first cell with letters; null for none. */
    fun of(
        row: ListRow,
        column: Int?,
    ): String? = all(row, column).firstOrNull()

    /** The same words, the one a tester types first: written alike in every language, then the longest. */
    fun all(
        row: ListRow,
        column: Int?,
    ): List<String> {
        val text =
            column?.let { row.cells.getOrNull(it)?.text }
                ?: row.title.ifBlank { row.cells.firstOrNull { cell -> cell.text.any(Char::isLetter) }?.text }
        return WORD
            .findAll(text.orEmpty())
            .map { it.value }
            .distinct()
            .sortedWith(compareByDescending<String>(::isPlain).thenByDescending { it.length })
            .toList()
    }

    /** Other words of [row] than [tried], written alike in every language: first one of each column, the site may search any. */
    fun others(
        row: ListRow,
        tried: String,
    ): List<String> {
        fun words(text: String) = WORD.findAll(text).map { it.value }.filter { isPlain(it) && !it.equals(tried, ignoreCase = true) }
        return (row.cells.mapNotNull { words(it.text).firstOrNull() } + words(row.text))
            .distinctBy { it.lowercase() }
            .take(MOST_OTHERS)
    }

    /** A word of [row]'s title with a letter beyond a to z whose small and capital forms are one letter each; null for none. */
    fun accented(row: ListRow): String? =
        WORD
            .findAll(row.title)
            .map { it.value }
            .firstOrNull { word -> !isPlain(word) && word.none { it in LOCAL } && word.uppercase().lowercase() == word.lowercase() }

    /** Whether [word] is written the same in every language's small and capital letters. */
    fun isPlain(word: String): Boolean = word.all { it.lowercaseChar() in PLAIN_LETTERS }
}
