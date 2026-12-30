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

import java.net.URI

/** How surely a place of the site is what the owner asked about, least first. */
enum class Asked {
    NO,

    /** A word of the instructions stands on the page or its address. */
    BY_WORD,

    /** A word of the instructions names the action itself. */
    BY_NAME,

    /** The instructions give the page's address, or one above it. */
    BY_ADDRESS,
}

/**
 * The part of the site the owner's instructions ask about: the [links] they give (`/labels`, a whole link to the
 * site) and their telling [words]. A sentence that says what to leave alone ("issues are outside this area") tells
 * nothing about where to go, and neither does the part of one after "except"; the addresses it names are [forbidden]: the
 * crawl does not open them and no step is written for them ([Instructions]).
 *
 * Within a site ([within]) a word that stands on most pages (the site's own name) or only says what is done ("create",
 * "edit") tells one page from another no better than no word, so it counts only when the owner wrote nothing better.
 */
class AskedArea private constructor(
    val links: Set<URI>,
    val words: Set<String>,
    val forbidden: Set<String>,
) {
    private val addresses = links.mapTo(LinkedHashSet(), UrlPatterns::of)

    /** Whether the owner gave an address to start from, so the pages about the area can be told from the others. */
    val leads: Boolean get() = links.isNotEmpty()

    /** This area with only the words that tell the pages of [model] apart. */
    fun within(model: SiteModel): AskedArea {
        val pages = model.pages.map(::textOf)
        val names = model.actions.map { "${it.name} ${it.id}" }

        fun on(word: String) = pages.count { Keywords.score(setOf(word), it) > 0 }
        val met = words.filter { word -> on(word) > 0 || names.any { Keywords.score(setOf(word), it) > 0 } }
        val telling =
            met.filter { word ->
                FormClassifier.buttonKind(word) == null && (pages.size < FEW_PAGES || on(word) * 2 <= pages.size)
            }
        return AskedArea(links, telling.ifEmpty { met }.toSet(), forbidden)
    }

    /** Whether the owner asked about [page]. */
    fun of(page: PageModel): Asked =
        when {
            covers(page.urlPattern) -> Asked.BY_ADDRESS
            Keywords.score(words, textOf(page)) > 0 -> Asked.BY_WORD
            else -> Asked.NO
        }

    /** Whether the owner asked about [action], which stands on [page]. */
    fun of(
        action: ActionModel,
        page: PageModel?,
    ): Asked {
        val place = page?.let(::of) ?: Asked.NO
        val named = if (Keywords.score(words, "${action.name} ${action.id}") > 0) Asked.BY_NAME else Asked.NO
        return maxOf(place, named)
    }

    /** Whether the owner asked about [form], which stands on [page]. */
    fun of(
        form: FormModel,
        page: PageModel,
    ): Asked = maxOf(of(page), if (Keywords.score(words, form.purpose) > 0) Asked.BY_WORD else Asked.NO)

    /** Whether [pattern] is an address the owner gave, or one below it; `/` stands for the first page alone. */
    fun covers(pattern: String): Boolean = !forbids(pattern) && nearest(addresses, pattern) != null

    /** Whether the owner said to leave [pattern] alone; "test /settings/tags, do not touch /settings" keeps the nearer word. */
    fun forbids(pattern: String): Boolean {
        val closed = nearest(forbidden, pattern) ?: return false
        return closed.length >= (nearest(addresses, pattern)?.length ?: 0)
    }

    /** Whether [form], wherever it stands, writes to an address the owner said to leave alone. */
    fun forbids(form: FormModel): Boolean = form.actionPath?.let(::forbids) == true

    /** Whether the next part of a form on [page] was seen; where the owner closed a page, an unseen one may be that. */
    fun knowsTheWay(page: PageModel): Boolean = forbidden.isEmpty() || page.forms.any { it.behindForm }

    /** [model] without what the owner said to leave alone: its pages, what stands on them or writes to them, and the ways there. */
    fun allowed(model: SiteModel): SiteModel {
        if (forbidden.isEmpty()) return model
        val pages =
            model.pages.filterNot { forbids(it.urlPattern) }.map { page ->
                page.copy(forms = page.forms.filterNot(::forbids), lists = page.lists.filterKeys { !forbids(it) })
            }
        val left = pages.map { it.id }.toSet()
        val refused =
            model.pages
                .flatMap { page ->
                    page.forms.filter(::forbids).flatMap {
                        listOf(
                            page.id to it.submitSelector,
                            page.id to it.opener,
                        )
                    }
                }.toSet()
        val actions =
            model.actions
                .filter { it.pageId in left && (it.pageId to it.selector) !in refused && it.httpPath?.let(::forbids) != true }
                .map { action ->
                    val trial = action.trial
                    if (trial?.urlPatternAfter?.let(::forbids) == true) action.copy(trial = trial.copy(urlPatternAfter = null)) else action
                }
        return model.copy(pages = pages, actions = actions)
    }

    private fun nearest(
        among: Set<String>,
        pattern: String,
    ): String? = among.filter { pattern.substringBefore('?') == it || (it != "/" && pattern.startsWith("$it/")) }.maxByOrNull { it.length }

    /**
     * Whether steps may be written for [page]: none where the owner said to leave it alone, and the pages for those who run the
     * site only where the owner gave their address.
     */
    fun mayWorkOn(page: PageModel): Boolean =
        !forbids(page.urlPattern) &&
            (
                !LinkPolicy.isAdminPage(page.urlPattern) ||
                    (covers(page.urlPattern) && SiteModelAccumulator.ANONYMOUS !in page.reachableBy)
            )

    private fun textOf(page: PageModel) = "${page.purpose} ${page.title} ${page.urlPattern}"

    companion object {
        /** On a smaller site a word on most pages may still be the one that matters. */
        private const val FEW_PAGES = 4

        /**
         * The area [instructions] ask about on the site of [target]; an address of another site is none of it, and neither is one
         * in the explorer's own questions, which are kept with their answers below the instructions.
         */
        fun of(
            instructions: String?,
            target: URI,
        ): AskedArea {
            val said = Instructions.of(instructions.orEmpty().substringBefore(ExplorationRequest.ANSWERS_HEADING), target)
            return AskedArea(
                Instructions.addresses(said.wishes, target),
                Instructions.words(said.wishes),
                Instructions.addresses(said.forbidden, target).mapTo(LinkedHashSet(), UrlPatterns::of),
            )
        }
    }
}
