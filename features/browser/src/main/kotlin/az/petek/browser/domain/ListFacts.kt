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

package az.petek.browser.domain

/**
 * The main list of the current page as a visitor sees it, with everything that sorts, filters, searches or pages it
 * ([BrowserSession.listFacts]). Read by code only, for checks that compare what the page says with what its list shows.
 */
data class ListFacts(
    /** Names the list for the next reading, whatever it holds by then. */
    val mark: String,
    val rows: List<ListRow>,
    /** The columns of a table, in order; empty for any other list. */
    val columns: List<ListColumn> = emptyList(),
    val controls: List<ListControl> = emptyList(),
    /** The links to this very page that ask it for something in their address, those of closed menus too. */
    val ways: List<ListWay> = emptyList(),
    /** The same in the rows: a label or a name that shows only what has it. */
    val chips: List<ListWay> = emptyList(),
    val search: ListSearch? = null,
    /** The sentences with a number around the list ("Showing 1-20 of 57"). */
    val lines: List<String> = emptyList(),
    val paging: ListPaging = ListPaging(),
    /** The list that was read before is not on the page any more. */
    val lost: Boolean = false,
    /** The page says that there is nothing. */
    val saysNone: Boolean = false,
    /** Headings stand between the rows, so the rows have an order in each group only. */
    val grouped: Boolean = false,
    /** Only a part of the list is on the page: more loads by scrolling or by a button. */
    val partial: Boolean = false,
    /** The page says that it is still loading. */
    val busy: Boolean = false,
    val language: String = "",
)

data class ListRow(
    /** The address (or id) of the thing the row stands for; empty when the row has none of its own. */
    val key: String,
    val text: String,
    val title: String = "",
    /** The cells of a table's row; empty for any other list. */
    val cells: List<ListCell> = emptyList(),
    /** The shortest texts of the row: a badge, a name, a price. */
    val leaves: List<String> = emptyList(),
    /** The exact times the row names (`<time datetime>`). */
    val times: List<String> = emptyList(),
    /** What stands beside each of [times], with its own words: `Added 2 days ago`. */
    val timeWords: List<String> = emptyList(),
    /** The links of the row that open in this tab, the one that opens the thing first; some may do something to it instead. */
    val links: List<ListLink> = emptyList(),
    /** It keeps its place whatever the order: pinned, sponsored. */
    val pinned: Boolean = false,
    /** It belongs to the row above it. */
    val nested: Boolean = false,
)

data class ListLink(
    val selector: String,
    val text: String,
    /** Path, query and fragment. */
    val address: String,
)

data class ListCell(
    val text: String,
    /** The value the page itself keeps for sorting, or the exact time behind a "2 days ago"; empty for none. */
    val exact: String = "",
)

data class ListColumn(
    val text: String,
    /** Selector of what sorts by the column; null when nothing does. */
    val press: String? = null,
    /** `aria-sort`; empty when the page does not say. */
    val sorted: String = "",
    /** How the heading looks (its classes and signs), to tell whether pressing it changed anything. */
    val look: String = "",
    val wide: Boolean = false,
)

/** Something beside a list that chooses what it shows: a `select`, or one of a [group] of links, tabs or boxes. */
data class ListControl(
    val type: Type,
    val group: String,
    /** What the group is called, or the select. */
    val name: String,
    val label: String,
    val selector: String,
    val chosen: Boolean = false,
    val options: List<ListOption> = emptyList(),
    /** The value of the select now; the address a link leads to. */
    val value: String = "",
    /** The button that applies the choice; null when choosing is enough, empty when nobody can tell which button does. */
    val submit: String? = null,
    /** Some options stand under others, so one covers several. */
    val nested: Boolean = false,
) {
    enum class Type {
        SELECT,
        LINK,
        TAB,
        CHECKBOX,
        RADIO,
        MENU,
        ITEM,

        /** A link that sorts the list, maybe inside a closed menu: [group] is the parameter it sets, [value] its address. */
        SORT,
    }
}

/** A link that shows the same page asked differently: its words and where it leads. */
data class ListWay(
    val label: String,
    val address: String,
    /** Selector of the menu or the row of links it stands in: choices of one group take each other's place. */
    val group: String = "",
)

data class ListOption(
    val value: String,
    val label: String,
)

data class ListSearch(
    val selector: String,
    /** Its label and its placeholder. */
    val says: String = "",
    /** The button that searches; null when there is none, empty when nobody can tell which button does. */
    val submit: String? = null,
    /** It says in so many words that it searches, and all its form can do is open this very page again. */
    val opensThisPage: Boolean = false,
)

/** How the list is paged: selectors of what turns the page, null when it cannot be pressed now. */
data class ListPaging(
    val next: String? = null,
    val previous: String? = null,
    /** The highest page number that can be pressed. */
    val last: String? = null,
    val lastNumber: Int = 0,
    /** The page shown now; 0 when the page does not say. */
    val current: Int = 0,
)
