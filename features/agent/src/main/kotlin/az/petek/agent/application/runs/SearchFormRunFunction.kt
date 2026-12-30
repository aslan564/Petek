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
import az.petek.browser.domain.FormField
import az.petek.core.model.PathSegments
import az.petek.evidence.domain.NOT_JUDGED
import java.math.BigDecimal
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
            val fields = act("read the fields of the search") { runtime.session.formFields(submit) }.orEmpty()
            val chosen = if (fields.any { it.type == "select" }) choices(page, submit, fields) else null
            if (chosen?.succeeded == false || (chosen != null && fields.none { it.type in TEXT_TYPES })) return@execute chosen
            if (chosen != null) open(page)
            val list = objects() ?: return@execute notJudged("$page shows no list of objects to search in")
            val before = Look(ShownList.pathOf(currentUrl()), list.addresses, visibleLines(runtime.session))
            val known =
                list.entries
                    .flatMap { it.title.split(NO_LETTER) }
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

    /**
     * Every filter and every sorting by price the form offers, each on the page as it opens. A filter is judged by an
     * option some entries of the list name and others do not: the very same list afterwards ignores it. A sorting is judged
     * when each entry has one price.
     */
    private suspend fun RunTrace.choices(
        page: String,
        submit: String,
        fields: List<FormField>,
    ): ActionOutcome {
        val all = objects() ?: return notJudged("$page shows no list of objects to filter")
        val judged = mutableListOf<String>()
        for (field in fields.filter { it.type == "select" }.take(MAX_SELECTS)) {
            val options = field.options.zip(field.optionLabels).filter { (value, _) -> value != field.value }
            val sortings = options.mapNotNull { (value, label) -> Direction.of(label)?.let { Triple(value, label, it) } }
            for ((value, label, direction) in sortings) {
                val prices = choose(page, submit, field, value)?.list?.prices() ?: continue
                judged += "'$label'"
                if (!direction.fits(prices)) {
                    captureScreenshot()
                    return failed(
                        FailureReason.WRONG_SORTING,
                        "$page sorted by '$label' shows the prices in the order ${prices.joinToString(transform = PageTotals::plain)}.",
                    )
                }
            }
            if (sortings.isNotEmpty()) continue
            val (value, label) = options.firstOrNull { (_, label) -> all.tellsApart(label) } ?: continue
            val chosen = choose(page, submit, field, value)?.takeIf { it.asked } ?: continue
            judged += "'$label'"
            if (chosen.list?.addresses?.toList() == all.addresses.toList()) {
                captureScreenshot()
                val filter =
                    field.label
                        .lineSequence()
                        .first()
                        .take(MAX_LABEL)
                return failed(
                    FailureReason.FILTER_IGNORED,
                    "$page shows the same ${all.addresses.size} objects after choosing '$label' in '$filter', " +
                        "although not all of them are '$label'.",
                )
            }
        }
        if (judged.isEmpty()) return notJudged("no filter or sorting of $page can be told by its list")
        return succeeded("The list of $page follows ${judged.joinToString()}.")
    }

    /** What the page lists after a choice (null: nothing, or one object), and whether the site was asked for it. */
    private class Chosen(
        val list: ShownList?,
        val asked: Boolean,
    )

    /** The list after choosing [value] and pressing the button, and whether the site was asked for it. */
    private suspend fun RunTrace.choose(
        page: String,
        submit: String,
        field: FormField,
        value: String,
    ): Chosen? {
        open(page)
        if (!waitFor(submit, FORM_WAIT)) return null
        val address = currentUrl()
        val since = now()
        select(field.selector, value)
        // A page may answer the choice itself and take the button away.
        if (isVisible(submit)) click(submit)
        val pending = runtime.session.networkObservation().pendingCalls > 0
        settle(runtime.session, since, emptySet())
        return Chosen(objects(), pending || currentUrl() != address)
    }

    /** Which way a sorting by price goes, by what its option says. */
    private enum class Direction {
        UP,
        DOWN,
        ;

        fun fits(prices: List<BigDecimal>): Boolean =
            prices.zipWithNext().all { (first, next) -> if (this == UP) first <= next else first >= next }

        companion object {
            private val RISING =
                Regex(
                    "low(?:est)?\\b.{0,12}\\bhigh|cheap(?:est)?\\b|price.{0,3}(?:asc|↑)|ucuz\\p{L}*.{0,6}baha|əvvəl\\p{L}* ucuz|" +
                        "ucuzlar əvvəl|" +
                        "qiymət.{0,12}(?:artan|↑)|сначала (?:дешев|недорог)|возрастани\\p{L}* цен|цен.{0,12}возраст",
                    RegexOption.IGNORE_CASE,
                )
            private val FALLING =
                Regex(
                    "high(?:est)?\\b.{0,12}\\blow|expensive\\b|price.{0,3}(?:desc|↓)|baha\\p{L}*.{0,6}ucuz|əvvəl\\p{L}* baha|" +
                        "qiymət.{0,12}(?:azalan|↓)|сначала дорог|убывани\\p{L}* цен|цен.{0,12}убыв",
                    RegexOption.IGNORE_CASE,
                )

            fun of(label: String): Direction? {
                val up = RISING.find(label)
                val down = FALLING.find(label)
                return when {
                    up != null && down == null -> UP
                    down != null && up == null -> DOWN
                    else -> null
                }
            }
        }
    }

    private class Look(
        val path: String,
        val objects: Set<String>,
        val texts: Set<String>,
        /** The form opened an address of its own, or the page asked the site for something. */
        val asked: Boolean = false,
    )

    private fun notJudged(why: String) = succeeded("$NOT_JUDGED the search: $why.")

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
        return Look(
            ShownList.pathOf(currentUrl()),
            objects()?.addresses.orEmpty(),
            visibleLines(runtime.session),
            pending || currentUrl() != address,
        )
    }

    private suspend fun RunTrace.objects(): ShownList? =
        ShownList.of(
            act("read the list") {
                runtime.session.pageFacts()
            }?.links.orEmpty(),
            currentUrl(),
        )

    /** The lines without numbers and without [word], which a page may repeat ("Results for ..."). */
    private fun Set<String>.without(word: String): Set<String> = map { it.replace(word, "", ignoreCase = true).withoutNumbers() }.toSet()

    private companion object {
        /** A word no list has. */
        const val NOWHERE = "zqxjwvkq"
        const val MIN_WORD = 4
        val NO_LETTER = Regex("[^\\p{L}]+")
        const val MAX_SELECTS = 3
        const val MAX_LABEL = 40
        val TEXT_TYPES = setOf("text", "search")
        val FORM_WAIT = 10.seconds
    }
}
