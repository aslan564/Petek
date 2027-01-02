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

/**
 * What `list_checks` types into the search of a list besides single words: the whole name of a row as the row shows it, with
 * its blanks and signs. A name the page itself shows is the first thing a visitor copies into the search.
 */
internal class ListOddTrials(
    private val driver: ListDriver,
    private val base: ListView,
    private val journal: ListJournal,
) {
    fun all(checks: Set<String>): List<ListTrial> =
        if (ListChecksRunFunction.SEARCH in checks && base.facts.search != null && names().isNotEmpty()) {
            listOf(ListTrial("the search for a whole name", ::wholeName))
        } else {
            emptyList()
        }

    /** Names worth typing whole: one with a sign in it, and one of plain words. */
    private fun names(): List<Pair<ListRow, String>> {
        val whole = base.rows.mapNotNull { row -> wholeNameOf(row)?.let { row to it } }
        val once = whole.groupBy { it.second.lowercase() }.values.mapNotNull { it.singleOrNull() }
        val (signed, plain) = once.partition { (_, name) -> SIGN.containsMatchIn(name) }
        return listOfNotNull(signed.firstOrNull(), plain.firstOrNull())
    }

    private suspend fun wholeName(): List<ListFinding> =
        names().mapNotNull { (row, name) ->
            // The search may not read this text at all: only where a word of the name finds the row, all of it has to.
            val word = ListWords.all(row, null).firstOrNull { it in name } ?: return@mapNotNull null
            if (lookFor(word)?.ids?.contains(ListView.idOf(row)) != true) return@mapNotNull null
            val found = lookFor(name) ?: return@mapNotNull null
            if (ListView.idOf(row) in found.ids) {
                journal.judged += "a row by its whole name"
                return@mapNotNull null
            }
            // It may stand on another page of what was found.
            if (found.ids.isNotEmpty() && !found.isWhole(driver.most)) return@mapNotNull null
            if (found.facts.lost && !found.facts.saysNone) return@mapNotNull null
            journal.judged += "a row by its whole name"
            val instead = if (found.ids.isEmpty()) "finds nothing" else "does not find it"
            ListFinding(
                "whole name ${if (SIGN.containsMatchIn(name)) "signed" else "plain"}",
                "searching for '$word' finds the row '$name', but searching for all of '$name' $instead",
                ruled = false,
            )
        }

    private suspend fun lookFor(words: String): ListView? {
        val start = driver.start()
        return driver.search(words, start)?.takeIf {
            ShownList.pathOf(it.address) == ShownList.pathOf(start.address) && NewAddress.sameSite(it.address, start.address)
        }
    }

    internal companion object {
        private const val SHORTEST = 5
        private const val LONGEST = 60
        private const val INITIALS = 3
        private val BLANKS = Regex("\\s+")
        private val SIGN = Regex("[^\\p{L}\\p{N}\\s]")

        /** What many searches read as an order of their own: `is:open`, `"exact"`, `-without`, `#tag`, `a*`, `a OR b`. */
        private val ORDER = Regex("[\"“”«»:*#@~^|!<>=?(){}\\[\\]\\\\]|(?:^|\\s)[-+]|(?:^|\\s)(?:AND|OR|NOT)(?:\\s|$)")

        /** A place in the list or a code the page puts before the name itself: `1. Oak table`, `TCK-12 Fix login`. */
        private val NUMBERED = Regex("^\\S*\\d")
        private val CUT = Regex("(?:…|\\.\\.\\.)$")

        /** The name of [row] when one piece of its text says all of it; null for one word, a cut name or one a search may read as an order. */
        fun wholeNameOf(row: ListRow): String? {
            val name =
                row.title
                    .ifBlank {
                        row.cells
                            .firstOrNull { cell -> cell.text.any(Char::isLetter) }
                            ?.text
                            .orEmpty()
                    }.replace(BLANKS, " ")
                    .trim()
            return row.leaves.firstOrNull { isAllOf(it, name) && isTelling(it) && !NUMBERED.containsMatchIn(it) }
        }

        /** The initials of a picture may stand before the name: `JE Jordan Ellis`. */
        private fun isAllOf(
            leaf: String,
            name: String,
        ): Boolean = leaf == name || (name.endsWith(" $leaf") && name.length - leaf.length - 1 <= INITIALS)

        private fun isTelling(name: String): Boolean =
            name.length in SHORTEST..LONGEST && name.any(Char::isLetter) && name.any { !it.isLetter() } &&
                !ORDER.containsMatchIn(name) && !CUT.containsMatchIn(name)
    }
}
