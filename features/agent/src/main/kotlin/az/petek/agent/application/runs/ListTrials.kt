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
import az.petek.browser.domain.ListRow
import kotlin.math.ceil

/** What `list_checks` tries on one list: each trial begins with the page opened anew and says what it saw go wrong. */
internal class ListTrials(
    private val trace: RunTrace,
    private val driver: ListDriver,
    private val base: ListView,
    private val journal: ListJournal,
    private val checks: Set<String>,
) {
    private val headings = base.facts.columns.map { it.text }

    /** The trials this list gives reason for, the quickest and most telling first. */
    fun all(): List<ListTrial> =
        buildList {
            if (base.isSearchOnly) return ListAddressTrials(driver, base, journal).ofSearchOnly(checks)
            // Nothing can be compared in an empty list but what its address keeps.
            if (base.isEmptyList) return ListAddressTrials(driver, base, journal).all(checks.intersect(setOf(ListChecksRunFunction.STATE)))
            if (ListChecksRunFunction.COUNTS in checks && base.stated != null) add(ListTrial("the count of the list", ::counts))
            if (ListChecksRunFunction.FILTER in checks) addAll(filters())
            if (ListChecksRunFunction.SORT in checks) addAll(sortings())
            if (ListChecksRunFunction.PAGING in checks && base.facts.paging.next != null) add(ListTrial("the pages of the list", ::paging))
            if (ListChecksRunFunction.SEARCH in checks && base.facts.search != null) add(ListTrial("the search", ::search))
            addAll(ListAddressTrials(driver, base, journal).all(checks))
            addAll(ListRangeTrials(driver, base, journal).all(checks))
            addAll(ListOddTrials(driver, base, journal).all(checks))
            addAll(ListReturnTrials(driver, base, journal).all(checks, changes()))
        }

    /** What can be chosen here so that the rows change: a filter whose words the rows show, and a heading that sorts. */
    private fun changes(): List<ListReturnTrials.Change> {
        val shown =
            base.rows
                .flatMap { row -> row.leaves + row.cells.map { it.text } }
                .map { with(Choice) { it.plain() } }
                .toSet()
        val choice =
            base
                .filterGroups()
                .flatMap { it.second }
                .firstOrNull { !it.chosen && !it.isAll && it.plain in shown && !ListActs.does(it.name) }
        val heading =
            base.facts.columns
                .firstOrNull { it.press != null && it.text.isNotBlank() && headings.count(it.text::equals) == 1 }
                ?.text
        return listOfNotNull(
            choice?.let { made ->
                ListReturnTrials.Change("'${made.name}'") { start -> start.choice(made)?.let { driver.choose(it, start) } }
            },
            heading?.let { name -> ListReturnTrials.Change("the sorting by '$name'") { start -> press(start, name) } },
        )
    }

    private suspend fun counts(): List<ListFinding> {
        val view = driver.start()
        journal.judged += "its count"
        return listOfNotNull(countOf(view, "as it opens"))
    }

    private fun countOf(
        view: ListView,
        where: String,
    ): ListFinding? = view.wrongCount(driver.most)?.let { ListFinding("count $where", "$where it $it") }

    // --- sorting ---

    private fun sortings(): List<ListTrial> {
        val columns =
            base.facts.columns
                .filter { it.press != null && it.text.isNotBlank() }
                .groupBy { it.text }
                .values
                .mapNotNull { it.singleOrNull() }
                .take(MAX_COLUMNS)
                .map { column -> ListTrial("sorting by the heading '${column.text}'") { heading(column.text) } }
        val selects =
            base.facts.controls
                .filter { it.type == ListControl.Type.SELECT }
                .flatMap { control ->
                    val wishes = control.options.mapNotNull { option -> SortWish.of(option.label, headings)?.let { option.value to it } }
                    // One option that sounds like an order ("Latest" of the versions) makes no sorting.
                    if (wishes.size < 2 && !SORTS.containsMatchIn(control.name)) return@flatMap emptyList()
                    wishes.take(MAX_SORTINGS).map { (value, wish) ->
                        ListTrial("sorting '${wish.label}'") { sorting(control, value, wish) }
                    }
                }
        val menus =
            base.facts.controls
                .filter { it.type == ListControl.Type.MENU && SORTS.containsMatchIn(it.label) }
                .take(1)
                .map { menu -> ListTrial("the menu '${menu.label}'") { sortMenu(menu) } }
        val sorts = base.facts.controls.filter { it.type == ListControl.Type.SORT }
        val links =
            sorts
                .mapNotNull { link -> SortWish.ofLink(link.label, headings)?.let { link to it } }
                .take(MAX_LINKS)
                .map { (link, wish) -> ListTrial("sorting '${wish.label}'") { sortLink(link, wish) } }
        val due =
            sorts
                .filter { SortWish.asksWhatIsDue(it.label) }
                .take(1)
                .map { link -> ListTrial("sorting '${link.label}'") { undatedFirst(link) } }
        return selects + links + due + menus + columns
    }

    private suspend fun sorting(
        control: ListControl,
        value: String,
        wish: SortWish,
    ): List<ListFinding> {
        val start = driver.start()
        val now = start.control(control) ?: return emptyList()
        val view = driver.choose(Choice(now, wish.label, null, value), start) ?: return emptyList()
        return judged(start, view, wish)
    }

    /** A sorting that is a link, maybe in a closed menu: its address is opened, so nothing about the menu is judged. */
    private suspend fun sortLink(
        link: ListControl,
        wish: SortWish,
    ): List<ListFinding> {
        val start = driver.start()
        val view = linked(link, start) ?: return emptyList()
        return judged(start, view, wish, reload = false)
    }

    private suspend fun linked(
        link: ListControl,
        start: ListView,
    ): ListView? {
        if (ListActs.leadsToDeed(link.value, start.address)) return null
        return driver.visit(link.value)?.takeUnless { it.facts.lost || ShownList.pathOf(it.address) != ShownList.pathOf(start.address) }
    }

    /** "Earliest due date" is asked for to see what is due next; rows that say they have no date are not. */
    private suspend fun undatedFirst(link: ListControl): List<ListFinding> {
        val start = driver.start()
        val view = linked(link, start) ?: return emptyList()
        val undated = view.rows.map { NO_DATE.containsMatchIn(it.text) }
        // Rows without a date may stand on a later page; the list as it opened showed that there are some.
        if (false !in undated || (true !in undated && start.rows.none { NO_DATE.containsMatchIn(it.text) })) return emptyList()
        journal.judged += "'${link.label}'"
        if (!undated.first() || undated.lastIndexOf(false) < undated.indexOf(true)) return emptyList()
        return listOf(
            ListFinding(
                "undated ${link.label}",
                "sorted by '${link.label}' it begins with rows that have no date (${named(view.rows.first())})",
                ruled = false,
            ),
        )
    }

    private suspend fun sortMenu(menu: ListControl): List<ListFinding> {
        val found = mutableListOf<ListFinding>()
        val opened = driver.start().let { start -> driver.press(start.control(menu)?.selector ?: return emptyList(), start) }
        val wishes =
            opened
                ?.items()
                .orEmpty()
                .mapNotNull { SortWish.of(it.label, headings) }
                .take(MAX_SORTINGS)
        for (wish in wishes) {
            val start = driver.start()
            val open = driver.press(start.control(menu)?.selector ?: break, start) ?: break
            val item = open.items().firstOrNull { it.label == wish.label } ?: break
            val view = driver.press(item.selector, open) ?: continue
            found += judged(start, view, wish)
        }
        return found
    }

    private suspend fun judged(
        start: ListView,
        view: ListView,
        wish: SortWish,
        reload: Boolean = true,
    ): List<ListFinding> {
        val cells = wish.column(view) ?: return emptyList()
        val ways = ListOrder.ways(cells, wish.label, view.facts.language) ?: return emptyList()
        journal.judged += "'${wish.label}'"
        val wrong = if (wish.way == null) ways.isEmpty() else wish.way !in ways
        if (wrong) return listOf(ListFinding("sort ${wish.label}", "sorted by '${wish.label}' it shows ${shown(cells)}", ruled = wish.sure))
        val lost = listOfNotNull(lostRows(start, view, wish.label))
        return if (!reload) lost else lost + kept(view, "the sorting '${wish.label}'", ordered = wish)
    }

    private suspend fun heading(name: String): List<ListFinding> {
        val start = driver.start()
        val first = press(start, name) ?: return emptyList()
        val second = press(first, name) ?: return emptyList()
        val found = mutableListOf<ListFinding>()
        val looks = listOf(first, second).map { it to waysOf(it, name) }
        val said = looks.map { (view, _) -> view.columnNamed(name)?.let { SAID[it.sorted.lowercase()] } }
        for ((look, way) in looks.zip(said)) {
            val (view, ways) = look
            if (way == null || ways == null) continue
            journal.judged += "sorting by '$name'"
            if (way in ways) continue
            val cells = shown(view.column(headings.indexOf(name)).orEmpty())
            // Sorted the other way round than the page says: maybe only the sign is wrong.
            found +=
                ListFinding("sort $name", "sorted by '$name' (${way.said()}, as the page says) it shows $cells", ruled = ways.isEmpty())
        }
        if (said.all { it == null } && claims(start, first, name) && claims(first, second, name)) {
            val known = looks.mapNotNull { it.second }
            if (known.size == looks.size) {
                journal.judged += "sorting by '$name'"
                val cells = shown(second.column(headings.indexOf(name)).orEmpty())
                if (known.all { it.isEmpty() }) found += ListFinding("sort $name", "sorted by '$name' it shows $cells")
                val asked = listOf(first, second).map { wayIn(it.address) }
                if (asked.toSet() == Way.entries.toSet() && known[0].size == 1 && known[0] == known[1]) {
                    val both = "its address says first ${asked.joinToString(" and then ") { it!!.said() }}, but both times it shows $cells"
                    found += ListFinding("sort $name", "sorted by '$name' $both")
                }
            }
        }
        if (found.isEmpty()) lostRows(start, first, name)?.let { found += it }
        return found.distinctBy { it.key }
    }

    private suspend fun press(
        view: ListView,
        name: String,
    ): ListView? = view.columnNamed(name)?.press?.let { driver.press(it, view) }

    private fun ListView.columnNamed(name: String) = facts.columns.singleOrNull { it.text == name }

    private fun waysOf(
        view: ListView,
        name: String,
    ): Set<Way>? {
        val index = view.facts.columns.indexOfFirst { it.text == name }
        if (index < 0) return null
        return ListOrder.ways(view.column(index) ?: return null, name, view.facts.language)
    }

    /** Whether the press did anything a visitor would take for a sorting. */
    private fun claims(
        from: ListView,
        to: ListView,
        name: String,
    ): Boolean = to.address != from.address || to.ids != from.ids || to.columnNamed(name)?.look != from.columnNamed(name)?.look

    /** Which way the address asks for (`?dir=desc`, `?sort=-name`); null when it does not say. */
    private fun wayIn(address: String): Way? {
        val query = address.substringAfter('?', "")
        return when {
            DESCENDING.containsMatchIn(query) -> Way.DOWN
            ASCENDING.containsMatchIn(query) -> Way.UP
            else -> null
        }
    }

    /** Sorting shows the same things in another order: on a list that is whole, none may go. */
    private fun lostRows(
        start: ListView,
        view: ListView,
        name: String,
    ): ListFinding? {
        if (start.facts.partial || start.stated?.total != start.ids.size || view.facts.lost) return null
        val gone = start.facts.rows.filter { ListView.idOf(it) !in view.ids }
        if (gone.isEmpty()) return null
        return ListFinding(
            "lost $name",
            "sorted by '$name' it leaves out ${gone.size} of its ${start.ids.size} rows (${named(gone.first())})",
        )
    }

    private fun shown(cells: List<ListCell>): String {
        val texts =
            cells.map {
                it.text
                    .lines()
                    .first()
                    .ifBlank { "(empty)" }
                    .take(MAX_VALUE)
            }
        // The place where the order breaks says more than the beginning.
        return texts.take(MAX_SHOWN).joinToString() + if (texts.size > MAX_SHOWN) ", …" else ""
    }

    private fun Way.said() = if (this == Way.UP) "ascending" else "descending"

    // --- filters ---

    private fun filters(): List<ListTrial> {
        val values =
            base.facts.rows
                .flatMap { row -> row.leaves + row.cells.map { it.text } }
                .map { with(Choice) { it.plain() } }
                .toSet()
        return base
            .filterGroups()
            // Nothing tells whether a filter works when no row shows what it chooses by and it promises no number.
            .filter { (_, choices) -> choices.any { !it.isAll && it.plain in values } || choices.count { it.count != null } > 1 }
            .sortedByDescending { (_, choices) -> choices.count { !it.isAll && it.plain in values } }
            .take(MAX_FILTERS)
            .map { (name, choices) ->
                val key = groupKey(choices.first().control)
                ListTrial("the filter '${name.ifBlank { choices.joinToString(" / ") { it.name } }.take(MAX_LABEL)}'") { filter(key, name) }
            }
    }

    private fun groupKey(control: ListControl) = control.type to control.group

    private fun ListView.filterGroups(): List<Pair<String, List<Choice>>> {
        val selects =
            facts.controls.filter { it.type == ListControl.Type.SELECT && !it.nested }.map { control ->
                control.name to control.options.map { Choice.of(control, it.label, it.value, it.value == control.value) }
            }
        val groups =
            facts.controls
                .filter { it.type in PRESSED }
                .groupBy(::groupKey)
                .values
                .map { group -> group.first().name to group.map { Choice.of(it, it.label) } }
        return (selects + groups).filter { (name, choices) ->
            val told = choices.filterNot { it.isAll }
            told.isNotEmpty() && choices.size > 1 && !SORTS.containsMatchIn(name) &&
                told.any { choice ->
                    choice.name.any(Char::isLetter)
                } &&
                told.count { SortWish.of(it.name) != null } < 2
        }
    }

    private suspend fun filter(
        key: Pair<ListControl.Type, String>,
        name: String,
    ): List<ListFinding> {
        val choices = base.filterGroups().first { (_, all) -> groupKey(all.first().control) == key }.second
        val attribute = Attribute.of(base, choices, name)
        val values = attribute?.let { base.rows.mapNotNull(it::of).toSet() }.orEmpty()
        val telling =
            choices
                .filter {
                    !it.chosen && !ListActs.does(it.name) && (!it.isAll || it.count != null) &&
                        (it.plain in values || it.count != null)
                }.sortedByDescending { (if (it.plain in values) 2 else 0) + (if (it.count != null) 1 else 0) }
                .take(MAX_CHOICES)
        val found = mutableListOf<ListFinding>()
        // What each counter promised, and how many there were.
        val counted = mutableListOf<Triple<Choice, Set<Int>, Int>>()
        choices.firstOrNull { it.chosen && it.count != null }?.let { first ->
            base.size(driver.most)?.let { counted += Triple(first, setOf(first.count!!), it) }
        }
        telling.forEachIndexed { index, choice ->
            val start = driver.start()
            val now = start.choice(choice) ?: return@forEachIndexed
            val view = driver.choose(now, start) ?: return@forEachIndexed
            if (ShownList.pathOf(view.address) != ShownList.pathOf(start.address)) return@forEachIndexed
            val taken = view.choice(choice)
            if (now.value == null && view.ids == start.ids && view.address == start.address && taken?.chosen != true) return@forEachIndexed
            if (attribute != null && choice.plain in values) {
                journal.judged += "the filter '${choice.name}'"
                val others = view.rows.filter { row -> attribute.of(row).let { it != null && it != choice.plain } }
                if (others.isNotEmpty()) {
                    val example = "${named(others.first())} is '${attribute.of(others.first())}'"
                    found +=
                        ListFinding(
                            "filter ${choice.name}",
                            "with '${choice.name}' chosen it still shows ${others.size} other rows ($example)",
                        )
                }
                val gone = start.rows.filter { attribute.of(it) == choice.plain && ListView.idOf(it) !in view.ids }
                if (others.isEmpty() && gone.isNotEmpty() && view.isWhole(driver.most)) {
                    found +=
                        ListFinding(
                            "left out ${choice.name}",
                            "with '${choice.name}' chosen it leaves out ${named(gone.first())}, which is '${choice.name}'",
                        )
                }
            }
            if (choice.count != null) {
                view.size(driver.most)?.let { size -> counted += Triple(choice, setOfNotNull(choice.count, taken?.count), size) }
            }
            countOf(view, "with '${choice.name}' chosen")?.let { found += it }
            if (index == 0 && found.isEmpty()) {
                found += takenBack(start, view, choice)
                found +=
                    kept(
                        driver.start().let { again ->
                            again.choice(choice)?.let { driver.choose(it, again) }
                        } ?: return@forEachIndexed,
                        "the filter '${choice.name}'",
                        opensRow = !UNREAD.containsMatchIn(choice.name),
                    )
            }
        }
        found += wrongCounters(counted)
        return found
    }

    /** A counter may count something else than rows (what is unread); it is held to them only where another one of the filter is right. */
    private fun wrongCounters(counted: List<Triple<Choice, Set<Int>, Int>>): List<ListFinding> {
        val (right, wrong) = counted.partition { (_, promised, size) -> size in promised }
        if (right.none { it.third > 0 }) return emptyList()
        journal.judged += "the counters ${right.joinToString { "'${it.first.name}'" }}"
        return wrong.map { (choice, promised, size) ->
            ListFinding("counter ${choice.name}", "'${choice.name}' promises ${promised.first()} rows, but shows $size")
        }
    }

    /** Taking the choice back must bring back the first list. */
    private suspend fun takenBack(
        start: ListView,
        view: ListView,
        choice: Choice,
    ): List<ListFinding> {
        if (view.ids == start.ids) return emptyList()
        val group =
            view
                .filterGroups()
                .firstOrNull { (_, all) ->
                    groupKey(all.first().control) == groupKey(choice.control)
                }?.second
                .orEmpty()
        val back =
            if (choice.control.type == ListControl.Type.CHECKBOX) {
                group.firstOrNull { it.plain == choice.plain && it.chosen }
            } else {
                val first =
                    start
                        .filterGroups()
                        .firstOrNull { (_, all) ->
                            groupKey(all.first().control) == groupKey(choice.control)
                        }?.second
                        .orEmpty()
                first.singleOrNull { it.chosen }?.let { was -> group.firstOrNull { it.plain == was.plain && it.value == was.value } }
            } ?: return emptyList()
        val again = driver.choose(back, view) ?: return emptyList()
        if (again.facts.lost || ShownList.pathOf(again.address) != ShownList.pathOf(start.address)) return emptyList()
        journal.judged += "taking a filter back"
        if (again.ids.toSet() == start.ids.toSet()) return emptyList()
        return listOf(
            ListFinding(
                "taken back ${choice.name}",
                "after '${choice.name}' was chosen and taken back it shows ${again.ids.size} rows, not the ${start.ids.size} it began with",
            ),
        )
    }

    /** What stood in the address stays: after a reload, and after a row was opened and left again. */
    private suspend fun kept(
        view: ListView,
        what: String,
        ordered: SortWish? = null,
        /** Not under "Unread": opening a row there is what takes it off the list. */
        opensRow: Boolean = true,
    ): List<ListFinding> {
        if (ListChecksRunFunction.STATE !in checks || view.address == base.address || view.facts.partial ||
            view.facts.lost
        ) {
            return emptyList()
        }

        fun differs(other: ListView): Boolean {
            if (ordered == null) return other.ids.toSet() != view.ids.toSet()
            val ways = ordered.column(other)?.let { ListOrder.ways(it, ordered.label, other.facts.language) } ?: return false
            return ordered.way?.let { it !in ways } ?: ways.isEmpty()
        }
        val reloaded = driver.reload() ?: return emptyList()
        if (reloaded.facts.lost && !view.facts.lost) return emptyList()
        journal.judged += "$what after a reload"
        if (differs(reloaded)) return listOf(ListFinding("reload $what", "its address keeps $what, but after a reload it shows other rows"))
        if (ordered != null || !opensRow) return emptyList()
        val back = driver.openAndBack(reloaded) ?: return emptyList()
        if (back.view.facts.lost) return emptyList()
        journal.judged += "$what after going back"
        // Being opened may be what took the row off the list ("not seen yet").
        if (!differs(back.view) || back.view.ids.toSet() == reloaded.ids.toSet() - back.opened) return emptyList()
        return listOf(ListFinding("back $what", "after a row is opened and left again, $what is gone and it shows other rows"))
    }

    // --- paging ---

    private suspend fun paging(): List<ListFinding> {
        val first = driver.start()
        val second = driver.press(first.facts.paging.next ?: return emptyList(), first) ?: return emptyList()
        if (second.facts.lost || first.facts.partial ||
            ShownList.pathOf(second.address) != ShownList.pathOf(first.address)
        ) {
            return emptyList()
        }
        val turned =
            second.address != first.address || second.facts.paging.current != first.facts.paging.current || second.stated != first.stated
        if (!turned && second.ids == first.ids) return emptyList()
        val found = mutableListOf<ListFinding>()
        journal.judged += "its pages"
        repeated(first, second)?.let { found += it }
        countOf(second, "on page 2")?.let { found += it }
        if (found.isNotEmpty()) return found
        found += total(first, second)
        if (found.isNotEmpty()) return found
        val again = driver.start().let { start -> driver.press(start.facts.paging.next ?: return emptyList(), start) } ?: return emptyList()
        found += kept(again, "page 2")
        if (found.isNotEmpty()) return found
        val previous = driver.reload()?.takeIf { it.ids == again.ids } ?: again
        val back =
            previous.facts.paging.previous
                ?.let { driver.press(it, previous) } ?: return found
        if (!back.facts.lost && back.ids.toSet() != first.ids.toSet()) {
            found += ListFinding("previous page", "going to page 2 and back to the page before shows other rows than page 1 did")
        }
        return found
    }

    /** Rows both pages show; the page's own top rows (kept on every page without a word) are not told. */
    private fun repeated(
        first: ListView,
        second: ListView,
    ): ListFinding? {
        val before = first.rows.associateBy(ListView::idOf)
        val twice = second.rows.filter { row -> before[ListView.idOf(row)]?.text == row.text }
        if (twice.isEmpty()) return null
        if (twice.size == second.rows.size && twice.size == first.rows.size) {
            return ListFinding("same page", "page 2 shows the same ${twice.size} rows as page 1")
        }
        val top = twice.size
        val onTop = first.rows.take(top).map(ListView::idOf) == twice.map(ListView::idOf) && second.rows.take(top) == twice
        // Two lines of a log may well say the same; two rows with one address are one thing.
        if (onTop || twice.any { it.key.isEmpty() }) return null
        return ListFinding("repeated row", "page 2 shows ${named(twice.first())} again, which was on page 1")
    }

    /** All pages together must have as many rows as the page says there are. */
    private suspend fun total(
        first: ListView,
        second: ListView,
    ): List<ListFinding> {
        val total = first.stated?.total ?: return emptyList()
        val size = first.ids.size
        if (size == 0 || first.facts.rows.any { it.pinned || it.nested } || second.stated?.total != total) return emptyList()
        val pages = ceil(total.toDouble() / size).toInt()
        var count = size + second.ids.size
        if (pages <= MAX_PAGES) {
            var view = second
            var turned = 2
            while (view.facts.paging.next != null && turned <= MAX_PAGES) {
                view = driver.press(view.facts.paging.next!!, view)?.takeIf { !it.facts.lost && it.ids.isNotEmpty() } ?: return emptyList()
                turned++
                count += view.ids.size
            }
            if (view.facts.paging.next != null) return emptyList()
        } else {
            val number = second.facts.paging.lastNumber
            if (second.ids.size != size || number <= 2) return emptyList()
            val last = driver.press(second.facts.paging.last ?: return emptyList(), second) ?: return emptyList()
            if (last.facts.lost || last.ids.isEmpty() || last.facts.paging.next != null) return emptyList()
            if (last.facts.paging.current != number) return emptyList()
            count = (number - 1) * size + last.ids.size
        }
        if (count == total) return emptyList()
        return listOf(ListFinding("total", "it says \"${first.stated.sentence}\", but its pages have $count rows together"))
    }

    // --- search ---

    /** Two words of two rows; a search over something else than what the rows show finds neither, and only looks wrong. */
    private suspend fun search(): List<ListFinding> {
        val says =
            base.facts.search
                ?.says
                .orEmpty()
        val asked = headings.indices.filter { headings[it].length > 2 && says.contains(headings[it].trimEnd('s'), ignoreCase = true) }
        val words =
            base.rows
                .mapNotNull { row ->
                    ListWords.all(row, asked.firstOrNull()).firstOrNull(::names)?.let { row to it }
                }.distinctBy { it.second.lowercase() }
                .sortedByDescending { (_, word) ->
                    ListWords.isPlain(word)
                }
        if (words.isEmpty() || (words.size < 2 && base.rows.size > 1)) return emptyList()
        val missed = mutableListOf<Pair<ListRow, String>>()
        var hit: Pair<String, ListView>? = null
        for ((row, word) in words.take(2)) {
            val view = lookFor(word) ?: return emptyList()
            when {
                ListView.idOf(row) in view.ids -> hit = hit ?: (word to view)

                view.isWhole(driver.most) || (view.ids.isEmpty() && view.facts.saysNone) -> missed += row to word

                // It may be on another page of what was found.
                else -> return emptyList()
            }
        }
        for ((row, word) in missed.take(1)) {
            // The site may search names only, and the word may be an owner's: then another word of the row does find it.
            val more = ListWords.others(row, word).map { row to it } + if (hit == null) elsewhere(row) else emptyList()
            for ((asked, other) in more) {
                val view = lookFor(other) ?: return emptyList()
                if (ListView.idOf(asked) in view.ids || !(view.isWhole(driver.most) || view.facts.saysNone)) return emptyList()
            }
            journal.judged += "the search"
            return listOf(ListFinding("search", "searching for '$word' does not find ${named(row)}", ruled = false))
        }
        val (word, view) = hit ?: return emptyList()
        // Nothing was asked when the list stayed as it was.
        if (view.ids == base.ids && view.address == base.address) return emptyList()
        journal.judged += "the search"
        val signs = signs(word) + listOfNotNull(countsOne(view))
        // The letters i and ı change with the language's capitals.
        if (ListWords.isPlain(word)) otherCase(word, view)?.let { return signs + it }
        // A database may know the capitals of a to z only.
        val accented = base.rows.firstNotNullOfOrNull { ListWords.accented(it) } ?: return signs
        val shown = lookFor(accented)?.takeIf { it.ids.isNotEmpty() } ?: return signs
        return signs + listOfNotNull(otherCase(accented, shown))
    }

    /** A word of another row for each column that [row] leaves empty: the search may look there and nowhere else. */
    private fun elsewhere(row: ListRow): List<Pair<ListRow, String>> =
        row.cells.indices
            .filter { ListWords.of(row, it) == null }
            .mapNotNull { column -> base.rows.firstNotNullOfOrNull { other -> ListWords.of(other, column)?.let { other to it } } }
            .take(MAX_ELSEWHERE)

    /** A search that found one thing is where a counter meets a one. */
    private fun countsOne(view: ListView): ListFinding? =
        view.facts.lines
            .firstNotNullOfOrNull { CounterText.problem(it, view.facts.language) }
            ?.takeIf { view.ids.size == 1 }
            ?.let { ListFinding("one", "for one row it $it", ruled = false) }

    /** What half of the rows say (whose they are, where they are) names none of them. */
    private fun names(word: String): Boolean =
        base.rows.count { it.text.contains(word, ignoreCase = true) }.let { it == 1 || it * 2 < base.rows.size }

    /** What the search says otherwise to [word], for which it showed [view], once it is written in small or capital letters. */
    private suspend fun otherCase(
        word: String,
        view: ListView,
    ): ListFinding? {
        for (written in listOf(word.lowercase(), word.uppercase()).filter { it != word }) {
            val other = lookFor(written) ?: continue
            if (other.facts.lost && !other.facts.saysNone) continue
            if (other.ids.toSet() == view.ids.toSet()) continue
            val same = other.ids.size == view.ids.size
            val said =
                if (same) {
                    "searching for '$written' shows other rows than for '$word'"
                } else {
                    "searching for '$written' shows ${other.ids.size} rows, for '$word' ${view.ids.size}"
                }
            return ListFinding("search case", said, ruled = false)
        }
        return null
    }

    /**
     * `%` and `_` are signs like any other to a visitor, but "anything" to a database asked without care. Told only when one
     * finds more than a word nobody wrote does, and no row found has the sign.
     */
    private suspend fun signs(word: String): List<ListFinding> {
        if (word.length < LEAST_JOKER || !word.all(Char::isLetterOrDigit)) return emptyList()
        val nothing = lookFor(NONSENSE) ?: return emptyList()
        for (sign in WILD) {
            val signed = lookFor(sign)?.takeIf { !it.facts.lost } ?: continue
            if (signed.ids.size <= nothing.ids.size || signed.rows.any { sign in it.text || sign in it.key }) continue
            // The search may read texts the rows do not show, or leave signs out: "p%k" finds "petek" only where % means anything.
            val hidden = if (sign == "%") "${word.first()}%${word.last()}" else word.replaceRange(1, 2, "_")
            val met = lookFor(hidden)?.takeIf { !it.facts.lost } ?: continue
            if (met.rows.none { row ->
                    row.text.contains(word, ignoreCase = true) && !row.text.contains(hidden, ignoreCase = true)
                }
            ) {
                continue
            }
            // A search that takes every sign for a gap finds the same rows by any other sign; "#" alone may start a search for a tag.
            val gap = lookFor(hidden.replace(sign, "~"))
            if (gap != null && !gap.facts.lost && gap.rows.any { it.text.contains(word, ignoreCase = true) }) continue
            val none = "a word nobody wrote shows ${nothing.ids.size}"
            val said = "searching for '$sign' shows ${signed.ids.size} rows without that sign, $none"
            return listOf(ListFinding("search sign", said, ruled = false))
        }
        return emptyList()
    }

    private suspend fun lookFor(word: String): ListView? {
        val start = driver.start()
        return driver.search(word, start)?.takeIf {
            ShownList.pathOf(it.address) == ShownList.pathOf(start.address) && NewAddress.sameSite(it.address, start.address)
        }
    }

    // --- shared ---

    private fun ListView.control(wanted: ListControl): ListControl? =
        facts.controls.firstOrNull { it.type == wanted.type && it.label == wanted.label && it.group == wanted.group }

    private fun ListView.choice(wanted: Choice): Choice? =
        filterGroups()
            .flatMap { it.second }
            .filter { it.control.type == wanted.control.type && it.plain == wanted.plain && it.value == wanted.value }
            .let { same -> same.firstOrNull { it.control.group == wanted.control.group } ?: same.singleOrNull() }

    private fun ListView.items(): List<ListControl> = facts.controls.filter { it.type == ListControl.Type.ITEM }

    private fun named(row: ListRow): String =
        "'${row.title.ifBlank { row.text.lines().first() }.take(MAX_LABEL)}'" +
            row.key
                .takeIf { it.startsWith("/") }
                ?.let { " ($it)" }
                .orEmpty()

    private companion object {
        const val MAX_ELSEWHERE = 2
        const val MAX_COLUMNS = 6
        const val MAX_SORTINGS = 5
        const val MAX_LINKS = 6
        const val NONSENSE = "zqxjvwk"
        const val LEAST_JOKER = 4
        val WILD = listOf("%", "_")
        const val MAX_FILTERS = 5
        const val MAX_CHOICES = 4
        const val MAX_PAGES = 5
        const val MAX_SHOWN = 8
        const val MAX_VALUE = 30
        const val MAX_LABEL = 60
        val PRESSED = setOf(ListControl.Type.LINK, ListControl.Type.TAB, ListControl.Type.CHECKBOX, ListControl.Type.RADIO)
        val SAID = mapOf("ascending" to Way.UP, "descending" to Way.DOWN)
        val SORTS = Regex("\\bsort|\\border(?:ed)? ?by|sırala|çeşidlə|сортир|упорядоч", RegexOption.IGNORE_CASE)
        val DESCENDING = Regex("(?:=|[-_:. ]|%20)desc(?:ending)?\\b|=-\\p{L}", RegexOption.IGNORE_CASE)
        val ASCENDING = Regex("(?:=|[-_:. ]|%20)asc(?:ending)?\\b", RegexOption.IGNORE_CASE)
        val NO_DATE =
            Regex(
                "(?<!\\p{L})no (?:due )?date(?!\\p{L})|(?<!\\p{L})no deadline|(?:son )?tarix(?:i)? yoxdur|müddətsiz|без срока",
                RegexOption.IGNORE_CASE,
            )
        val UNREAD =
            Regex(
                "(?<!\\p{L})(?:unread|unseen|new|oxunmamış|yeni|непрочитан\\p{L}*|новы[ейх]|новое|okunmamış)(?!\\p{L})",
                RegexOption.IGNORE_CASE,
            )
    }
}
