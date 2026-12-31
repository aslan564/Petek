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

package az.petek.explorer.domain

import az.petek.explorer.domain.SiteModelAccumulator.Companion.ANONYMOUS

/** A page whose list a tester works with: [open] is how a run function opens it, [urlPattern] the page's own pattern. */
data class ListPage(
    val urlPattern: String,
    val open: String,
    val reachableBy: Set<String>,
)

/** Which pages of a site show a list worth sorting, filtering and paging. */
object ListPages {
    /** The most pages of one draft: each takes a tester a few minutes. */
    const val MAX = 8
    private const val LISTED = '>'

    /** Before a table with nothing to choose, after one with a search or a filter. */
    private const val FILLED = 6

    /** The most letters of a button that only sorts or filters ("Sort by newest"). */
    private const val SHORT = 24
    private val WRITES = Regex("[/=][_-]?(?:new|create|add|edit)/?(?:[?#]|$)", RegexOption.IGNORE_CASE)
    private val CHOICES =
        Regex(
            "(?<!\\p{L})(?:sort(?:s|ed|ing|by)?|order[ _-]?by|ordering|filter(?:s|ed|ing)?|status(?:es)?|categor(?:y|ies)|durum|" +
                "(?:sırala|süzgəc|kateqoriya|filtre|kategori|сортир|фильтр|категор)\\p{L}*)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    private val GLUED = Regex("(?<=[a-z])(?=[A-Z])")

    /** Whole words only: "Order now", "Border colour" and "Resort map" sort nothing. */
    private fun chooses(words: String): Boolean = CHOICES.containsMatchIn(GLUED.replace(words, " "))

    /**
     * One page per template, those with the most to work with first: a page that offers a choice or a search, then a table,
     * then a plain list; before all of them the pages the owner asked about ([area]), even when their list was not
     * recognised: the step looks for itself and says so when there is none. A page of one object (`/projects/{id}`) is
     * taken when it has a table and a list leads to it; a page that only makes or edits one thing is not. A page that lists
     * what the draft itself makes ([filled], as [listedAs] calls it) has something to work with by then, however empty it was.
     */
    fun of(
        model: SiteModel,
        area: AskedArea = AskedArea.of(null, model.target),
        filled: Set<String> = emptySet(),
        most: Int = MAX,
    ): List<ListPage> =
        model.pages
            .filter { it.urlPattern.startsWith("/") }
            .filterNot { WRITES.containsMatchIn(it.urlPattern) }
            // Lists are only read, but those for who runs the site only where the owner gave their address.
            .filter { open(it, area) }
            .map { page ->
                val own = listedAs(page.urlPattern) in filled && !UrlPatterns.hasId(page.urlPattern)
                page to maxOf(weight(page, model, area.of(page) != Asked.NO), if (own) FILLED else 0)
            }.filter { (_, weight) -> weight > 0 }
            .sortedWith(compareByDescending<Pair<PageModel, Int>> { (page, _) -> area.of(page) }.thenByDescending { (_, weight) -> weight })
            .mapNotNull { (page, _) -> listPageOf(page, model, area) }
            .distinctBy { it.urlPattern }
            .take(most)

    /** What the list at [pattern] holds, by the last part of its address: `tickets` for `/shop/tickets`. */
    fun listedAs(pattern: String): String =
        pattern
            .substringBefore('?')
            .trimEnd('/')
            .substringAfterLast('/')
            .lowercase()

    private fun weight(
        page: PageModel,
        model: SiteModel,
        asked: Boolean,
    ): Int {
        // A button that sorts or filters stands by a list, whatever the list is built of.
        val sorts = model.actions.any { it.pageId == page.id && it.name.length <= SHORT && chooses(it.name) }
        val lists =
            sorts || page.lists.isNotEmpty() || model.pages.any { it.urlPattern == "${page.urlPattern.trimEnd('/')}/${UrlPatterns.ID}" }
        val chooses =
            sorts ||
                page.forms.any { form ->
                    form.fields.any { it.type == "search" || chooses("${it.name} ${it.label}") }
                }
        if (!page.table && ((!lists && !page.rows) || UrlPatterns.hasId(page.urlPattern))) {
            return if (!asked || UrlPatterns.hasId(page.urlPattern)) {
                0
            } else if (chooses) {
                5
            } else {
                1
            }
        }
        return listOf((lists || page.rows) to 1, page.table to 2, chooses to 4).sumOf { (has, worth) -> if (has) worth else 0 }
    }

    private fun open(
        page: PageModel,
        area: AskedArea,
    ): Boolean = !LinkPolicy.isAdminPage(page.urlPattern) || area.covers(page.urlPattern)

    /**
     * How [page] is opened and by whom: the page of an object through a list that may be opened too, by those who can open both,
     * rather one that those who signed in were seen on; failing that, a list everyone sees is open to them as well.
     */
    private fun listPageOf(
        page: PageModel,
        model: SiteModel,
        area: AskedArea,
    ): ListPage? {
        if (!UrlPatterns.hasId(page.urlPattern)) return ListPage(page.urlPattern, page.address, page.reachableBy)
        return model.pages
            .filter { page.urlPattern in it.lists && !UrlPatterns.hasId(it.urlPattern) && open(it, area) }
            .map { it to (it.reachableBy intersect page.reachableBy) }
            .maxByOrNull { (_, seen) -> (seen - ANONYMOUS).size }
            ?.let { (list, seen) ->
                val open = (seen - ANONYMOUS).isEmpty() && ANONYMOUS in list.reachableBy
                list to if (open) page.reachableBy else seen
            }?.takeIf { (_, roles) -> roles.isNotEmpty() }
            ?.let { (list, roles) ->
                ListPage(page.urlPattern, "${list.address}$LISTED${page.urlPattern.replace(UrlPatterns.ID, "*")}", roles)
            }
    }
}
