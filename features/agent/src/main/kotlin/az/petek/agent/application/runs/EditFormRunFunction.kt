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
import az.petek.evidence.domain.NOT_JUDGED
import kotlin.time.Duration.Companion.seconds

/**
 * `edit_form`: changes one field beside the button `submit` on `page`, presses the button and opens the page again; the
 * change must still be there (2026-12-29). Fails with `edit_lost` when the site took the change (it answered 2xx) and the
 * page then is exactly what it was before it. A number goes up by one, a text gets a word more; what was changed is changed
 * back afterwards. A page without such a field, a change the site turned down and a page that lists its things in another
 * order now are not judged, and the summary says so. It writes to the site, so it never runs in a visitor run.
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

            val field = editable(page, submit) ?: return@execute notJudged("$page shows no field with a number or a text beside $submit")
            val changed = field.value.toLongOrNull()?.let { "${it + 1}" } ?: "${field.value} Pətək"
            val before = text()
            val said = save(submit, field, changed) ?: return@execute notJudged("the site did not take '$changed' for '${label(field)}'")
            captureScreenshot()

            val kept = editable(page, submit) ?: return@execute notJudged("$page no longer shows '${label(field)}' after the change")
            when {
                kept.value == changed -> {
                    save(submit, kept, field.value)
                    succeeded("$page kept '$changed' in '${label(field)}' after it was opened again.")
                }

                kept.value == field.value && kept.selector == field.selector && text() == before -> {
                    failed(
                        FailureReason.EDIT_LOST,
                        "$page took '$changed' for '${label(field)}' ($said), but shows '${kept.value}' again after it was opened anew.",
                    )
                }

                else -> {
                    notJudged("$page shows its things in another order after the change")
                }
            }
        }

    /** The first field beside [submit] that can be changed harmlessly, a number before a text. */
    private suspend fun RunTrace.editable(
        page: String,
        submit: String,
    ): FormField? {
        open(page)
        if (!waitFor(submit, FORM_WAIT)) return null
        val fields = act("read the fields beside the button") { runtime.session.formFields(submit) }.orEmpty()
        val filled = fields.filter { it.value.isNotBlank() && it.value.length < MAX_VALUE }
        return filled.firstOrNull { it.type == "number" && it.value.toLongOrNull() != null }
            ?: filled.firstOrNull { it.type in TEXT_TYPES && FormValues.kindOf(it) == it.type && it.value.toLongOrNull() == null }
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

    private fun notJudged(why: String) = succeeded("$NOT_JUDGED the change: $why.")

    private companion object {
        val TEXT_TYPES = setOf("text", "textarea")
        val TAKEN = 200..399
        val FORM_WAIT = 10.seconds
        const val INVALID_FIELD = "[aria-invalid=\"true\"]"

        /** A longer value may be shown shortened, so it is left alone. */
        const val MAX_VALUE = 80
    }
}
