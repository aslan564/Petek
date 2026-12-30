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

    /** The most letters of a button that only sorts or filters ("Sort by newest"). */
    private const val SHORT = 24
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
     * then a plain list. A page of one object (`/projects/{id}`) is taken when it has a table and a list leads to it.
     */
    fun of(model: SiteModel): List<ListPage> =
        model.pages
            .filter { it.urlPattern.startsWith("/") }
            .map { it to weight(it, model) }
            .filter { (_, weight) -> weight > 0 }
            .sortedByDescending { (_, weight) -> weight }
            .mapNotNull { (page, _) -> addressOf(page, model)?.let { ListPage(page.urlPattern, it, page.reachableBy) } }
            .distinctBy { it.urlPattern }
            .take(MAX)

    private fun weight(
        page: PageModel,
        model: SiteModel,
    ): Int {
        // A button that sorts or filters stands by a list, whatever the list is built of.
        val sorts = model.actions.any { it.pageId == page.id && it.name.length <= SHORT && chooses(it.name) }
        val lists =
            sorts || page.lists.isNotEmpty() || model.pages.any { it.urlPattern == "${page.urlPattern.trimEnd('/')}/${UrlPatterns.ID}" }
        if (!page.table && (!lists || UrlPatterns.hasId(page.urlPattern))) return 0
        val chooses =
            sorts ||
                page.forms.any { form ->
                    form.fields.any { it.type == "search" || chooses("${it.name} ${it.label}") }
                }
        return listOf(lists to 1, page.table to 2, chooses to 4).sumOf { (has, worth) -> if (has) worth else 0 }
    }

    private fun addressOf(
        page: PageModel,
        model: SiteModel,
    ): String? {
        if (!UrlPatterns.hasId(page.urlPattern)) return page.address
        val list = model.pages.firstOrNull { page.urlPattern in it.lists && !UrlPatterns.hasId(it.urlPattern) } ?: return null
        return "${list.address}$LISTED${page.urlPattern.replace(UrlPatterns.ID, "*")}"
    }
}
