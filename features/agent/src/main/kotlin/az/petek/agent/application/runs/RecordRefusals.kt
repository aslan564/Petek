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

import az.petek.browser.domain.FormField

/**
 * How the site turns a form of `record_checks` down: what was typed beside the mistake stays, and the message calls the
 * field what the page calls it. [tell] gets each problem once.
 */
internal class RecordRefusals(
    private val trace: RunTrace,
    /** Whether the record stands on the site all the same: then its words were no refusal. Leaves the page. */
    private val stands: suspend (MadeRecord) -> Boolean,
    private val tell: suspend (String) -> Unit,
) {
    private val told = mutableSetOf<String>()

    /** Looks at the page right after [sent] was sent from the form of [fields]. */
    suspend fun of(
        sent: MadeRecord,
        fields: List<FormField>,
    ) {
        val result = sent.result
        if (!result.refused || result.writes.isEmpty() || result.writes.any { it.status >= BROKEN }) return
        val wrong = mutableListOf<String>()
        RefusalWords.problem(result, fields)?.let { wrong += it }
        wrong += listOfNotNull(emptied(sent))
        // Without a request that was refused, "Important" in a new row reads like a refusal of its form.
        if (wrong.isEmpty() || (result.writes.none { it.status >= REFUSED } && stands(sent))) return
        wrong.forEach { once(it) }
    }

    private suspend fun emptied(sent: MadeRecord): String? {
        val texts = sent.typed.filter { it.text != null }
        val left = texts.associateWith { trace.runtime.session.fieldValue(it.field.selector) }
        // A form that is gone, or was drawn anew with other fields, says nothing.
        if (left.values.any { it == null }) return null
        val lost = left.filter { (typed, value) -> typed.stood.isNotBlank() && value.isNullOrBlank() }.keys
        if (lost.isEmpty()) return null
        return "a refusal (${sent.result.describe()}) empties what was typed in ${lost.joinToString { "'${it.field.label}'" }}"
    }

    private suspend fun once(words: String) {
        if (told.add(words.substringBefore(" (").substringBefore(':'))) tell(words)
    }

    private companion object {
        const val BROKEN = 500
        const val REFUSED = 400
    }
}
