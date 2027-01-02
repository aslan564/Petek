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

import az.petek.browser.domain.ListCell
import az.petek.browser.domain.ListControl
import az.petek.browser.domain.ListFacts
import az.petek.browser.domain.ListRow

/** What a page says about the number of its rows: how many it shows now, and how many there are. */
internal data class Stated(
    val sentence: String,
    val shown: Int?,
    val total: Int?,
)

/** One look at a list, with the address it was seen at. Every question it cannot answer without a guess is answered with null. */
internal class ListView(
    val facts: ListFacts,
    val address: String,
    /** Sentences that count something else than the rows, as a small cart above the products does ([strangers]). */
    private val passedOver: Set<String> = emptySet(),
) {
    /** The rows that move with the order: a pinned one keeps its place whatever is chosen. */
    val rows: List<ListRow> = facts.rows.filterNot { it.pinned }

    /** What tells the rows apart, in page order: their address, else all they say. */
    val ids: List<String> = facts.rows.map(::idOf)

    val stated: Stated? = statedIn(facts.lines.filterNot { it.trim() in passedOver }, facts.rows.size)

    /** Whether it is known that the rows are all there is: a list seen with [most] rows elsewhere shows less than it could. */
    fun isWhole(most: Int): Boolean =
        !isPaged &&
            (stated?.total == ids.size || ids.size < most) && (ids.isNotEmpty() || facts.saysNone || !facts.lost)

    /** How many things the choice made here has, by the page's own total or by its rows. */
    fun size(most: Int): Int? = stated?.total ?: ids.size.takeIf { isWhole(most) }

    /** The cells of column [index]; null when the rows do not line up with the headings, or have an order in each group only. */
    fun column(index: Int): List<ListCell>? {
        if (facts.grouped || rows.any { it.nested } || facts.columns.any { it.wide }) return null
        return rows.map { row -> row.cells.takeIf { it.size == facts.columns.size }?.get(index) ?: return null }
    }

    /** The one column headed [heading]; null when none is, or two are. */
    fun columnCalled(heading: String): Int? =
        facts.columns.indices
            .filter { ClaimWords.same(facts.columns[it].text, heading) }
            .singleOrNull()

    /**
     * The texts of [column], also where every row ends in blank cells no heading stands over: they belong to the row's own button
     * and move nothing.
     */
    fun textsOf(index: Int): List<String>? {
        column(index)?.let { cells -> return cells.map { it.text } }
        val odd = facts.grouped || rows.any { it.nested } || facts.columns.any { it.wide }
        val size = rows.map { it.cells.size }.distinct().singleOrNull() ?: return null
        val over = rows.flatMap { it.cells.drop(facts.columns.size) }
        return if (!odd && size > facts.columns.size && over.all { it.text.isBlank() }) rows.map { it.cells[index].text } else null
    }

    /** Whether there is, or may be, more of the list than it shows. */
    val isPaged: Boolean get() =
        facts.partial || facts.paging.next != null || facts.paging.previous != null || facts.paging.lastNumber > 1

    /** The page shows no list, says that there is nothing and offers a search or choices. */
    val isEmptyList: Boolean get() =
        facts.lost && facts.saysNone && facts.rows.isEmpty() &&
            (facts.search != null || facts.ways.isNotEmpty())

    /** The page has a search of its own beside something that is not known to be a list; only the search can be asked. */
    val isSearchOnly: Boolean get() = facts.lost && !facts.saysNone && facts.rows.isEmpty() && facts.search?.opensThisPage == true

    /** What is wrong with the numbers the page gives for its rows; [most] as in [isWhole]. */
    fun wrongCount(most: Int): String? {
        val (sentence, shown, total) = stated ?: return null
        if (facts.partial || facts.lost || facts.rows.isEmpty() || facts.rows.any { it.pinned || it.nested }) return null
        val rows = ids.size
        val wrong =
            when {
                shown != null -> shown != rows
                total == null -> false
                else -> total < rows || (total > rows && rows < most && isWhole(most))
            }
        return "says \"$sentence\", but shows $rows rows".takeIf { wrong }
    }

    companion object {
        // Bounded: a page may have a number of any length.
        private val AGE =
            Regex(
                "\\b(?:\\d{1,9}|an?|a few|few|less than a) ?" +
                    "(?:s|secs?|m|mins?|h|d|seconds?|minutes?|hours?|days?|weeks?|months?|years?) ago\\b|" +
                    "\\bjust now\\b|\\bnow$|" +
                    "(?<!\\p{L})(?:indicə|az önce|şimdi)(?!\\p{L})|" +
                    "(?:\\d{1,9}|bir neçə|bir) (?:saniyə|dəqiqə|saat|gün|həftə|ay|il) (?:əvvəl|qabaq)|" +
                    "\\d{0,9} ?(?:saniye|dakika|saat|gün|hafta|ay|yıl) önce|только что|" +
                    "(?:\\d{1,9} |несколько )?(?:секунд|минут|час|дн|день|недел|месяц|год|лет)\\p{L}* назад",
                setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
            )
        private const val NUMBER = "(\\d{1,3}(?:[., ]\\d{3})+|\\d+)"
        private const val THINGS =
            "(?:results?|matches|items?|entries|records?|rows?|nəticə\\p{L}*|qeyd|sətir|element|sonuç\\p{L}*|kayıt\\p{L}*|öğe\\p{L}*|" +
                "результат\\p{L}*|запис\\p{L}*|элемент\\p{L}*)"
        private val RANGE =
            Regex("$NUMBER\\s*(?:-|–|—|to|до|through)\\s*$NUMBER\\s*(?:of|out of|из|/|\\|)\\s*$NUMBER(?![\\d/.-])", RegexOption.IGNORE_CASE)
        private val RANGE_AFTER = Regex("$NUMBER\\s*\\p{L}*(?:dən|dan)\\s+$NUMBER\\s*[-–—]\\s*$NUMBER", RegexOption.IGNORE_CASE)
        private const val SHOWN =
            "(?:(?:now )?(?:showing|shown|displaying|displayed|viewing|found)|göstərilir|göstərilib|tapıldı|tapılıb|" +
                "показан[оы]?|отображ\\p{L}*|найден[оы]?|gösteriliyor|gösterilen|bulundu)"

        /** The whole line: "2 of 5 items completed" and "Used 3 of 10 items" count something else. */
        private val SHOWN_OF =
            Regex(
                "(?:$SHOWN:?\\s+)?$NUMBER\\s*(?:of|out of|из|/)\\s*$NUMBER\\s+(?:total )?$THINGS(?:\\s+$SHOWN)?[.:!]?",
                RegexOption.IGNORE_CASE,
            )

        /** With a word that says what the number is of, before it (1) or after it (3). */
        private val TOTAL =
            Regex(
                "(showing|found|total(?: of)?|all|there (?:are|is)|" +
                    "cəmi|tapıldı|toplam|bulundu|всего|найдено|показано)?[:\\s]*$NUMBER\\s+$THINGS" +
                    "(?:\\s+(found|total|in total|tapıldı|tapılıb|göstərilir|bulundu|gösteriliyor|найдено|всего))?[.:!]?",
                RegexOption.IGNORE_CASE,
            )

        /** "3 people found": whatever they are called, they are what the list holds. */
        private val FOUND =
            Regex("$NUMBER\\s+\\p{L}+(?: \\p{L}+)?\\s+(?:found|tapıldı|tapılıb|bulundu|найдено)[.:!]?", RegexOption.IGNORE_CASE)

        /** "0 of 100 row(s) selected" counts ticks. */
        private val SELECTION =
            Regex(
                "(?<!\\p{L})(?:selected|checked|seçil\\p{L}*|işarələn\\p{L}*|" +
                    "выбран\\p{L}*|выделен\\p{L}*|отмечен\\p{L}*)(?!\\p{L})",
                RegexOption.IGNORE_CASE,
            )

        private const val MAX_SENTENCE = 300
        private val LEADING_ZERO = Regex("(?<![\\d.,])0\\d")

        fun idOf(row: ListRow): String = row.key.ifEmpty { row.text.replace(AGE, "").replace(Regex("\\s+"), " ") }

        /** What [lines] say about the number of rows, of which the page shows [rows]; null when none says it or two disagree. */
        fun statedIn(
            lines: List<String>,
            rows: Int = 0,
        ): Stated? {
            // No sentence that counts is that long, and a page may have a number of any length.
            val own = lines.map { it.trim() }.filter { it.length <= MAX_SENTENCE }.filterNot(SELECTION::containsMatchIn)
            val ranges = own.mapNotNull(::range).distinctBy { it.shown to it.total }
            if (ranges.isNotEmpty()) return ranges.singleOrNull()
            return (own - strangers(own, rows))
                .mapNotNull { line ->
                    val number = TOTAL.matchEntire(line)?.number(2) ?: FOUND.matchEntire(line)?.number(1)
                    if (number != null || TOTAL.matches(line)) Stated(line, null, number) else null
                }.distinctBy { it.total }
                .singleOrNull()
        }

        /** The [lines] with a bare "2 items" that is less than the [rows] shown and does not say what it is the number of. */
        fun strangers(
            lines: List<String>,
            rows: Int,
        ): Set<String> =
            lines
                .map { it.trim() }
                .filter { line ->
                    TOTAL.matchEntire(line)?.let { said ->
                        said.groupValues[1].isEmpty() && said.groupValues[3].isEmpty() && (said.number(2) ?: 0) < rows
                    } == true
                }.toSet()

        private fun range(line: String): Stated? {
            val said = line.trim()
            val (from, to, total) =
                RANGE.find(said)?.let { Triple(it.number(1), it.number(2), it.number(3)) }
                    ?: RANGE_AFTER.find(said)?.let { Triple(it.number(2), it.number(3), it.number(1)) }
                    ?: return SHOWN_OF.matchEntire(said)?.let { Stated(said, it.number(1), it.number(2)) }?.takeIf { it.shown != 0 }
            // `01-02 / 2025` is a date.
            if (LEADING_ZERO.containsMatchIn(said)) return null
            if (from == null || to == null || total == null || from !in 1..to || to > total) return null
            return Stated(said, to - from + 1, total)
        }

        private fun MatchResult.number(group: Int): Int? = groupValues[group].filter(Char::isDigit).toIntOrNull()
    }
}

