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

import az.petek.browser.domain.ListControl
import az.petek.browser.domain.ListWay
import az.petek.browser.domain.WordMatching
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * What `list_checks` tries on a list that keeps its choices in the address: whether one choice (a sorting, a filter, a
 * search) survives the next one, and what the list says past its last page. A site may mean it that way, so what is found
 * is for a person to look at.
 */
internal class ListAddressTrials(
    private val driver: ListDriver,
    private val base: ListView,
    private val journal: ListJournal,
) {
    /** Something the list was asked for: [key] of the address with [value], in the words of its link or of the search. */
    private data class Asked(
        val key: String,
        val value: String,
        val words: String,
    )

    fun all(checks: Set<String>): List<ListTrial> =
        buildList {
            if (ListChecksRunFunction.STATE in checks &&
                (base.facts.ways.isNotEmpty() || base.facts.columns.any { it.press != null } || menus().isNotEmpty())
            ) {
                add(ListTrial("what one choice does to the others", ::choicesKept))
            }
            if (ListChecksRunFunction.STATE in checks && base.ids.isNotEmpty() && waysBack().isNotEmpty()) {
                add(ListTrial("the way back from a choice", ::choiceTakenBack))
            }
            if (ListChecksRunFunction.STATE in checks && base.facts.search != null) {
                add(wayBackToSearch())
                if (base.ids.isNotEmpty() && base.facts.ways.isNotEmpty()) {
                    add(ListTrial("a search among the rows of a choice", ::searchAmongChoice))
                    add(ListTrial("a search in a sorted list", ::searchAmongSorted))
                }
            }
            if (ListChecksRunFunction.PAGING in checks && base.ids.isNotEmpty()) add(ListTrial("a page after the last", ::pastTheEnd))
        }

    /** What can be asked of a page whose rows nobody can tell: whether its search says what it searched for. */
    fun ofSearchOnly(checks: Set<String>): List<ListTrial> =
        if (ListChecksRunFunction.STATE in checks) listOf(wayBackToSearch()) else emptyList()

    private fun wayBackToSearch() = ListTrial("the search field after going back", ::searchGoesBack)

    /**
     * Asks the list for several things at once (a sorting, a filter, a word) and reads what its own search and links make of
     * the address: each changes what it is about, and leaves the rest as it was asked.
     */
    private suspend fun choicesKept(): List<ListFinding> {
        driver.start()
        val asked = choices().toMutableList()
        if (asked.none { SORTS.containsMatchIn(it.key) }) byHeading()?.let { asked += it }
        asked += byMenus(asked.map { it.key }.toSet())
        if (asked.isEmpty()) return emptyList()
        val findings = linkedMapOf<String, ListFinding>()

        fun forgets(
            what: String,
            key: String,
            lost: Asked,
        ) = findings.getOrPut("$key forgets ${lost.key}") {
            ListFinding("$key forgets ${lost.key}", "$what forgets ${lost.words}", ruled = false)
        }
        val chosen = driver.visit(addressOf(asked)) ?: return emptyList()
        val word = words().firstOrNull()
        val found = word?.let { driver.search(it, chosen) }?.takeIf(::isHere)
        val search = found?.let { keyOf(it.address, word) }
        if (search != null) {
            journal.judged += "a search in a chosen list"
            asked.filter { valueOf(found.address, it.key) != it.value }.forEach { forgets("a search", search, it) }
            asked += Asked(search, word, "the search for '$word'")
        }
        if (asked.size < 2) return findings.values.toList()
        val all = driver.visit(addressOf(asked))?.takeIf(::isHere) ?: return findings.values.toList()
        val usual = usual(all)
        for (way in all.facts.ways) {
            // "Clear the search" is meant to forget it, "All labels" and the choice made already take one back, and another
            // page of the list is no choice.
            val changed = (changes(way.address, all.address) - usual).filter { asksFor(it.first) }
            if (changed.isEmpty() || CLEARS.containsMatchIn(way.label)) continue
            journal.judged += "a choice after another"
            val lost = asked.filter { one -> changed.none { it.first == one.key } && valueOf(way.address, one.key).isNullOrEmpty() }
            lost.forEach { forgets("choosing '${way.label}'", changed.first().first, it) }
        }
        return findings.values.take(MAX_FINDINGS)
    }

    /** What the list shows as it opens ("All issues") beside another choice of the same kind ("Assigned to you"). */
    private fun waysBack(): List<Pair<ListWay, ListWay>> {
        val usual = usual(base)
        val now = base.facts.ways.filter { (changes(it.address, base.address) - usual).isEmpty() }
        return base.facts.ways
            .mapNotNull { other -> startOf(other, now, usual)?.let { it to other } }
            .distinctBy { (start, other) -> start.address to other.address }
            .take(MAX_CHOICES)
    }

    /** The choice of the same group as [other] that is made already: one of [now], the links to the list as it is. */
    private fun startOf(
        other: ListWay,
        now: List<ListWay>,
        usual: Set<Pair<String, String>>,
    ): ListWay? {
        val key = (changes(other.address, base.address) - usual).singleOrNull()?.first ?: return null
        if (!asksFor(key) || SORTS.containsMatchIn(key)) return null
        return now.firstOrNull { it.group == other.group && valueOf(it.address, key) != null && plain(it.label) != plain(other.label) }
    }

    /** One choice made and the first one chosen again, by the links the page itself gives: every row must be back. */
    private suspend fun choiceTakenBack(): List<ListFinding> =
        waysBack().mapNotNull { (start, other) ->
            val chosen = driver.visit(other.address)?.takeIf(::isHere) ?: return@mapNotNull null
            val back =
                chosen.facts.ways
                    .filter { plain(it.label) == plain(start.label) }
                    .distinctBy { it.address }
            val again = back.singleOrNull()?.let { driver.visit(it.address) }?.takeIf(::isHere) ?: return@mapNotNull null
            journal.judged += "the way back from a choice"
            val gone = base.ids.filter { it !in again.ids }
            if (gone.isEmpty()) return@mapNotNull null
            ListFinding(
                "back from ${plain(other.label)}",
                "choosing '${other.label}' and then '${start.label}' again leaves out ${gone.size} of the ${base.ids.size} rows it showed before",
                ruled = false,
            )
        }

    /** Counters in a label change with every choice. */
    private fun plain(label: String): String = label.filterNot(Char::isDigit).trim()

    /** Going back from one search to the one before shows the earlier rows; the field must say what they were searched by. */
    private suspend fun searchGoesBack(): List<ListFinding> {
        val start = driver.start()
        val (one, other) =
            // A list of one thing gives one word, and going back takes two.
            (words() + ANY_WORDS).distinctBy { it.lowercase() }
        val first = driver.search(one, start)?.takeIf(::isHere) ?: return emptyList()
        val key = keyOf(first.address, one) ?: return emptyList()
        // Only a page that shows what it was searched by can show something else.
        if (first.facts.search
                ?.let { driver.typedIn(it.selector) }
                ?.trim() != one
        ) {
            return emptyList()
        }
        val second = driver.search(other, first)?.takeIf(::isHere) ?: return emptyList()
        if (valueOf(second.address, key) != other) return emptyList()
        val back = driver.back()?.takeIf { isHere(it) && valueOf(it.address, key) == one } ?: return emptyList()
        val field = back.facts.search ?: return emptyList()
        val shown = driver.typedIn(field.selector)?.trim()
        // A browser fills a field of its own accord with what was typed there last: only a word the page holds itself is its
        // fault, and where the page holds another one, nobody can tell whose it is.
        if (shown == other && driver.valueAttribute(field.selector)?.trim() != other) return emptyList()
        if (shown != one && shown != other) return emptyList()
        journal.judged += "the search field after going back"
        if (shown == one) return emptyList()
        return listOf(
            ListFinding(
                "search after back",
                "going back from the search for '$other' to the one for '$one' leaves '$other' in the search field",
                ruled = false,
            ),
        )
    }

    /**
     * What a choice shows and a search shows too has to be there when both are asked for. Only what fits one page is
     * compared, and only where the site took both into the address: what it forgets is another trial's.
     */
    private suspend fun searchAmongChoice(): List<ListFinding> {
        val found = mutableMapOf<String, ListView?>()
        return offered(MAX_FILTERS) { !SORTS.containsMatchIn(it) }.mapNotNull { choice ->
            val chosen = asked(choice)?.takeIf { it.ids.isNotEmpty() && it.ids != base.ids } ?: return@mapNotNull null
            val word = chosen.rows.firstNotNullOfOrNull { ListWords.of(it, null) } ?: return@mapNotNull null
            val both = searched(chosen, choice, word)?.takeIf { it.isWhole(driver.most) } ?: return@mapNotNull null
            val alone = found.getOrPut(word) { driver.search(word, driver.start())?.takeIf(::isHere) } ?: return@mapNotNull null
            val expected = chosen.ids.intersect(alone.ids.toSet())
            if (expected.isEmpty()) return@mapNotNull null
            journal.judged += "a search among the rows of a choice"
            val gone = (expected - both.ids.toSet()).size
            if (gone == 0) return@mapNotNull null
            ListFinding(
                "search among ${choice.key}=${choice.value}",
                "searching for '$word' with ${choice.words} chosen leaves out $gone of the ${expected.size} rows that each of the two shows alone",
                ruled = false,
            )
        }
    }

    /** A search in a list sorted by choice shows fewer rows, in the order they had. */
    private suspend fun searchAmongSorted(): List<ListFinding> =
        offered(MAX_SORTINGS, SORTS::containsMatchIn).mapNotNull { sorting ->
            val sorted = asked(sorting) ?: return@mapNotNull null
            val word = sharedWord(sorted) ?: return@mapNotNull null
            val both = searched(sorted, sorting, word) ?: return@mapNotNull null
            val before = sorted.ids.filter { it in both.ids }
            val after = both.ids.filter { it in before }
            if (before.size < 2) return@mapNotNull null
            journal.judged += "a search in a sorted list"
            if (before == after) return@mapNotNull null
            // Rows that are alike in what they are sorted by may change places; an order that is that of the search alone was forgotten.
            val alone =
                driver
                    .search(word, driver.start())
                    ?.takeIf(::isHere)
                    ?.ids
                    .orEmpty()
                    .filter { it in after }
            if (alone != after) return@mapNotNull null
            ListFinding(
                "search sorted by ${sorting.value}",
                "searching for '$word' with ${sorting.words} chosen turns the order of the ${before.size} rows it finds",
                ruled = false,
            )
        }

    /** The choices the page's links offer one by one for the parts of the address [of] accepts, each part in its turn. */
    private fun offered(
        most: Int,
        of: (String) -> Boolean,
    ): List<Asked> {
        val usual = usual(base)
        val byKey =
            base.facts.ways
                .mapNotNull { way ->
                    (changes(way.address, base.address) - usual).singleOrNull()?.let { (key, value) -> Asked(key, value, "'${way.label}'") }
                }.filter { asksFor(it.key) && of(it.key) && it.words != "''" && !asksForNothing(it) }
                .distinctBy { it.key to it.value }
                .groupBy { it.key }
                .values
        return (0 until (byKey.maxOfOrNull { it.size } ?: 0))
            .flatMap { index -> byKey.mapNotNull { it.getOrNull(index) } }
            .take(most)
    }

    private fun asksForNothing(choice: Asked) =
        choice.value.trim('(', ')') in NOTHING || choice.words.trim('\'').let { Choice.isAll(it) || NOBODY.containsMatchIn(it) }

    /** The list with [choice] made, as long as its address says so. */
    private suspend fun asked(choice: Asked): ListView? =
        driver.visit(addressOf(listOf(choice)))?.takeIf { isHere(it) && valueOf(it.address, choice.key) == choice.value }

    /** The list [from], where [choice] is made, searched for [word], as long as the address holds both. */
    private suspend fun searched(
        from: ListView,
        choice: Asked,
        word: String,
    ): ListView? =
        driver.search(word, from)?.takeIf {
            isHere(it) && valueOf(it.address, choice.key) == choice.value && keyOf(it.address, word) != null
        }

    /** A word that some of the rows of [view] share, but not all of them. */
    private fun sharedWord(view: ListView): String? =
        view.rows
            .flatMap { ListWords.all(it, null).distinct() }
            .groupingBy { it }
            .eachCount()
            .entries
            .filter { it.value in 2 until view.rows.size }
            .maxByOrNull { it.value }
            ?.key

    /**
     * One thing to ask for by each part of the address the page's own links set: the sorting first. Together they still show
     * rows, else the list may have nothing to choose from any more.
     */
    private suspend fun choices(): List<Asked> {
        val usual = usual(base)
        val offered =
            (base.facts.ways + base.facts.chips)
                .mapNotNull { way ->
                    (changes(way.address, base.address) - usual).singleOrNull()?.let { (key, value) -> Asked(key, value, "'${way.label}'") }
                }.filter { asksFor(it.key) && it.value !in NOTHING && !Choice.isAll(it.words.trim('\'')) }
                .groupBy { it.key }
                .entries
                .sortedByDescending { SORTS.containsMatchIn(it.key) }
                .take(MAX_CHOICES)
        val taken = mutableListOf<Asked>()
        for ((_, values) in offered) {
            // The first of a menu is often what the list shows anyway.
            values
                .asReversed()
                .take(MAX_VALUES)
                .firstOrNull { works(taken + it) }
                ?.let { taken += it }
        }
        return taken
    }

    /** What the links of [view] write out though it is shown anyway (`?state=open&sort=name` for the sorting alone). */
    private fun usual(view: ListView): Set<Pair<String, String>> =
        view.facts.ways
            .flatMap { changes(it.address, view.address).distinct() }
            .groupingBy { it }
            .eachCount()
            .entries
            .groupBy { it.key.first }
            .values
            .mapNotNull { values ->
                val (most, next) = values.sortedByDescending { it.value }.let { it.first() to it.getOrNull(1) }
                most.takeIf { it.value >= USUAL && it.value >= 2 * (next?.value ?: 0) }?.key
            }.toSet()

    /** The sorting a press on a heading of the list puts into its address. */
    private suspend fun byHeading(): Asked? {
        for (column in base.facts.columns
            .filter { it.press != null }
            .take(MAX_CHOICES)) {
            val start = driver.start()
            val press =
                start.facts.columns
                    .firstOrNull { it.text == column.text }
                    ?.press ?: continue
            val sorted = driver.press(press, start)?.takeIf(::isHere) ?: continue
            val (key, value) =
                queryOf(sorted.address).firstOrNull { (key, value) -> SORTS.containsMatchIn(key) && valueOf(base.address, key) != value }
                    ?: continue
            return Asked(key, value, "the sorting by '${column.text}'")
        }
        return null
    }

    private fun menus(): List<ListControl> =
        base.facts.controls.filter { it.type == ListControl.Type.MENU && !SORTS.containsMatchIn(it.label) }

    /**
     * What an open menu beside the list puts into its address (whose, for whom): the menu fills only when it is opened, or once
     * a name is typed into it, so no link of the page tells about it. Parts of the address in [known] are asked for already.
     */
    private suspend fun byMenus(known: Set<String>): List<Asked> {
        val found = mutableListOf<Asked>()
        val written =
            base.facts.ways
                .flatMap { queryOf(it.address) }
                .toSet()
        for (menu in menus().take(MAX_CHOICES)) {
            val start = driver.start()
            val control = start.facts.controls.firstOrNull { it.type == menu.type && it.label == menu.label } ?: continue
            val item = driver.items(control, start).firstOrNull { !Choice.isAll(it.label) && !NOBODY.containsMatchIn(it.label) } ?: continue
            val view = driver.press(item.selector, start)?.takeIf(::isHere) ?: continue
            val (key, value) = (changes(view.address, base.address) - written).singleOrNull { asksFor(it.first) } ?: continue
            if (key in known || value in NOTHING || found.any { it.key == key }) continue
            // A tester's own name may have nothing in the list: whether the choice is kept can be told all the same.
            found += Asked(key, value, "'${menu.label}: ${item.label}'")
        }
        return found
    }

    /** Whether the list takes [asked] into its address and has rows for it; the site may leave out what it shows anyway. */
    private suspend fun works(asked: List<Asked>): Boolean {
        val view = driver.visit(addressOf(asked)) ?: return false
        return isHere(view) && (view.ids.isNotEmpty() || base.isEmptyList) && asked.all { valueOf(view.address, it.key) == it.value }
    }

    private fun addressOf(asked: List<Asked>): String = asked.fold(base.address) { address, one -> withValue(address, one.key, one.value) }

    /** The parts of [address] that the address [way] sets to something else. */
    private fun changes(
        way: String,
        address: String,
    ): List<Pair<String, String>> = queryOf(way).filter { (key, value) -> value.isNotEmpty() && valueOf(address, key) != value }

    private fun asksFor(key: String) = !NO_CHOICE.matches(key)

    /** The rows end somewhere: what lies behind, as after the last row of the last page was deleted, must say so. */
    private suspend fun pastTheEnd(): List<ListFinding> {
        val start = driver.start()
        val before = driver.lines()
        val key =
            start.facts.paging.next
                ?.let { next -> driver.press(next, start)?.let { pageKey(it.address) } } ?: PAGE_KEY
        val beyond = driver.visit(withValue(start.address, key, BEYOND))?.takeIf(::isHere) ?: return emptyList()
        // The site may not know the parameter, or may show the last page.
        if (beyond.ids.isNotEmpty() || valueOf(beyond.address, key) != BEYOND) return emptyList()
        // "No books have been created": a sentence the first page does not have may say it in words nobody foresaw.
        if (!beyond.facts.saysNone && (driver.lines() - before).any(::isSentence)) return emptyList()
        journal.judged += "a page after the last"
        if (beyond.facts.saysNone) return emptyList()
        return listOf(
            ListFinding("past the end", "page $BEYOND of it is blank: no rows, and no word that there are none", ruled = false),
        )
    }

    /** Whether [line] says more than a pager does; a count of zero says it all. */
    private fun isSentence(line: String) =
        WordMatching.words(line).map(WordMatching::fold).any { word ->
            word == ListDriver.NONE ||
                (word.any(Char::isLetter) && word !in PAGER)
        }

    /** What the rows can be searched by; any word does where there are none. */
    private fun words(): List<String> = if (base.isEmptyList) ANY_WORDS else base.rows.mapNotNull { ListWords.of(it, null) }.distinct()

    private fun isHere(view: ListView) =
        ShownList.pathOf(view.address) == ShownList.pathOf(base.address) &&
            NewAddress.sameSite(view.address, base.address)

    private fun pageKey(address: String): String? {
        val before = queryOf(base.address)
        return queryOf(address).firstOrNull { (key, value) -> value.toIntOrNull() != null && (key to value) !in before }?.first
    }

    private companion object {
        const val PAGE_KEY = "page"
        const val BEYOND = "999"

        /** What a pager says on another page of the list; tells nothing about the rows. */
        val PAGER =
            (
                "go to the first last prev previous next newer older back page pages " +
                    "əvvəlki növbəti birinci sonuncu geri irəli səhifə səhifəyə " +
                    "önceki sonraki ilk son ileri sayfa sayfaya назад вперёд вперед далее предыдущая следующая первая последняя страница"
            ).split(' ').map(WordMatching::fold).toSet()

        const val MAX_CHOICES = 4
        const val MAX_VALUES = 3

        /** Choices tried together with a search; each takes a few looks at the page. */
        const val MAX_FILTERS = 8
        const val MAX_SORTINGS = 4
        const val MAX_FINDINGS = 6

        /** So many links write the same thing out, and twice as many as anything else, when it is no choice. */
        const val USUAL = 3

        val ANY_WORDS = listOf("petek", "tester")

        /** Values that ask for nothing. */
        val NOTHING = setOf("", "0", "-1", "all", "any")
        val SORTS = Regex("sort|order", RegexOption.IGNORE_CASE)

        /** What turns pages or changes how the page looks, not which rows it shows and in which order. */
        val NO_CHOICE =
            Regex(
                "page|p|pg|offset|start|cursor|after|before|lang|language|locale|hl|theme|view|layout|format|display|style|export|" +
                    "download|print|action|do|cmd|op|method|token|per_?page|limit|size|page_?size|tab",
                RegexOption.IGNORE_CASE,
            )

        /** "No label", "Assigned to anybody": a choice, but the one the page may treat as none. */
        val NOBODY = Regex("^no\\b|nobody|anybody|heç kim|никто|никому", RegexOption.IGNORE_CASE)
        val CLEARS = Regex("clear|reset|remove|təmizlə|sıfırla|сброс|очист|temizle", RegexOption.IGNORE_CASE)

        fun queryOf(address: String): List<Pair<String, String>> =
            address
                .substringBefore('#')
                .substringAfter('?', "")
                .split('&')
                .filter { '=' in it }
                .map { decoded(it.substringBefore('=')) to decoded(it.substringAfter('=')) }

        fun decoded(text: String): String = runCatching { URLDecoder.decode(text, Charsets.UTF_8) }.getOrDefault(text)

        fun valueOf(
            address: String,
            key: String,
        ): String? = queryOf(address).firstOrNull { it.first == key }?.second

        fun keyOf(
            address: String,
            value: String,
        ): String? = queryOf(address).firstOrNull { it.second.trim() == value }?.first

        fun withValue(
            address: String,
            key: String,
            value: String,
        ): String {
            val bare = address.substringBefore('#')
            val kept =
                bare.substringAfter('?', "").split('&').filter { it.isNotEmpty() && decoded(it.substringBefore('=')) != key }
            return bare.substringBefore('?') + "?" + (kept + "$key=${URLEncoder.encode(value, Charsets.UTF_8)}").joinToString("&")
        }
    }
}
