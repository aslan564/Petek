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

/**
 * Which test ideas a draft writes when it may write only so many. Taking the ideas by priority alone lets one part of
 * a site take every place: a ticket's page offers approve, reject, assign and a status change, each with two ideas, and
 * the announcements the owner also asked about get none. So the places are dealt in rounds over the site's subjects
 * (what the pages are about: `/tickets` and `/tickets/{id}` are one subject), the subject with the most important idea
 * first; in its turn a subject gives its most important idea of a pattern it has not given yet, so it is checked in
 * different ways (who may, what happens, who sees it) before the same way twice.
 *
 * What the owner asked about ([TestIdea.asked]) comes first: it gets two places of every three, and the rest of the site
 * shares the others. On a large site the rounds alone would give the part the owner named one place among dozens. Pages
 * whose address the owner gave are dealt before those only a word of the instructions points at.
 */
object IdeaSelection {
    private const val OTHERS_SHARE = 3

    /**
     * At most [max] of [ideas] (ordered most important first, as [TestPatternLibrary.ideas] gives them), in that same
     * order. Ideas about the whole site are not for this: they take no place.
     */
    fun pick(
        ideas: List<TestIdea>,
        model: SiteModel,
        max: Int,
    ): List<TestIdea> {
        if (ideas.size <= max) return ideas
        val (asked, others) = ideas.partition { it.asked != Asked.NO }
        val forOthers = minOf(others.size, max - minOf(asked.size, max - max / OTHERS_SHARE))
        val (byAddress, byWord) = asked.partition { it.asked == Asked.BY_ADDRESS }
        val first = deal(byAddress, model, max - forOthers)
        val picked = first + deal(byWord, model, max - forOthers - first.size) + deal(others, model, forOthers)
        return ideas.filter { it in picked }
    }

    private fun deal(
        ideas: List<TestIdea>,
        model: SiteModel,
        max: Int,
    ): Set<TestIdea> {
        val waiting = LinkedHashMap<String, MutableList<TestIdea>>()
        ideas.forEach { waiting.getOrPut(subjectOf(it, model)) { mutableListOf() } += it }
        val given = HashMap<String, MutableSet<TestPattern>>()
        val picked = HashSet<TestIdea>()
        while (picked.size < max && waiting.values.any { it.isNotEmpty() }) {
            for ((subject, left) in waiting) {
                if (picked.size == max) break
                if (left.isEmpty()) continue
                val patterns = given.getOrPut(subject) { mutableSetOf() }
                val next = left.firstOrNull { it.pattern !in patterns } ?: left.first()
                left -= next
                patterns += next.pattern
                picked += next
            }
        }
        return picked
    }

    /** The address of the idea's page up to its first id, e.g. `/tickets` for `/tickets/{id}/comments`; the action when no page is known. */
    private fun subjectOf(
        idea: TestIdea,
        model: SiteModel,
    ): String {
        val pattern = model.action(idea.actionId)?.let { model.page(it.pageId) }?.urlPattern ?: return idea.actionId
        return pattern
            .split('/')
            .takeWhile { it != UrlPatterns.ID }
            .joinToString("/")
            .ifEmpty { "/" }
    }
}
