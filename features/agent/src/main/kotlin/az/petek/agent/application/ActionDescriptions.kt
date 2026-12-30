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

package az.petek.agent.application

import az.petek.agent.domain.AgentAction
import az.petek.browser.domain.PageSnapshot

private const val MAX_QUOTED_CHARS = 120

/**
 * Readable form of an action for evidence and for the history replayed to the model, e.g.
 * `click [12] "Elan yarat"` or `type [5] "{self.password}" +submit`. Typed text is shown as the model wrote it,
 * so placeholders stay placeholders.
 */
internal fun AgentAction.describe(snapshot: PageSnapshot?): String =
    when (this) {
        is AgentAction.Navigate -> "navigate $url"
        is AgentAction.Click -> "click ${element(ref, snapshot)}"
        is AgentAction.Press -> "press ${element(ref, snapshot)} ${quote(key)}"
        is AgentAction.Type -> "type ${element(ref, snapshot, named = false)} ${quote(text)}" + if (submit) " +submit" else ""
        is AgentAction.Select -> "select ${element(ref, snapshot, named = false)} ${quote(option)}"
        is AgentAction.UploadFile -> "upload ${quote(file)} to ${element(ref, snapshot, named = false)}"
        is AgentAction.FillForm -> "fill_form ${formFields(this, snapshot)}"
        is AgentAction.FindElement -> "find_element ${quote(text)}"
        AgentAction.ReadPage -> "read_page"
        is AgentAction.ReadText -> "read_text $selector"
        is AgentAction.WaitText -> "wait_text ${quote(text)}${if (exact) " exact" else ""} ${timeout.inWholeSeconds}s"
        is AgentAction.Pause -> "pause ${duration.inWholeSeconds} s"
        AgentAction.GetEmailCode -> "get_email_code"
        AgentAction.GetPhoneCode -> "get_phone_code"
        is AgentAction.Suspect -> "suspect ${claim.relation.key} ${quote(claim.note)}"
        is AgentAction.Done -> "done success=$success ${quote(summary)}" + (objectId?.let { " object_id=$it" } ?: "")
        is AgentAction.ReportProblem -> "report_problem ${kind.key} ${quote(note)}"
    }

/** `[3] (Ad), [4] (E-poçt) +submit [9] "Göndər"`: the form's elements, never the typed text. */
private fun formFields(
    form: AgentAction.FillForm,
    snapshot: PageSnapshot?,
): String =
    form.fields.joinToString(", ") { element(it.ref, snapshot, named = false) } +
        (form.submitRef?.let { " +submit ${element(it, snapshot)}" } ?: "")

private fun element(
    ref: Int,
    snapshot: PageSnapshot?,
    named: Boolean = true,
): String {
    val element = snapshot?.reachable?.firstOrNull { it.ref == ref }
    return when {
        element == null -> "[$ref]"
        named && element.name.isNotBlank() -> "[$ref] ${quote(element.name)}"
        else -> "[$ref]" + (element.name.takeIf { it.isNotBlank() }?.let { " (${it.clip(MAX_QUOTED_CHARS)})" } ?: "")
    }
}

internal fun quote(text: String): String = "\"" + text.replace("\n", " ").clip(MAX_QUOTED_CHARS) + "\""
