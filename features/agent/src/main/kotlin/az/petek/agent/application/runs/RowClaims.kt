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

import az.petek.agent.domain.Claim
import az.petek.agent.domain.Comparison
import az.petek.browser.domain.ListCell
import az.petek.browser.domain.ListRow
import az.petek.browser.domain.PageSnapshot
import java.math.BigDecimal

/** What code saw when it looked up a claim. */
internal sealed interface Answer {
    /** The page is wrong; [key] is the same when the same thing is seen again. */
    data class Wrong(
        val key: String,
        val words: String,
    ) : Answer

    data class Right(
        val words: String,
    ) : Answer

    /** Nothing can be said, and why. */
    data class Untold(
        val why: String,
    ) : Answer
}

/**
 * The claims about the rows a list shows, answered from what was read of it. A healthy page that is called wrong costs more than a
 * mistake that is missed, so whatever may have another reason is not told.
 */
internal object RowClaims {
    private val SPACES = Regex("\\s+")
    private val NUMBER = Regex("[-−]?\\d(?:[\\d.,'’\\u00a0\\u202f ]*\\d)?")

    /** `Bug +2`, `UI and 2 others`: what is missing may be what is looked for. */
    private val CUT =
        Regex(
            "(?:…|\\.\\.\\.|\\+\\s?\\d+(?:\\s+\\p{L}+)?|(?<!\\p{L})(?:and|və|ve|и)\\s+(?:\\p{L}+\\s+)?\\d+(?:\\s+\\p{L}+)?|" +
                "(?:ещё|еще|daha)\\s+\\d+|\\d+\\s+(?:more|others?|digər|diğer))\\s*[)\\]]?\\s*$",
            RegexOption.IGNORE_CASE,
        )
    private val CURRENCY = Regex("[$€£₼₽₺¥₴₸]|(?<!\\p{L})(?:usd|eur|azn|gbp|rub|try|tl|manat|руб)(?!\\p{L})\\.?", RegexOption.IGNORE_CASE)
    private val TOTAL = "total sum cəmi yekun məcmu toplam итого всего сумма".split(' ')
    private val BESIDE_TOTAL = "of the all grand overall in for ümumi общая общий genel".split(' ')
    private val AMOUNT = "qty quantity amount units pcs ədəd say sayı miqdar количество кол шт adet miktar".split(' ')
    private val EXTRA =
        (
            "vat tax taxes delivery shipping discount coupon fee tip rounding deposit paid balance ədv vergi çatdırılma endirim " +
                "ндс налог доставка скидка kdv kargo indirim"
        ).split(' ')
    private val DAY = 24L * 60 * 60
    private const val MIN_SOUGHT = 4
    private const val MIN_PART = 3

    /** How the value of a claim was chosen. */
    class Choosing(
        /** What the page calls the control it was chosen with. */
        val field: String,
        /** What the page calls the group or the part of the page the control stands in. */
        val around: List<String> = emptyList(),
        /** What was used before it, the nearest first. */
        val before: List<String> = emptyList(),
        /** The words that say how to compare: "is not". */
        val comparing: List<String> = emptyList(),
        /** What else is chosen: two ticks in one filter show the rows of both. */
        val others: List<String> = emptyList(),
        /** What could be chosen there, the value included. */
        val offered: List<String> = emptyList(),
        /** The other end of the range, where one was typed. */
        val otherEnd: List<String> = emptyList(),
        val typed: Boolean = false,
    ) {
        /** All that tells how the page compares. */
        val said: List<String> get() = listOf(this.field) + around.filter { typed } + comparing

        /** Whether the choice was about the column [heading], by the page's own words. */
        fun isAbout(heading: String): Boolean {
            if (ClaimWords.joins(field)) return false
            // "Search customers" says what the list holds, "Search by name" where it looks.
            if (typed && ClaimWords.searches(field)) return ClaimWords.saysWhereItLooks(field) && ClaimWords.isAbout(field, heading)
            if (ClaimWords.isAbout(field, heading)) return true
            if (typed && !ClaimWords.namesNothing(field)) return false
            return around.any { ClaimWords.isAbout(it, heading) } ||
                before.firstOrNull { !ClaimWords.namesNothing(it) }?.let { ClaimWords.isAbout(it, heading) } == true
        }
    }

