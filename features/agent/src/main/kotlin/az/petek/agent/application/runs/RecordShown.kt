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

import az.petek.agent.domain.FailureReason
import az.petek.browser.domain.FormField
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/** Whether the site shows a record of `record_checks` as it was typed: on its own page, in its list and in its edit form. */
internal class RecordShown(
    private val trace: RunTrace,
    private val pages: RecordPages,
    private val findings: RecordFindings,
) {
    private val session get() = trace.runtime.session

    suspend fun of(record: MadeRecord) {
        val opens = record.own == null || ownPageOpens(record)
        if (opens && record.own != null) {
            compare("its own page", record, onOwnPage = true) { pages.openOwn(record) }
            countsOf(record)
        }
        if (record.listed != null) compare("the list", record, onOwnPage = false) { pages.openList(record) }
        if (opens) editFormHolds(record)
    }

    /** What a new record's page counts is mostly one of something, so a wrong plural shows there first. */
    private suspend fun countsOf(record: MadeRecord) {
        val language = session.pageFacts()?.language
        val said = CounterText.problem(pages.text(record.name.code), language) ?: return
        delay(LOOK_AGAIN)
        if (CounterText.problem(session.snapshot().visibleText, language) == said) {
            findings.found(FailureReason.UNEXPECTED_RESULT, "its own page $said")
        }
    }

    /** Whether the link the list gives the record opens it. */
    private suspend fun ownPageOpens(record: MadeRecord): Boolean {
        val answers =
            List(2) {
                val address = record.own ?: return false
                val status = pages.statusOf(address)
                val gone = status in GONE || (status ?: 0) >= SERVER_ERROR
                val lost = !gone && !pages.shows(record.name.code) && NOT_THERE.containsMatchIn(session.snapshot().visibleText)
                if (!gone && !lost) {
                    findings.judged++
                    return true
                }
                if (record.linked && pages.openList(record)) {
                    pages.shows(record.name.code)
                    pages.ownLinks(record.name.code).firstOrNull()?.let { record.own = it }
                }
                if (gone) "answers $status" else "says that there is no such page"
            }
        if (record.linked) {
            findings.found(
                FailureReason.RECORD_WRONG,
                "the page of '${record.name.whole}' ${answers.last()} (${record.own}), opened from its own link in the list",
            )
        }
        return false
    }

    /** What is wrong with the record on the page [open] shows, both times it is opened. */
    private suspend fun compare(
        where: String,
        record: MadeRecord,
        onOwnPage: Boolean,
        open: suspend () -> Boolean,
    ) {
        val first = faults(record, onOwnPage, open) ?: return
        findings.judged++
        if (first.isEmpty()) return
        delay(LOOK_AGAIN)
        val second = faults(record, onOwnPage, open) ?: return
        for ((what, fault) in second) {
            if (first[what]?.first == fault.first) findings.found(fault.first, "$where ${fault.second}")
        }
    }

    private suspend fun faults(
        record: MadeRecord,
        onOwnPage: Boolean,
        open: suspend () -> Boolean,
    ): Map<String, Pair<FailureReason, String>>? {
        if (!open()) return null
        val text = pages.text(record.name.code)
        val faults = LinkedHashMap<String, Pair<FailureReason, String>>()
        for (typed in record.typed) {
            val wanted = typed.text ?: continue
            if (!onOwnPage && wanted != record.name) continue
            val shown = RecordTexts.find(text, wanted) ?: continue
            val reason = reasonFor(shown.fault ?: continue, typed.field, onOwnPage) ?: continue
            faults[labelOf(typed.field)] =
                reason to "${shown.fault.words} in '${labelOf(typed.field)}': typed '${shortOf(wanted.whole)}', shown '${shown.words}'"
        }
        if (record.name.hasTags && session.isSelectorVisible("b:has-text(\"${record.name.emphasised}\")")) {
            faults["tags"] = FailureReason.RECORD_WRONG to "runs the tags typed into the name as its own: '<b>' made the text bold"
        }
        if (onOwnPage) {
            for (typed in record.typed) otherValue(text, typed)?.let { faults[labelOf(typed.field)] = it }
        }
        return faults
    }

    /** A longer text may be drawn from marks of its own (`5 < 6`, lists), so there only what no such reading explains counts. */
    private fun reasonFor(
        fault: TextFault,
        field: FormField,
        onOwnPage: Boolean,
    ): FailureReason? =
        when (fault) {
            TextFault.ESCAPED, TextFault.LETTERS -> FailureReason.RECORD_WRONG
            TextFault.CUT -> if (onOwnPage) FailureReason.RECORD_WRONG else FailureReason.UNEXPECTED_RESULT
            else -> FailureReason.UNEXPECTED_RESULT.takeIf { field.type != "textarea" }
        }

    /** The page names the field once with another value behind it, and shows the typed one nowhere. */
    private fun otherValue(
        text: String,
        typed: TypedField,
    ): Pair<FailureReason, String>? {
        val field = typed.field
        val name = field.label.trim(' ', '*', ':').ifEmpty { return null }
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val at = lines.indices.filter { lines[it].startsWith(name, ignoreCase = true) }.singleOrNull() ?: return null
        val behind = lines[at].drop(name.length).trim(' ', ':', '\t').ifEmpty { lines.getOrNull(at + 1).orEmpty() }
        if (field.type == "select") {
            val shown = field.optionLabels.firstOrNull { it.isNotBlank() && it.trim().equals(behind, ignoreCase = true) } ?: return null
            if (typed.stood.isBlank() || text.contains(typed.stood, ignoreCase = true)) return null
            return FailureReason.RECORD_WRONG to "shows '$shown' for '$name' where '${typed.stood}' was chosen"
        }
        val wanted = typed.stood.toBigDecimalOrNull()?.takeIf { field.type == "number" || field.numeric } ?: return null
        val shown = SiteNumbers.of(behind).firstOrNull() ?: return null
        if (SiteNumbers.shows(text, setOf(wanted))) return null
        return FailureReason.UNEXPECTED_RESULT to "shows ${shown.first().toPlainString()} for '$name' where ${typed.stood} was typed"
    }

    private suspend fun editFormHolds(record: MadeRecord) {
        val first = differences(record) ?: return
        findings.judged++
        if (first.isEmpty()) return
        delay(LOOK_AGAIN)
        val second = differences(record) ?: return
        for ((what, fault) in second) if (what in first) findings.found(fault.first, "its edit form ${fault.second}")
    }

    private suspend fun differences(record: MadeRecord): Map<String, Pair<FailureReason, String>>? {
        val edit = pages.edit(record) ?: return null
        val wrong = LinkedHashMap<String, Pair<FailureReason, String>>()
        for (typed in record.typed) {
            val field = edit.like(typed.field) ?: continue
            val value = session.fieldValue(field.selector) ?: continue
            val label = labelOf(typed.field)
            val text = typed.text
            if (text != null) {
                val fault = RecordTexts.inField(value, text) ?: continue
                val lost = fault == TextFault.CHANGED && value.isBlank()
                // A note about one change is asked for anew each time.
                if (lost && RecordForm.isAboutTheChange(field)) continue
                val reason = if (lost) FailureReason.RECORD_WRONG else reasonFor(fault, field, onOwnPage = true) ?: continue
                wrong[label] = reason to "holds '${shortOf(value)}' in '$label' where '${shortOf(text.whole)}' was typed"
            } else if (!sameValue(field, value, typed.stood)) {
                wrong[label] =
                    FailureReason.RECORD_WRONG to "holds '${shortOf(value)}' in '$label' where '${shortOf(typed.stood)}' was typed"
            }
        }
        return wrong
    }

    /** A field of another kind, a time zone in a time, and a text of a shape of its own say nothing. */
    private fun sameValue(
        field: FormField,
        value: String,
        typed: String,
    ): Boolean {
        if (typed.isBlank()) return true
        val number = typed.toBigDecimalOrNull()
        return when {
            field.type == "number" && number != null -> value.toBigDecimalOrNull()?.compareTo(number) == 0
            field.type == "select" || field.type == "date" -> value.trim().equals(typed.trim(), ignoreCase = true)
            else -> true
        }
    }

    private companion object {
        val NOT_THERE = Regex("\\b404\\b|not found|doesn't exist|does not exist|tapılmadı|не найден|bulunamadı", RegexOption.IGNORE_CASE)
        const val SERVER_ERROR = 500
        val GONE = setOf(400, 404, 410)
        val LOOK_AGAIN = 2.seconds
    }
}

/** The field of this form that stands for [typed] of another one, by its selector or its name. */
internal fun EditForm.like(typed: FormField): FormField? =
    fields.singleOrNull { it.selector == typed.selector && it.type == typed.type }
        ?: fields.singleOrNull { it.label.isNotBlank() && it.label == typed.label && it.type == typed.type }