/** One thing a filter offers: `Closed (12)` is `Closed` with 12 rows promised. */
internal data class Choice(
    val control: ListControl,
    val name: String,
    val count: Int?,
    /** For a select, the option's value. */
    val value: String? = null,
    val chosen: Boolean = false,
) {
    val isAll: Boolean get() = isAll(name)
    val plain: String get() = name.plain()

    companion object {
        private val ALL =
            Regex(
                "^(?:all|any|every\\p{L}*|no filter|none|hamısı|bütün\\p{L}*|" +
                    "все|всё|любо\\p{L}*|-+|–|—|select|choose|seçin|выберите)(?!\\p{L})",
                RegexOption.IGNORE_CASE,
            )

        /** Whether the words [name] choose nothing: "All", "Any status". */
        fun isAll(name: String): Boolean = name.isBlank() || ALL.containsMatchIn(name)

        private val COUNTED = Regex("^(.*\\p{L}.*?)[\\s(\\[·:]*(?<![\\d.,])(\\d{1,3}(?:[., ]\\d{3})+|\\d+)[)\\]]?$")

        fun of(
            control: ListControl,
            label: String,
            value: String? = null,
            chosen: Boolean = control.chosen,
        ): Choice {
            val counted = COUNTED.matchEntire(label.trim())
            val name = counted?.groupValues?.get(1) ?: label
            return Choice(
                control,
                name.trim(' ', '(', '[', ':', '·'),
                counted
                    ?.groupValues
                    ?.get(2)
                    ?.filter(Char::isDigit)
                    ?.toIntOrNull(),
                value,
                chosen,
            )
        }

        /** Letters and digits alone: `in_progress` and "In progress" are one. */
        fun String.plain(): String = lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    }
}