    fun rowsObey(
        claim: Claim,
        after: ListView,
        choosing: Choosing,
    ): Answer {
        val comparison = claim.comparison ?: return Answer.Untold("the claim does not say what the cells must be")
        if (after.facts.rows.isEmpty()) return Answer.Untold("no row is shown")
        if (!choosing.isAbout(claim.column)) return Answer.Untold("nothing that was used names \"${claim.column}\" alone")
        val said = choosing.said
        if (!ClaimWords.ask(comparison, said, claim.value)) return Answer.Untold("what was used does not say ${comparison.key}")
        val index = after.columnCalled(claim.column) ?: return Answer.Untold("the list has no single column \"${claim.column}\"")
        val cells = after.textsOf(index) ?: return Answer.Untold("the rows do not line up with the headings")
        if (comparison == Comparison.IS && choosing.typed && !ClaimWords.saysEqual(said)) {
            return Answer.Untold("a part of \"${claim.column}\" may be enough for what was typed")
        }
        if (choosing.otherEnd.any { crosses(comparison, claim.value, it) }) {
            return Answer.Untold("the range is typed backwards, and the page may turn it round")
        }
        val fits = fitting(comparison, cells, ClaimWords.withoutCount(claim.value), ClaimWords.strict(said))
        if (fits.any { it == null }) return Answer.Untold("\"${claim.column}\" cannot be compared for sure")
        val wrong = cells.indices.filter { fits[it] == false }
        val asked = "\"${claim.column}\" ${comparison.key} ${"\"${claim.value}\"".takeIf { comparison.needsValue }.orEmpty()}".trim()
        if (wrong.isEmpty()) return Answer.Right("all ${cells.size} rows have $asked")
        // A column that never says what was chosen says it in other words.
        if (comparison in SAYS_IT && fits.none { it == true }) return Answer.Untold("no row says \"${claim.value}\" at all")
        if (comparison in SAYS_IT && wrong.any { mayBelong(it, index, cells[it], claim.value, comparison, after, choosing) }) {
            return Answer.Untold("a row may be there for something else that was chosen, or for another of its cells")
        }
        if ((comparison in SAYS_IT || comparison == Comparison.IS_NOT) && ClaimWords.isTree(claim.column)) {
            return Answer.Untold("what stands in \"${claim.column}\" may be a part of \"${claim.value}\"")
        }
        if (comparison in SAYS_IT && wrong.any { mayMean(cells[it], claim.value, choosing) }) {
            return Answer.Untold("what else stands in \"${claim.column}\" may belong to \"${claim.value}\"")
        }
        val shown = wrong.take(MAX_SHOWN).joinToString { "\"${cells[it].oneLine()}\"" }
        return Answer.Wrong(
            wrong.map { cells[it].plain() }.toString(),
            "${wrong.size} of ${cells.size} rows do not have $asked: $shown",
        )
    }

    /** Whether row [at], whose [cell] does not fit, was asked for all the same. */
    private fun mayBelong(
        at: Int,
        index: Int,
        cell: String,
        value: String,
        comparison: Comparison,
        view: ListView,
        choosing: Choosing,
    ): Boolean {
        if (choosing.others.any {
                fitting(
                    comparison,
                    listOf(cell),
                    ClaimWords.withoutCount(it),
                    strict = false,
                ).single() == true
            }
        ) {
            return true
        }
        return choosing.typed &&
            view.rows[at]
                .cells
                .withIndex()
                .any { (i, other) -> i != index && ClaimWords.folded(value) in ClaimWords.folded(other.text) }
    }

    /**
     * Whether [cell], which does not say [value], may be meant by it. A choice may stand for a group ("Open" for what is in
     * progress) unless what the cell says could have been chosen itself, and a search for words may take them apart.
     */
    private fun mayMean(
        cell: String,
        value: String,
        choosing: Choosing,
    ): Boolean {
        if (!choosing.typed) {
            val parts = cell.split('\n', ',', ';')
            return choosing.offered.none { offer -> parts.any { ClaimWords.same(it, ClaimWords.withoutCount(offer)) } }
        }
        val digits = value.filter(Char::isDigit)
        if (digits.isNotEmpty() && digits in cell.filter(Char::isDigit)) return true
        val said = ClaimWords.folded(cell).split(' ')
        return ClaimWords.folded(value).split(' ').any { word -> said.any { word in it || ClaimWords.alike(word, it) } }
    }

    /** Whether [other], the end of the range on the other side of [value], stands on the wrong side of it, or may. */
    private fun crosses(
        comparison: Comparison,
        value: String,
        other: String,
    ): Boolean {
        val place = compared(listOf(other), value)?.single() ?: return true
        return if (comparison == Comparison.MORE || comparison == Comparison.AT_LEAST) place < 0 else place > 0
    }

    /** For each cell whether it is what [comparison] asks; null where that cannot be told without a guess. */
    private fun fitting(
        comparison: Comparison,
        cells: List<String>,
        value: String,
        strict: Boolean,
    ): List<Boolean?> {
        val places = compared(cells, value)
        return when (comparison) {
            Comparison.IS -> {
                places?.map { at -> at?.let { it == 0 } } ?: cells.map { isSame(it, value) }
            }

            Comparison.IS_NOT -> {
                places?.map { at -> at?.let { it != 0 } }
                    ?: cells.map { cell -> !cell.lines().any { ClaimWords.same(it, value) } }
            }

            Comparison.CONTAINS -> {
                cells.map { holds(it, value) }
            }

            Comparison.NOT_CONTAINS -> {
                cells.map { cell -> holds(cell, value)?.not() }
            }

            Comparison.STARTS -> {
                cells.map { cell -> atEdge(cell, value) { text, part -> text.startsWith(part) } }
            }

            Comparison.ENDS -> {
                cells.map { cell -> atEdge(cell, value) { text, part -> text.endsWith(part) } }
            }

            Comparison.EMPTY -> {
                cells.map { cell -> if (ListValues.isBlank(cell)) true else false.takeIf { cells.distinct().size > 1 } }
            }

            Comparison.NOT_EMPTY -> {
                cells.map { !ListValues.isBlank(it) }
            }

            Comparison.MORE -> {
                ordered(cells, places.unlessEqual(strict, value)) { it > 0 }
            }

            Comparison.AT_LEAST -> {
                ordered(cells, places) { it >= 0 }
            }

            Comparison.LESS -> {
                ordered(cells, places.unlessEqual(strict, value)) { it < 0 }
            }

            Comparison.AT_MOST -> {
                ordered(cells, places) { it <= 0 }
            }
        }
    }

    private fun isSame(
        cell: String,
        value: String,
    ): Boolean? {
        if (cell.lines().any { ClaimWords.same(it, value) }) return true
        val (said, wanted) = ClaimWords.folded(cell) to ClaimWords.folded(value)
        val unsure =
            CUT.containsMatchIn(cell) || cell.trim().lines().size > 1 || wanted.isEmpty() || said.isEmpty() || wanted in said ||
                said in wanted
        return if (unsure) null else false
    }

    private fun holds(
        cell: String,
        value: String,
    ): Boolean? {
        val wanted = ClaimWords.folded(value)
        return when {
            // Without its signs a text may be found where it is not.
            wanted.isEmpty() || value.any { !it.isLetterOrDigit() && !it.isWhitespace() } -> {
                if (value.plain() in
                    cell.plain()
                ) {
                    true
                } else {
                    null
                }
            }

            wanted in ClaimWords.folded(cell) -> {
                true
            }

            CUT.containsMatchIn(cell) -> {
                null
            }

            else -> {
                false
            }
        }
    }

    private fun atEdge(
        cell: String,
        value: String,
        fits: (String, String) -> Boolean,
    ): Boolean? {
        val wanted = ClaimWords.folded(value)
        return when {
            wanted.isEmpty() || CUT.containsMatchIn(cell) || cell.trim().lines().size > 1 -> null
            else -> fits(ClaimWords.folded(cell), wanted)
        }
    }

    /**
     * "Min cost" may take in the very value, whatever the model says of it; and a moment of the very day asked for is after it or
     * in it, as one counts.
     */
    private fun List<Int?>?.unlessEqual(
        strict: Boolean,
        value: String,
    ): List<Int?>? = if (strict && ListValues.dates(listOf(value)).isEmpty()) this else this?.map { at -> at?.takeIf { it != 0 } }

    private fun ordered(
        cells: List<String>,
        places: List<Int?>?,
        fits: (Int) -> Boolean,
    ): List<Boolean?> = places?.map { at -> at?.let(fits) } ?: cells.map { null }

    /**
     * Where each of [cells] stands beside [value]: less, the same or more; null where two ways to read them disagree. The whole is
     * null when they are not all numbers of one kind or all dates.
     */
    private fun compared(
        cells: List<String>,
        value: String,
    ): List<Int?>? {
        numbered(cells, value)?.let { return it }
        val readings = ListValues.dates(cells + value).ifEmpty { return null }
        val timed = ':' in value
        val places =
            readings.map { read ->
                val asked = read.last()
                read.dropLast(1).map { moment ->
                    val apart = if (timed) moment - asked else Math.floorDiv(moment, DAY) * DAY - asked
                    // The site may count its days, and its hours, by another clock than the one it shows them by.
                    if (apart == 0L || apart < -DAY || apart > DAY) apart.compareTo(0) else null
                }
            }
        return agreed(places)
    }

    private fun numbered(
        cells: List<String>,
        value: String,
    ): List<Int?>? {
        val (number, beside) = parted(value) ?: return null
        val parts = cells.map { parted(it) ?: return null }
        val besides = (parts.map { it.second } + beside).distinct().filter { it.isNotEmpty() }
        // "50 MB" beside "100" may be of another unit, and two currencies are two things.
        val alike =
            besides.isEmpty() ||
                (besides.size == 1 && (CURRENCY.matches(besides.single()) || (parts.map { it.second } + beside).toSet().size == 1))
        if (!alike) return cells.map { null }
        val readings = ListValues.numbers(parts.map { it.first } + number).ifEmpty { return null }
        return agreed(
            readings.map { read ->
                val asked = read.last().stripTrailingZeros()
                val shownTo = read.dropLast(1).maxOfOrNull { it.stripTrailingZeros().scale() } ?: 0
                // What is shown may be rounded where the value is not.
                read.dropLast(1).map { if (asked.scale().coerceAtLeast(0) > shownTo.coerceAtLeast(0)) null else it.compareTo(asked) }
            },
        )
    }

    private fun agreed(readings: List<List<Int?>>): List<Int?> =
        readings.first().indices.map { at -> readings.map { it[at] }.distinct().singleOrNull() }

    /** The one number of [text] and what stands beside it; null when it has none or more. */
    private fun parted(text: String): Pair<String, String>? {
        val number = numbersIn(text).singleOrNull() ?: return null
        return number to text.replace(number, " ").plain()
    }

    /** What to search for to see whether the search looks where [sought] stands at all. */
    fun partOf(sought: String): String? {
        val text = sought.trim()
        val first = text.split(SPACES).first()
        if (text.length < MIN_SOUGHT || CUT.containsMatchIn(text) || text.none(Char::isLetter)) return null
        return if (first.length in MIN_PART until text.length) first else text.take(maxOf(MIN_PART, text.length * 2 / 3)).trim()
    }

    /** The row of [view] in which [sought] is a text of its own. */
    fun rowCalled(
        sought: String,
        view: ListView,
    ): ListRow? =
        view.rows.firstOrNull { row ->
            (row.cells.map { it.text } + row.leaves + row.title).flatMap { it.lines() }.any { it.plain() == sought.plain() }
        }

    /**
     * Why the search called [field] need not find [row] of [view] by its text [sought], although it finds it by [part]; null when it
     * has to. "Boris" may have found another cell than the one that says "Boris Petrov".
     */
    fun mayLookElsewhere(
        sought: String,
        part: String,
        row: ListRow,
        view: ListView,
        field: String,
    ): String? {
        fun ListCell.says() = text.lines().any { it.plain() == sought.plain() }
        val headings = view.facts.columns.map { it.text }
        val named = ClaimWords.columnsNamed(field, headings)
        val own = row.cells.indices.filter { row.cells[it].says() }
        val names = own.mapNotNull(headings::getOrNull).any { it in named }
        if (!names && (named.isNotEmpty() || ClaimWords.saysWhereItLooks(field))) return "the search says that it looks at something else"
        val texts = row.cells.map { it.text }.ifEmpty { row.leaves }
        val others = texts.filterNot { text -> text.lines().any { it.plain() == sought.plain() } }
        val called = texts.firstOrNull { text -> text.count(Char::isLetter) >= MIN_SOUGHT }?.lines()?.any { it.plain() == sought.plain() }
        // What a row is called is what people look for, wherever else a part of it stands.
        if (!names && called != true && others.any { part.plain() in it.plain() }) return "\"$part\" stands elsewhere in the row too"
        return null
    }

    /** Whether [after], the list once [sought] was searched for on [page], has [row]. */
    fun finds(
        sought: String,
        row: ListRow,
        after: ListView?,
        page: PageSnapshot,
    ): Answer {
        val wanted = sought.plain()
        val rows = after?.facts?.rows.orEmpty()
        if (rows.any { wanted in it.text.plain() || ListView.idOf(it) == ListView.idOf(row) }) {
            return Answer.Right("the search for \"$sought\" finds its row")
        }
        if (after == null || (rows.isEmpty() && !after.facts.saysNone)) {
            return Answer.Untold("the page neither shows a row nor says that there is none")
        }
        val lines = (page.visibleText.lines() + page.dialogText.lines()).map { it.plain() }
        // Results drawn as something else than the list were no loss.
        val elsewhere = if (after.facts.lost) lines.any { wanted in it } else lines.any { it == wanted }
        if (elsewhere) return Answer.Untold("the page shows \"$sought\" outside its list")
        if (rows.isNotEmpty() && after.isPaged) return Answer.Untold("the row may be on another page of the results")
        val shown = if (rows.isEmpty()) "nothing" else "${rows.size} other rows"
        return Answer.Wrong("finds $wanted", "a row says \"$sought\", but the search for exactly that finds $shown")
    }

    /** Only a line that says what it is the number of, by the same rules as `list_checks`: a card "Failed: 1" counts something else. */
    fun count(
        line: String,
        after: ListView,
        most: Int,
    ): Answer {
        val said = ListView(after.facts.copy(lines = listOf(line)), after.address)
        val stated = said.stated ?: return Answer.Untold("\"$line\" does not clearly count the rows of the list")
        said.wrongCount(most)?.let { return Answer.Wrong("count ${stated.total} ${stated.shown} ${after.ids.size}", "the page $it") }
        val rows = after.ids.size
        val agrees = rows == (stated.shown ?: stated.total)
        return if (agrees) Answer.Right("\"$line\" and the $rows rows agree") else notAll()
    }

    fun sum(
        line: String,
        column: String,
        after: ListView,
        most: Int,
        /** Everything the page says, line by line. */
        page: List<String>,
    ): Answer {
        val (total, unit) = parted(line) ?: return Answer.Untold("\"$line\" does not have exactly one number")
        val beside = ClaimWords.folded(CURRENCY.replace(line.replace(total, " "), " ")).split(' ').filter { it.isNotEmpty() }
        val expected = (TOTAL + BESIDE_TOTAL).map { ClaimWords.folded(it) } + ClaimWords.folded(column).split(' ')
        if (beside.any { it !in expected }) return Answer.Untold("\"$line\" may be the total of something else")
        if (!says(line, TOTAL)) return Answer.Untold("\"$line\" does not say that it is a total")
        val odd = after.facts.rows.any { it.pinned || it.nested } || after.facts.grouped || after.facts.lost
        if (odd || !after.isWhole(most)) return notAll()
        if (after.facts.columns.any { says(it.text, AMOUNT) }) return Answer.Untold("the rows have a quantity of their own")
        // Tax, delivery and discounts stand beside a total, and nobody can tell which of them it holds.
        if (page.any { says(it, EXTRA) } || beside(line, after, page)) return Answer.Untold("other amounts stand beside the total")
        val index = after.columnCalled(column) ?: return Answer.Untold("the list has no single column \"$column\"")
        val cells = after.textsOf(index) ?: return Answer.Untold("the rows do not line up with the headings")
        val parts = cells.map { cell -> parted(cell) ?: return Answer.Untold("\"${cell.oneLine()}\" is not one number") }
        val units = parts.map { it.second }.distinct()
        val money = CURRENCY.find(unit)?.value?.plain()
        if (units.size > 1 || (money != null && units.single().isNotEmpty() && units.single() != money)) {
            return Answer.Untold("the column and the total count different things")
        }
        val readings =
            ListValues
                .numbers(
                    parts.map { it.first } + total,
                ).ifEmpty { return Answer.Untold("the column cannot be read as numbers") }
        val answers = readings.map { read -> added(read.dropLast(1), read.last()) }
        if (answers.any { it == Added.EQUAL }) return Answer.Right("\"$line\" is the sum of \"$column\"")
        if (answers.any { it != Added.OTHER }) return Answer.Untold("the total may be rounded, or leave out some of the rows")
        val others =
            after.facts.columns.indices
                .filter { it != index }
        if (isCount(total, cells.size) || others.any { addsUp(after, it, total) }) {
            return Answer.Untold("\"$line\" may count the rows or add up another column")
        }
        val sums =
            readings
                .map {
                    it
                        .dropLast(1)
                        .fold(BigDecimal.ZERO, BigDecimal::add)
                        .stripTrailingZeros()
                        .toPlainString()
                }.distinct()
        return Answer.Wrong(
            "sum $total $sums",
            "the page says \"${line.oneLine()}\", but \"$column\" adds up to ${sums.joinToString(" or ")}",
        )
    }

    private fun isCount(
        total: String,
        rows: Int,
    ): Boolean = ListValues.numbers(listOf(total)).any { it.single().compareTo(rows.toBigDecimal()) == 0 }

    private fun addsUp(
        view: ListView,
        column: Int,
        total: String,
    ): Boolean {
        val parts = view.textsOf(column).orEmpty().map { parted(it)?.first ?: return false }
        return ListValues.numbers(parts + total).any { read -> added(read.dropLast(1), read.last()) != Added.OTHER }
    }

    private enum class Added { EQUAL, PERHAPS, OTHER }

    private fun added(
        numbers: List<BigDecimal>,
        total: BigDecimal,
    ): Added {
        val apart = (numbers.fold(BigDecimal.ZERO, BigDecimal::add) - total).abs()
        if (apart.signum() == 0) return Added.EQUAL
        // Every number shown may be rounded by up to half of its last digit.
        val digits = (numbers + total).minOf { it.stripTrailingZeros().scale().coerceAtLeast(0) }
        if (apart <= HALF.scaleByPowerOfTen(-digits) * (numbers.size + 1).toBigDecimal()) return Added.PERHAPS
        // A total may leave out the rows that were cancelled, and with many rows some of them always fit.
        if (numbers.size > MOST_ADDED) return Added.PERHAPS
        val some = numbers.fold(setOf(BigDecimal.ZERO)) { sums, number -> sums + sums.map { it + number } }
        // Or take away what was spent.
        val net = numbers.fold(setOf(BigDecimal.ZERO)) { sums, number -> sums.flatMap { listOf(it + number, it - number) }.toSet() }
        return if ((some + net).any { it.compareTo(total) == 0 }) Added.PERHAPS else Added.OTHER
    }

    /** Whether a line near the total, which is none of the rows' own, has a number too. */
    private fun beside(
        line: String,
        view: ListView,
        page: List<String>,
    ): Boolean {
        val lines = page.map { it.plain() }.filter { it.isNotEmpty() }
        val rows =
            view.facts.rows
                .flatMap { row -> row.text.lines() + row.cells.map { it.text } + row.leaves }
                .map { it.plain() }
                .toSet()
        val whole = view.facts.rows.map { it.text.plain() }
        val at = lines.indexOf(line.plain())
        return lines.withIndex().any { (i, said) ->
            i != at && i in at - NEAR..at + NEAR && said !in rows && whole.none { said in it || it in said } &&
                said.any(Char::isDigit) && ListView.statedIn(listOf(said)) == null
        }
    }

    private fun says(
        text: String,
        words: List<String>,
    ): Boolean =
        ClaimWords
            .folded(text)
            .split(' ')
            .toSet()
            .let { said -> words.any { ClaimWords.folded(it) in said } }

    private fun notAll() = Answer.Untold("it is not sure that the list shows all of its rows")

    fun numbersIn(text: String): List<String> = NUMBER.findAll(text).map { it.value }.toList()

    fun String.plain(): String = replace(SPACES, " ").trim().lowercase()

    fun String.oneLine(most: Int = MAX_CHARS): String = replace(SPACES, " ").trim().take(most)

    private val SAYS_IT = setOf(Comparison.IS, Comparison.CONTAINS, Comparison.STARTS, Comparison.ENDS)
    private val HALF = BigDecimal("0.5")
    private const val MAX_SHOWN = 3
    private const val MAX_CHARS = 80
    private const val MOST_ADDED = 12
    private const val NEAR = 4
}
