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

import az.petek.agent.application.RunFunction
import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.StepContext
import az.petek.core.model.PathSegments
import java.net.URI
import kotlin.time.Duration.Companion.seconds

/**
 * `search_form`: a tester searches the list on `page` with the form of the button `submit`, once for a word of the list
 * and once for a word nothing has, and code compares the page (2026-12-29: a search that changed nothing). Fails with
 * `search_ignored` when the page is the same before and after both: every object of its list still there and not one new
 * text. A list is two or more links to objects of one kind (`/requests/17`).
 *
 * It says that it could not judge when the page has no such list, the form opens another page, or nothing was asked of
 * the site: then there is nothing to compare. It only reads, but types and clicks, so it never runs in a visitor run.
 */
internal class SearchFormRunFunction(
    private val engine: RunEngine,
) : RunFunction {
    override val name: String = RunFunctions.SEARCH_FORM

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            val page =
                args["page"]?.trim()?.takeIf { it.startsWith("/") }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "search_form needs a page argument starting with '/'")
            val submit =
                args["submit"]?.trim()?.ifEmpty { null }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "search_form needs a submit argument, the form's button")

            open(page)
            if (!waitFor(submit, FORM_WAIT)) return@execute notJudged("$submit was not shown on $page")
            val list = objects() ?: return@execute notJudged("$page shows no list of objects to search in")
            val before = Look(pathOf(currentUrl()), list.addresses, visibleLines(runtime.session))
            val known =
                list.titles
                    .flatMap { it.split(NO_LETTER) }
                    .filter { it.length >= MIN_WORD }
                    .maxByOrNull { it.length }
                    ?: return@execute notJudged("the list of $page has no word to search for")

            for (word in listOf(NOWHERE, known)) {
                val after = search(page, submit, word) ?: return@execute notJudged("the search form of $page has no text field")
                if (after.path != before.path) return@execute notJudged("the search opens another page (${after.path})")
                if (!after.asked) return@execute notJudged("the search asked the site for nothing")
                if (!after.objects.containsAll(before.objects) || !before.texts.without(word).containsAll(after.texts.without(word))) {
                    return@execute succeeded("The search on $page answers: the page changed after searching for '$word'.")
                }
            }
            captureScreenshot()
            failed(
                FailureReason.SEARCH_IGNORED,
                "$page shows the same ${before.objects.size} objects whatever is searched for: '$known', or '$NOWHERE', which none of them has.",
            )
        }

    private class Listed(
        val addresses: Set<String>,
        val titles: List<String>,
    )

    private class Look(
        val path: String,
        val objects: Set<String>,
        val texts: Set<String>,
        /** The form opened an address of its own, or the page asked the site for something. */
        val asked: Boolean = false,
    )

    private fun notJudged(why: String) = succeeded("could not judge the search: $why.")

    private suspend fun RunTrace.search(
        page: String,
        submit: String,
        word: String,
    ): Look? {
        open(page)
        if (!waitFor(submit, FORM_WAIT)) return null
        val fields = act("read the fields of the search") { runtime.session.formFields(submit) }.orEmpty()
        val field = fields.firstOrNull { it.type in TEXT_TYPES } ?: return null
        fill(field.selector, word)
        val address = currentUrl()
        val since = now()
        val before = visibleLines(runtime.session)
        click(submit)
        val pending = runtime.session.networkObservation().pendingCalls > 0
        settle(runtime.session, since, before)
        return Look(pathOf(currentUrl()), objects()?.addresses.orEmpty(), visibleLines(runtime.session), pending || currentUrl() != address)
    }

    /** The largest group of links to objects of one kind; null when the page has none of two or more. */
    private suspend fun RunTrace.objects(): Listed? {
        val links =
            act("read the list") { runtime.session.pageFacts() }
                ?.links
                .orEmpty()
                .mapNotNull { link -> pathOf(link.url).takeIf { PathSegments.generalize(it, "*").contains('*') }?.let { it to link.text } }
        val largest =
            links.groupBy { PathSegments.generalize(it.first, "*") }.values.maxByOrNull { group ->
                group.distinctBy { it.first }.size
            }
        return largest
            ?.takeIf { group -> group.distinctBy { it.first }.size >= MIN_OBJECTS }
            ?.let { group -> Listed(group.map { it.first }.toSet(), group.map { it.second }) }
    }

    /** The lines without numbers and without [word], which a page may repeat ("Results for ..."). */
    private fun Set<String>.without(word: String): Set<String> = map { it.replace(word, "", ignoreCase = true).withoutNumbers() }.toSet()

    private fun pathOf(url: String): String =
        runCatching { URI(url.substringBefore('#').substringBefore('?')).rawPath }
            .getOrNull()
            .orEmpty()
            .trimEnd('/')
            .ifEmpty { "/" }

    private companion object {
        /** A word no list has. */
        const val NOWHERE = "zqxjwvkq"
        const val MIN_WORD = 4
        const val MIN_OBJECTS = 2
        val NO_LETTER = Regex("[^\\p{L}]+")
        val TEXT_TYPES = setOf("text", "search")
        val FORM_WAIT = 10.seconds
    }
}
