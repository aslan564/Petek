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
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.FormField
import az.petek.evidence.domain.StepStatus
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * `edit_form`: changes one field beside the button `submit` on `page`, presses the button and opens the page again; the
 * change must still be there (2026-12-29). Fails with `edit_lost` when the site took the change (it answered 2xx) and the
 * page then is exactly what it was before it. A number goes up by one, a text gets a word more; what was changed is changed
 * back afterwards, whatever came of the check, and read again; a value that could not be put back is named in the summary.
 * With `fields: numbers` a text is never touched; with `fields: own` only what stands beside a text of Pətək's own is
 * ([OwnTexts]), so nothing that was there before the run is changed, not even for a moment. A page without such a field, a change the site turned down and a page that
 * lists its things in another order now are not judged, and the summary says so. It writes to the site, so it never runs in a
 * visitor run.
 */
internal class EditFormRunFunction(
    private val engine: RunEngine,
) : RunFunction {
    override val name: String = RunFunctions.EDIT_FORM

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            val page =
                args["page"]?.trim()?.takeIf { it.startsWith("/") }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "edit_form needs a page argument starting with '/'")
            val submit =
                args["submit"]?.trim()?.ifEmpty { null }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "edit_form needs a submit argument, the button that saves")
            val which = args["fields"]?.trim().orEmpty()

            val field =
                editable(page, submit, which)
                    ?: return@execute notJudged("$page shows no field with ${described(which)} beside $submit")
            // A value no other field has, so that the changed field is known again wherever the page puts it.
            val taken = fields(submit).map { it.value }
            val changed =
                field.value.toLongOrNull()?.let { old -> (1..taken.size + 1).map { "${old + it}" }.first { it !in taken } }
                    ?: "${field.value} Pətək"
            val before = text()
            var settled = false
            val opened = currentUrl()
            var landed: String? = null
            try {
                val said = save(submit, field, changed)
                landed = currentUrl().takeIf { NewAddress.sameSite(it, opened) }
                captureScreenshot()

                var elsewhere = false
                var kept = editable(page, submit, which, FORM_WAIT)
                val after = text()
                if (said != null && kept?.value != changed) {
                    val found = moved(page, submit, landed, changed)
                    elsewhere = found != null
                    kept = found ?: kept.also { openForm(page, submit) }
                }
                val left = putBack(page, submit, field, changed, landed, elsewhere, other = said != null && (elsewhere || after != before))
                settled = true
                judge(page, field, changed, said, kept, unchanged = after == before, left)
            } finally {
                if (!settled) {
                    putBackAnyway(page, submit, field, changed) {
                        landed
                            ?: currentUrl().takeIf { NewAddress.sameSite(it, opened) }
                    }
                }
            }
        }

    /** The step broke off or ran out of time with the change on the site: the old value goes back all the same. */
    private suspend fun RunTrace.putBackAnyway(
        page: String,
        submit: String,
        field: FormField,
        changed: String,
        landed: suspend () -> String?,
    ) = withContext(NonCancellable) {
        val left =
            try {
                withTimeoutOrNull(
                    PUT_BACK_WAIT,
                ) { putBack(page, submit, field, changed, landed(), elsewhere = false, other = true) ?: DONE }
            } catch (e: BrowserActionException) {
                e.message
            }
        if (left != DONE) {
            note(
                "put '${field.value}' back in '${label(field)}' on $page",
                StepStatus.ERROR,
                "it may still be '$changed', please look at it by hand" + left?.let { ": $it" }.orEmpty(),
            )
        }
    }

    private fun judge(
        page: String,
        field: FormField,
        changed: String,
        said: String?,
        kept: FormField?,
        unchanged: Boolean,
        left: String?,
    ): ActionOutcome =
        when {
            left != null -> {
                notJudged(left)
            }

            said == null -> {
                notJudged("the site did not take '$changed' for '${label(field)}'")
            }

            kept == null -> {
                notJudged("$page no longer shows '${label(field)}' after the change")
            }

            kept.value == changed -> {
                succeeded("$page kept '$changed' in '${label(field)}' after it was opened again.")
            }

            kept.value == field.value && kept.selector == field.selector && unchanged -> {
                failed(
                    FailureReason.EDIT_LOST,
                    "$page took '$changed' for '${label(field)}' ($said), but shows '${kept.value}' again after it was opened anew.",
                )
            }

            else -> {
                notJudged("$page shows its things in another order after the change")
            }
        }

    /** The first field beside [submit] that can be changed harmlessly, a number before a text. */
    private suspend fun RunTrace.editable(
        page: String,
        submit: String,
        which: String,
        wait: Duration = FIRST_LOOK,
    ): FormField? {
        open(page)
        if (!waitFor(submit, FORM_WAIT)) return null
        return filled(submit, wait) { all ->
            val fields = if (which == OWN) all.filter { OwnTexts.isOwn(it, runtime.identity) } else all
            fields.firstOrNull { it.type == "number" && it.value.toLongOrNull() != null }
                ?: fields
                    .takeUnless { which == NUMBERS }
                    ?.firstOrNull { it.type in TEXT_TYPES && FormValues.kindOf(it) == it.type && it.value.toLongOrNull() == null }
        }
    }

    private fun described(which: String): String =
        when (which) {
            NUMBERS -> "a number"
            OWN -> "something this run wrote"
            else -> "a number or a text"
        }

    /** What [choose] finds among the fields with something in them; a page may fill them a while after it shows them. */
    private suspend fun RunTrace.filled(
        submit: String,
        wait: Duration,
        choose: (List<FormField>) -> FormField?,
    ): FormField? {
        repeat((wait / LOOK_GAP).toInt()) {
            choose(
                fields(submit).filter { field ->
                    field.exact && field.value.isNotBlank() && field.value.length <= MAX_VALUE + ADDED
                },
            )?.let { return it }
            delay(LOOK_GAP)
        }
        return null
    }

    private suspend fun RunTrace.fields(submit: String): List<FormField> =
        act("read the fields beside the button") { runtime.session.formFields(submit) }.orEmpty()

    /**
     * Gives [field] its old value again when the page shows [changed] now; null once it does not, else what a person has to
     * put right. A site that saves late or draws late gets three tries. A page that never shows [changed] and is [other] than
     * before the change may list something else in its place, so an old value seen there proves nothing. A thing whose
     * address is made of its name is looked for where the change [landed]; its form is open already when it was found [elsewhere].
     */
    private suspend fun RunTrace.putBack(
        page: String,
        submit: String,
        field: FormField,
        changed: String,
        landed: String?,
        elsewhere: Boolean,
        other: Boolean,
    ): String? {
        // A put-back counts once the site took it, or where the change itself was seen on [page] before.
        var saved = false
        repeat(PUT_BACK_TRIES + 1) { attempt ->
            if (attempt > 0) openForm(page, submit)
            // A field that is still empty tells nothing, so the page is read once something stands in them.
            filled(submit, FORM_WAIT) { it.firstOrNull() }
            val shown = fields(submit)
            val here = shown.firstOrNull { it.value == changed }
            if (here == null && shown.any { it.value == field.value } && (saved || !other)) return null
            if (here == null && saved && moved(page, submit, landed, field.value) != null) return null
            val now = here ?: if (saved) null else moved(page, submit, landed, changed)
            if (now != null &&
                attempt < PUT_BACK_TRIES
            ) {
                saved = save(submit, now, field.value) != null || (here != null && (attempt > 0 || !elsewhere))
            }
        }
        return "'${label(field)}' on $page was '${field.value}' and got '$changed'; " +
            "that the old value is back could not be seen, please look at it by hand"
    }

    /**
     * The field that holds [text] where the thing of [page] stands since its name changed, its form left open; null when it is
     * nowhere. Only a text is known again for certain: a number may stand in many forms.
     */
    private suspend fun RunTrace.moved(
        page: String,
        submit: String,
        landed: String?,
        text: String,
    ): FormField? {
        if (landed == null || text.toLongOrNull() != null) return null
        val beside = NewAddress.of(page, landed)
        if (beside != null) at(beside, submit, text)?.let { return it }
        if (NewAddress.pathOf(landed) == NewAddress.pathOf(page)) return null
        openUrl(landed)
        val edits =
            runtime.session
                .pageFacts()
                ?.links
                .orEmpty()
                .map { it.url }
                .filter { NewAddress.edits(it, landed) }
        return edits.distinct().take(MOST_EDITS).firstNotNullOfOrNull { at(it, submit, text) }
    }

    private suspend fun RunTrace.openForm(
        page: String,
        submit: String,
    ) {
        open(page)
        waitFor(submit, FORM_WAIT)
    }

    private suspend fun RunTrace.at(
        address: String,
        submit: String,
        text: String,
    ): FormField? {
        openUrl(address)
        if (!waitFor(submit, FORM_WAIT)) return null
        filled(submit, FIRST_LOOK) { all -> all.firstOrNull { it.value == text } } ?: return null
        return fields(submit).singleOrNull { it.value == text }
    }

    /** What the site answered to the change; null when it did not take it. */
    private suspend fun RunTrace.save(
        submit: String,
        field: FormField,
        value: String,
    ): String? {
        fill(field.selector, value)
        if (isHeldBack(submit)) return null
        val before = visibleLines(runtime.session)
        runtime.session.mutations(now())
        val since = now()
        click(submit)
        val (writes, _) = settle(runtime.session, since, before)
        val taken = writes.isNotEmpty() && writes.all { it.status in TAKEN } && !runtime.session.isSelectorVisible(INVALID_FIELD)
        return writes.joinToString { it.describe() }.takeIf { taken }
    }

    private suspend fun RunTrace.text(): String = runtime.session.snapshot().visibleText

    private fun label(field: FormField): String = field.label.ifEmpty { field.type }

    private fun notJudged(why: String) = couldNotJudge("the change", "$why.")

    private companion object {
        const val NUMBERS = "numbers"
        const val OWN = "own"
        const val PUT_BACK_TRIES = 3
        const val DONE = ""
        const val MOST_EDITS = 3
        val PUT_BACK_WAIT = 90.seconds
        val FIRST_LOOK = 3.seconds
        val LOOK_GAP = 500.milliseconds
        const val ADDED = 10
        val TEXT_TYPES = setOf("text", "textarea")
        val TAKEN = 200..399
        val FORM_WAIT = 10.seconds
        const val INVALID_FIELD = "[aria-invalid=\"true\"]"

        /** A longer value may be shown shortened, so it is left alone. */
        const val MAX_VALUE = 80
    }
}
