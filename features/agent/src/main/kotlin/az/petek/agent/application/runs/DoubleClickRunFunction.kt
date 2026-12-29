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
import az.petek.browser.domain.TextRows
import az.petek.evidence.domain.NOT_JUDGED
import kotlin.time.Duration.Companion.seconds

/**
 * `double_click`: fills in the form of the button `submit` on `page` and double-clicks the button, as impatient people do;
 * the thing must be saved once (2026-12-29). Fails with `saved_twice` when the list then has two rows that say the same
 * but for their numbers and had none of them before. The list is looked for where the form leads, then on `list` (default
 * `page`). A form that shows its text in no list is not judged, and the summary says so. It writes to the site, so it
 * never runs in a visitor run.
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
            val text = "Pətək iki klik ${step.templates.pass ?: step.scenarioStep}"

            open(list)
            if ((rows(text)?.rows ?: 0) > 0) return@execute notJudged("${addressOf(list)} shows '$text' already")
            if (list != page) open(page)
            if (!waitFor(submit, FORM_WAIT)) return@execute notJudged("$submit was not shown on ${addressOf(page)}")
            val fields = act("read the fields of the form") { runtime.session.formFields(submit) }.orEmpty()
            if (fields.none { it.type in TEXT_TYPES && FormValues.kindOf(it) == it.type }) {
                return@execute notJudged("the form of $submit on ${addressOf(page)} has no text field to tell its objects by")
            }
            FormValues.fill(this, fields, FormValues.of(fields, runtime.identity, now(), text))
            val before = visibleLines(runtime.session)
            runtime.session.mutations(now())
            val since = now()
            paced("double-click $submit") { runtime.session.doubleClickSelector(submit) }
            val (writes, _) = settle(runtime.session, since, before)

            var saved = rows(text)
            if (saved == null || saved.rows == 0) {
                open(list)
                settle(runtime.session, now(), emptySet())
                saved = rows(text)
            }
            val sent = writes.joinToString { it.describe() }.ifEmpty { "no request was seen" }
            when {
                saved == null || saved.rows == 0 -> {
                    notJudged("no list shows what was sent ($sent)")
                }

                saved.alike > 1 -> {
                    captureScreenshot()
                    failed(
                        FailureReason.SAVED_TWICE,
                        "a double click on $submit on ${addressOf(page)} saved the same thing ${saved.alike} times: '$text' ($sent).",
                    )
                }

                else -> {
                    succeeded("A double click on $submit on ${addressOf(page)} saved one thing ($sent).")
                }
            }
        }

    private suspend fun RunTrace.rows(text: String): TextRows? = act("look for '$text' in the lists") { runtime.session.rowsWith(text) }

    private fun notJudged(why: String) = succeeded("$NOT_JUDGED the double click: $why.")

    private companion object {
        val TEXT_TYPES = setOf("text", "textarea")
        val FORM_WAIT = 10.seconds
    }
}
