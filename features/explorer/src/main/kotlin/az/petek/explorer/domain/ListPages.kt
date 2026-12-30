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
    private val WRITES = Regex("[/=][_-]?(?:new|create|add|edit)/?(?:[?#]|$)", RegexOption.IGNORE_CASE)
    private val CHOICES = Regex("sort|order|filter|status|category|sırala|süzgəc|kateqoriya|сортир|фильтр|категор", RegexOption.IGNORE_CASE)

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
    ): List<ListPage> =
        model.pages
            .filter { it.urlPattern.startsWith("/") }
            .filterNot { WRITES.containsMatchIn(it.urlPattern) }
            .map { page ->
                val own = listedAs(page.urlPattern) in filled && !UrlPatterns.hasId(page.urlPattern)
                page to maxOf(weight(page, model, area.of(page) != Asked.NO), if (own) FILLED else 0)
            }.filter { (_, weight) -> weight > 0 }
            .sortedWith(compareByDescending<Pair<PageModel, Int>> { (page, _) -> area.of(page) }.thenByDescending { (_, weight) -> weight })
            .mapNotNull { (page, _) -> addressOf(page, model)?.let { ListPage(page.urlPattern, it, page.reachableBy) } }
            .distinctBy { it.urlPattern }
            .take(MAX)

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
        val lists = page.lists.isNotEmpty() || model.pages.any { it.urlPattern == "${page.urlPattern.trimEnd('/')}/${UrlPatterns.ID}" }
        val chooses =
            page.forms.any { form ->
                form.fields.any { it.type == "search" || CHOICES.containsMatchIn("${it.name} ${it.label}") }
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

    private fun addressOf(
        page: PageModel,
        model: SiteModel,
    ): String? {
        if (!UrlPatterns.hasId(page.urlPattern)) return page.urlPattern
        val list = model.pages.firstOrNull { page.urlPattern in it.lists && !UrlPatterns.hasId(it.urlPattern) } ?: return null
        return "${list.urlPattern}$LISTED${page.urlPattern.replace(UrlPatterns.ID, "*")}"
    }
}
