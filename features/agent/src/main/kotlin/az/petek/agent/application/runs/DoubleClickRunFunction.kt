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
import az.petek.browser.domain.TextRows
import java.math.BigDecimal
import kotlin.time.Duration.Companion.seconds

/**
 * `double_click`: fills in the form of the button `submit` on `page` and double-clicks the button, as impatient people do;
 * the thing must be saved once (2026-12-29). Fails with `saved_twice` when the list then has two rows that say the same
 * but for their numbers and had none of them before. The list is looked for where the form leads, then on `list` (default
 * `page`). A form without a free text field is told by the address, the phone number or the name typed into it, and the rows
 * that showed it before are taken off. An amount of money is told by what it does to the numbers of the page: a balance that
 * moves by twice what was typed was charged for both clicks. A form that shows
 * its text in no list is not judged, and the summary says so. It writes to the site, so it never runs in a visitor run.
 */
internal class DoubleClickRunFunction(
    private val engine: RunEngine,
) : RunFunction {
    override val name: String = RunFunctions.DOUBLE_CLICK

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            val page =
                args["page"]?.trim()?.takeIf { it.startsWith("/") }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "double_click needs a page argument starting with '/'")
            val submit =
                args["submit"]?.trim()?.ifEmpty { null }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "double_click needs a submit argument, the form's button")
            val list = args["list"]?.trim()?.ifEmpty { null } ?: page
            if (!list.startsWith("/")) {
                throw RunFailure(FailureReason.MISSING_PREREQUISITE, "double_click: the list argument must start with '/'")
            }
            val mark = markOf(step)

            open(page)
            if (!waitFor(submit, FORM_WAIT)) return@execute notJudged("$submit was not shown on ${addressOf(page)}")
            val fields = act("read the fields of the form") { runtime.session.formFields(submit) }.orEmpty()
            val paid = FormValues.money(fields)
            val values = FormValues.of(fields, runtime.identity, now(), mark) + listOfNotNull(paid?.let(::told))
            // The text of its own a form without a free text field has: the address, the number or the name typed into it.
            // The page's own example is none: a calculator may well show the same sum in two places.
            val text =
                mark.takeIf { fields.any { it.type in TEXT_TYPES && FormValues.kindOf(it) == it.type } }
                    ?: fields
                        .filter { it.type in TYPED && FormValues.kindOf(it) !in NOT_OWN }
                        .mapNotNull { values[it.selector] }
                        .filter { it.length >= MIN_TOLD }
                        .maxByOrNull { it.length }
            val sum =
                paid
                    ?.let {
                        SiteNumbers
                            .of(
                                values[it.selector].orEmpty(),
                            ).singleOrNull()
                            ?.minOrNull()
                    }?.takeIf { it > BigDecimal.ONE }
            if (text == null && sum == null) {
                return@execute notJudged("the form of $submit on ${addressOf(page)} has no text field to tell its objects by")
            }
            val stood = LineNumbers.of(visibleLines(runtime.session))
            val had = text?.let { seen(list, page, it) } ?: 0
            if (text == mark && had > 0) return@execute notJudged("${addressOf(list)} shows '$text' already")
            if (list != page) {
                open(page)
                if (!waitFor(submit, FORM_WAIT)) return@execute notJudged("$submit was not shown on ${addressOf(page)}")
            }
            notingCovered { FormValues.fill(this, fields, values) }
            if (isHeldBack(submit)) return@execute notJudged("$submit on ${addressOf(page)} stays disabled after the form is filled in")
            // A page may change with what is typed (a list that filters itself): a button that is gone is not waited for.
            if (!isVisible(submit)) return@execute notJudged("$submit on ${addressOf(page)} went away when the form was filled in")
            val from = pathOf(currentUrl())
            val before = visibleLines(runtime.session)
            runtime.session.mutations(now())
            val since = now()
            pressUncovered(submit, values.keys) {
                paced("double-click $submit") { runtime.session.doubleClickSelector(submit) }
            }
            val (writes, _) = settle(runtime.session, since, before)

            val sent = writes.joinToString { it.describe() }.ifEmpty { "no request was seen" }
            // Where the site leads now nobody looked before: a text that is not this step's own may have stood there already.
            // Read before the page is opened again: a list kept in the page alone is gone after that.
            val landed = pathOf(currentUrl())
            var saved =
                text
                    ?.takeIf { it == mark || landed == from || landed == pathOf(addressOf(list)) }
                    ?.let { rows(it) }
            if (sum != null && !saved.isTwiceMoreThan(had)) {
                twice(sum, stood, page, submit, sent)?.let { return@execute it }
                // The page may have been opened anew for that, and may show a second row only now.
                if (text != null && (text == mark || pathOf(currentUrl()) == pathOf(addressOf(list)))) {
                    settle(runtime.session, now(), emptySet())
                    val now = rows(text)
                    if (saved == null || now.isTwiceMoreThan(had)) saved = now
                }
            }
            if (text ==
                null
            ) {
                return@execute notJudged(
                    "no number of the page tells what was sent ($sent)${sum?.let {
                        "; ${it.toPlainString()} was sent and is not taken back"
                    }.orEmpty()}",
                )
            }
            if (saved == null || saved.rows == 0) {
                open(list)
                settle(runtime.session, now(), emptySet())
                saved = rows(text)
            }
            val added = (saved?.rows ?: 0) - had
            when {
                saved == null || added <= 0 -> {
                    notJudged("no list shows what was sent ($sent)")
                }

                saved.isTwiceMoreThan(had) -> {
                    captureScreenshot()
                    failed(
                        FailureReason.SAVED_TWICE,
                        "a double click on $submit on ${addressOf(page)} saved the same thing ${minOf(added, saved.alike)} times: " +
                            "'$text' ($sent).",
                    )
                }

                else -> {
                    succeeded("A double click on $submit on ${addressOf(page)} saved one thing ($sent).")
                }
            }
        }

    /**
     * A number of [page] that moved by twice the [sum] that was sent once, as a balance does when both clicks are taken; read
     * where the click led to and, when it is not told there, on the page itself.
     */
    private suspend fun RunTrace.twice(
        sum: BigDecimal,
        stood: LineNumbers,
        page: String,
        submit: String,
        sent: String,
    ): ActionOutcome? {
        val both = sum.multiply(BigDecimal.valueOf(2))

        suspend fun moved() = LineNumbers.of(visibleLines(runtime.session)).movedBy(both, stood).firstOrNull()
        val words =
            moved() ?: run {
                open(page)
                if (waitFor(submit, FORM_WAIT)) moved() else null
            }
        if (words == null) return null
        captureScreenshot()
        return failed(
            FailureReason.SAVED_TWICE,
            "a double click on $submit on ${addressOf(page)} took ${sum.toPlainString()} twice: " +
                "'$words' moved by ${both.toPlainString()} ($sent).",
        )
    }

    /** Whether these rows hold two that say the same, less the [had] ones that stood there before. */
    private fun TextRows?.isTwiceMoreThan(had: Int): Boolean = this != null && alike > 1 && rows - had > 1

    /** An amount that is told from a count by its size, where the field leaves it open: twice 17 is not found by chance. */
    private fun told(field: FormField): Pair<String, String>? {
        val most = field.max.toBigDecimalOrNull()
        val least = field.min.toBigDecimalOrNull()
        val open = (most == null || most >= OWN_SUM.toBigDecimal()) && (least == null || least <= OWN_SUM.toBigDecimal())
        return (field.selector to OWN_SUM).takeIf { open && field.value.none { it in '1'..'9' } }
    }

    /** A text no other step, tester or run types: the same list may show what those saved. */
    private fun RunTrace.markOf(step: StepContext): String {
        val own = listOf(runtime.runId.value, runtime.identity.agentId.value, step.scenarioStep, now().wall.toString())
        return "Pətək iki klik ${step.templates.pass.orEmpty()} ".replace("  ", " ") + own.hashCode().toUInt().toString(MARK_RADIX)
    }

    private fun pathOf(address: String): String =
        address
            .substringAfter("://")
            .substringAfter('/', "")
            .substringBefore('?')
            .trim('/')

    /** How many rows of [list] show [text] before anything is sent; the browser stands on [page] now. */
    private suspend fun RunTrace.seen(
        list: String,
        page: String,
        text: String,
    ): Int {
        if (list != page) open(list)
        return rows(text)?.rows ?: 0
    }

    private suspend fun RunTrace.rows(text: String): TextRows? = act("look for '$text' in the lists") { runtime.session.rowsWith(text) }

    private fun notJudged(why: String) = couldNotJudge("the double click", "$why.")

    private companion object {
        val TEXT_TYPES = setOf("text", "textarea")
        val TYPED = TEXT_TYPES + setOf("email", "tel")
        val NOT_OWN = setOf("password", "code", "number", "day")
        const val MIN_TOLD = 5
        const val OWN_SUM = "17"
        const val MARK_RADIX = 36
        val FORM_WAIT = 10.seconds
    }
}