/** Where the rows of a list show what a filter chooses by: a column, or the badge of each card. */
internal class Attribute private constructor(
    private val names: Set<String>,
    private val column: Int?,
) {
    /** Which of the filter's choices [row] shows; null when it shows none, or more than one. */
    fun of(row: ListRow): String? {
        val said = if (column == null) row.leaves else listOfNotNull(row.cells.getOrNull(column)?.text)
        return said
            .map { with(Choice) { it.plain() } }
            .filter { it in names }
            .distinct()
            .singleOrNull()
    }

    companion object {
        /** The attribute the [choices] of the filter called [name] are about; null when no part of every row of [view] is one of them. */
        fun of(
            view: ListView,
            choices: List<Choice>,
            name: String,
        ): Attribute? {
            val names = choices.filterNot { it.isAll }.map { it.plain }.toSet()
            if (names.size < 2 || view.rows.size < 2) return null
            if (view.facts.columns.isEmpty()) {
                return Attribute(names, null).takeIf { cards -> view.rows.all { cards.of(it) != null } }
            }
            val fitting =
                view.facts.columns.indices.filter { index ->
                    val cells =
                        view
                            .column(index)
                            .orEmpty()
                            .map { it.text }
                            .filterNot(ListValues::isBlank)
                    cells.size >= 2 && cells.all { with(Choice) { it.plain() } in names }
                }
            val called = with(Choice) { name.plain() }
            val index =
                fitting.singleOrNull() ?: fitting.singleOrNull {
                    with(Choice) {
                        view.facts.columns[it]
                            .text
                            .plain()
                    } in called
                }
                    ?: return null
            return Attribute(names, index)
        }
    }
}
