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

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.FailureReason
import az.petek.browser.domain.ClosedPageException
import az.petek.browser.domain.FormField
import az.petek.evidence.domain.NOT_JUDGED
import kotlinx.coroutines.delay
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** One run of `record_checks` ([RecordChecksRunFunction]): the records it made and what it found wrong with them. */
internal class RecordCheck(
    private val trace: RunTrace,
    private val page: String,
    private val submit: String,
    list: String?,
    private val belowZero: Boolean,
    private val budget: Duration,
) {
    private class Problem(
        val reason: FailureReason,
        val words: String,
    )

    private val session get() = trace.runtime.session
    private val pages = RecordPages(trace, page, submit, list)
    private val places = RecordPlaces(trace, pages)
    private val removal = RecordRemoval(trace)
    private val refusals = RecordRefusals(trace) { words -> found(FailureReason.UNEXPECTED_RESULT, words) }
    private val start = trace.now().wall.toEpochMilli()
    private val today: LocalDate =
        trace
            .now()
            .wall
            .atOffset(ZoneOffset.UTC)
            .toLocalDate()
    private val problems = mutableListOf<Problem>()
    private val untried = mutableListOf<String>()
    private var judged = 0
    private var codes = 0

    /** How the record is filled in: with all that breaks pages, or like anybody would. */
    private enum class Style { AWKWARD, PLAIN, WORD }

    /** What the site took the first record's name as: every later name is of the same kind. */
    private var taken = Style.AWKWARD

    /** How the site answered the last first record it did not take. */
    private var answer: String? = null

    suspend fun run(): ActionOutcome {
        val fields = trace.formOn(page, submit) ?: return notJudged("$submit was not shown")
        RecordForm.refusal(page, submit, fields)?.let { return notJudged(it) }
        val form = RecordForm.of(fields, page) ?: return notJudged("its form has no empty field for a name")
        if (form.name.length in 1..<LEAST_NAME) return notJudged("its name holds only ${form.name.length} characters")
        val unique = saysUnique()

        val record = create() ?: return outcome("the site did not take the form filled in${answer?.let { " ($it)" }.orEmpty()}")
        if (!pages.find(record)) return outcome("no page shows the new record: ${record.result.describe()}")
        part("the record as typed") { shownAsTyped(record) }
        part("an edit") { edited(record) }
        part("emptying a field") { emptied(record) }
        part("blanks") { blanks(record) }
        part("a long word in the name") { longWord(form) }
        part("a long text") { long(form) }
        if (belowZero) part("a number below zero") { belowZero(form) }
        part("a part of a whole number") { fraction(form) }
        part("an end before its start") { turnedPeriod(form) }
        part("leaving without saving") { left(record) }
        part("an edit in a sorted list") { editedInSorted(record) }
        part("Escape") { escaped(record) }
        part("a bracket nobody closed") { bracket() }
        part("the same name twice") { if (unique != null) twice(record, unique) else again() }
        part("deleting it again") { deleted(record) }
        return outcome(null)
    }

    /** Runs [check] while there is time for it; what could not be tried is named in the summary. */
    private suspend fun part(
        name: String,
        check: suspend () -> Unit,
    ) {
        if ((trace.now().wall.toEpochMilli() - start).milliseconds > budget) {
            untried += name
            return
        }
        try {
            check()
        } catch (_: ClosedPageException) {
            untried += name
        }
    }

    private suspend fun found(
        reason: FailureReason,
        words: String,
    ) {
        trace.captureScreenshot()
        problems += Problem(reason, words)
    }

    private fun outcome(why: String?): ActionOutcome {
        val where = trace.addressOf(page)
        val rest = untried.takeIf { it.isNotEmpty() }?.let { " Not tried: ${it.distinct().joinToString()}." }.orEmpty()
        if (problems.isEmpty()) {
            if (why != null || judged == 0) return notJudged(why ?: "nothing of it could be compared", rest)
            return succeeded("$where: the new record was shown and kept as typed in $judged comparisons.$rest")
        }
        val sorted = problems.sortedBy { ORDER.indexOf(it.reason) }
        val more = why?.let { " Then $it." }.orEmpty()
        return failed(
            sorted.first().reason,
            "${sorted.size} problem(s) with a new record of $where: ${sorted.joinToString("; ") { it.words }}.$more$rest",
        )
    }

    private fun notJudged(
        why: String,
        rest: String = "",
    ) = succeeded("$NOT_JUDGED the records of ${trace.addressOf(page)}: $why.$rest")

    // --- making a record -------------------------------------------------------------------------------------------------

    private fun code(): String = RecordText.code(start * CODES_APART + codes++)

    /** A name the site has no reason to refuse. */
    private fun usual(word: String): RecordText = if (taken == Style.WORD) RecordText.word(code()) else RecordText.plain(code(), word)

    private fun oneWord(length: Int): RecordText =
        if (taken ==
            Style.WORD
        ) {
            RecordText.word(code()).let { it.copy(whole = it.first.padEnd(length, 'w')) }
        } else {
            RecordText.oneWord(code(), length)
        }

    /** The first record: with an awkward name, or with a plain one when the site refuses that, or with one word at last. */
    private suspend fun create(): MadeRecord? {
        for (style in Style.entries) {
            taken = style
            val made = send("a new record with ${NAMED.getValue(style)}", style) ?: continue
            if (!made.result.turnedDown && made.result.writes.none { it.status >= SERVER_ERROR }) return made
            answer = made.result.describe()
        }
        return null
    }

    /**
     * Fills the form in for a new record and sends it, [name] and [instead] in place of what it would type. An answer that
     * says the site broke is asked for a second time and then is a problem of its own.
     */
    private suspend fun send(
        what: String,
        style: Style,
        name: ((RecordForm) -> RecordText)? = null,
        instead: (RecordForm) -> Map<String, String> = { emptyMap() },
    ): MadeRecord? {
        var last: MadeRecord? = null
        repeat(2) {
            val fields = trace.formOn(page, submit) ?: return last
            val form = RecordForm.of(fields, page) ?: return last
            last = fill(form, style, name, instead)
            refusals.of(last, form.fields)
            if (last.result.writes.none { it.status >= SERVER_ERROR }) return last
        }
        last?.let {
            found(FailureReason.UNHEALTHY_PAGE, "the site answered with an error to $what, twice (${it.result.describe()})")
        }
        return last
    }

    private suspend fun fill(
        form: RecordForm,
        style: Style,
        name: ((RecordForm) -> RecordText)?,
        instead: (RecordForm) -> Map<String, String>,
    ): MadeRecord {
        val awkward = style == Style.AWKWARD
        val texts = LinkedHashMap<String, RecordText>()
        val called = name?.invoke(form) ?: if (awkward) RecordText.awkward(code(), form.name.length) else usual("qeyd")
        texts[form.name.selector] = called
        for (field in form.others) if (fits(field, PLAIN_LENGTH)) texts[field.selector] = RecordText.plain(code())
        for (field in form.texts) {
            if (fits(field, LINES_LENGTH)) {
                texts[field.selector] =
                    code().let { if (awkward) RecordText.lines(it) else RecordText.plain(it) }
            }
        }
        val needed = form.fields.filter { (it.required && it.value.isBlank()) || (it.type == "checkbox" && trace.mustBeFilled(it)) }
        val values = FormValues.of(needed, trace.runtime.identity, trace.now(), OwnTexts.MARK).toMutableMap()
        if (awkward) {
            for (field in form.numbers) {
                if (field.value.toBigDecimalOrNull()?.signum() in
                    NOTHING_TYPED
                ) {
                    number(field)?.let { values[field.selector] = it }
                }
            }
            for (field in form.choices) values[field.selector] = field.options[1]
        }
        values += form.dates(today)
        values += texts.mapValues { it.value.whole }
        val replaced = instead(form)
        values += replaced
        // A page may put an editor of its own in the place of a field after it was read; nobody can type into it then.
        for (selector in values.keys.toList()) if (selector !in replaced && !session.isSelectorVisible(selector)) values -= selector
        FormValues.fill(trace, form.fields, values)
        val typed =
            form.fields.filter { it.selector in values && it.type !in BOXES }.mapNotNull { field ->
                val stood = session.fieldValue(field.selector) ?: return@mapNotNull null
                val text = texts[field.selector]?.takeIf { field.selector !in replaced && RecordTexts.inField(stood, it) == null }
                TypedField(field, stood, text)
            }
        val result = trace.sendForm(submit, emptyList(), values)
        return MadeRecord(called, typed, result, trace.currentUrl())
    }

    private fun fits(
        field: FormField,
        length: Int,
    ): Boolean = field.value.isBlank() && (field.length == 0 || field.length >= length)

    /** A number nothing else on the site is likely to have, with a fraction where the field says it takes one. */
    private suspend fun number(field: FormField): String? {
        val step = trace.attribute(field.selector, "step").orEmpty()
        val wanted = if (step == "any" || step == "0.01" || step == "0.1") "1207.5" else "1207"
        if (step.toBigDecimalOrNull()?.let { it > BigDecimal.ONE } == true) return null
        val value = wanted.toBigDecimal()
        val fits =
            (field.min.toBigDecimalOrNull()?.let { value >= it } ?: true) && (field.max.toBigDecimalOrNull()?.let { value <= it } ?: true)
        return wanted.takeIf { fits }
    }

    /** Whether the site keeps [record], as its own code found on a page says. */
    private suspend fun kept(record: MadeRecord): Boolean {
        val result = record.result
        return !result.refused && !result.waits && result.writes.isNotEmpty() && result.writes.all { it.status < REFUSED } &&
            pages.find(record)
    }

    // --- as it was typed -------------------------------------------------------------------------------------------------

    private suspend fun shownAsTyped(record: MadeRecord) {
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
            found(FailureReason.UNEXPECTED_RESULT, "its own page $said")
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
                    judged++
                    return true
                }
                if (record.linked && pages.openList(record)) {
                    pages.shows(record.name.code)
                    pages.ownLinks(record.name.code).firstOrNull()?.let { record.own = it }
                }
                if (gone) "answers $status" else "says that there is no such page"
            }
        if (record.linked) {
            found(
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
        judged++
        if (first.isEmpty()) return
        delay(LOOK_AGAIN)
        val second = faults(record, onOwnPage, open) ?: return
        for ((what, fault) in second) {
            if (first[what]?.first == fault.first) found(fault.first, "$where ${fault.second}")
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
            faults[label(typed.field)] =
                reason to "${shown.fault.words} in '${label(typed.field)}': typed '${short(wanted.whole)}', shown '${shown.words}'"
        }
        if (record.name.hasTags && session.isSelectorVisible("b:has-text(\"${record.name.emphasised}\")")) {
            faults["tags"] = FailureReason.RECORD_WRONG to "runs the tags typed into the name as its own: '<b>' made the text bold"
        }
        if (onOwnPage) {
            for (typed in record.typed) otherValue(text, typed)?.let { faults[label(typed.field)] = it }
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
        judged++
        if (first.isEmpty()) return
        delay(LOOK_AGAIN)
        val second = differences(record) ?: return
        for ((what, fault) in second) if (what in first) found(fault.first, "its edit form ${fault.second}")
    }

    private suspend fun differences(record: MadeRecord): Map<String, Pair<FailureReason, String>>? {
        val edit = pages.edit(record) ?: return null
        val wrong = LinkedHashMap<String, Pair<FailureReason, String>>()
        for (typed in record.typed) {
            val field = edit.like(typed.field) ?: continue
            val value = session.fieldValue(field.selector) ?: continue
            val label = label(typed.field)
            val text = typed.text
            // What was said about one save ("why this change") belongs to that save, and the next one starts anew.
            if (value.isBlank() && ABOUT_THE_SAVE.containsMatchIn("$label ${field.names}")) continue
            if (text != null) {
                val fault = RecordTexts.inField(value, text) ?: continue
                val lost = fault == TextFault.CHANGED && value.isBlank()
                val reason = if (lost) FailureReason.RECORD_WRONG else reasonFor(fault, field, onOwnPage = true) ?: continue
                wrong[label] = reason to "holds '${short(value)}' in '$label' where '${short(text.whole)}' was typed"
            } else if (!sameValue(field, value, typed.stood)) {
                wrong[label] = FailureReason.RECORD_WRONG to "holds '${short(value)}' in '$label' where '${short(typed.stood)}' was typed"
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

    private fun EditForm.like(typed: FormField): FormField? =
        fields.singleOrNull { it.selector == typed.selector && it.type == typed.type }
            ?: fields.singleOrNull { it.label.isNotBlank() && it.label == typed.label && it.type == typed.type }

    // --- changing it -----------------------------------------------------------------------------------------------------

    private suspend fun edited(record: MadeRecord) {
        val edit = pages.edit(record) ?: return run { untried += "an edit (no edit form was found)" }
        val before = valuesOf(record, edit)
        if (!edit.named) return editedText(record, edit, before)
        val old = record.name.code
        val name = usual("dəyişdi")
        trace.fill(edit.name.selector, name.whole)
        val number = record.typed.firstNotNullOfOrNull { typed -> edit.like(typed.field)?.takeIf { it.type == "number" } }
        val counted = number?.let { session.fieldValue(it.selector) }?.toBigDecimalOrNull()
        val raised = counted?.let { it + BigDecimal.ONE }?.takeIf { up -> number.max.toBigDecimalOrNull()?.let { up <= it } ?: true }
        if (raised != null) trace.fill(number.selector, raised.toPlainString())

        val result = trace.sendForm(edit.submit, emptyList(), mapOf(edit.name.selector to name.whole))
        if (result.writes.any { it.status >= SERVER_ERROR }) {
            found(FailureReason.UNHEALTHY_PAGE, "the site answered with an error to an edit of it (${result.describe()})")
            return
        }
        if (result.refused || result.waits || result.writes.isEmpty()) return run { untried += "an edit (${result.describe()})" }
        record.renamed(name)
        if (!isKept(record, old, result)) return
        judged++
        othersUntouched(record, before - edit.name.selector - setOfNotNull(number?.selector.takeIf { raised != null }))
        listFollows(record, old)
    }

    /** Changes a text of a record whose name the site keeps for good, and looks for it in the form opened again. */
    private suspend fun editedText(
        record: MadeRecord,
        edit: EditForm,
        before: Map<String, String>,
    ) {
        val text = usual("dəyişdi")
        trace.fill(edit.name.selector, text.whole)
        val result = trace.sendForm(edit.submit, emptyList(), mapOf(edit.name.selector to text.whole))
        if (result.writes.any { it.status >= SERVER_ERROR }) {
            found(FailureReason.UNHEALTHY_PAGE, "the site answered with an error to an edit of it (${result.describe()})")
            return
        }
        if (result.refused || result.waits || result.writes.isEmpty()) return run { untried += "an edit (${result.describe()})" }
        record.retyped(text)
        val old = before[edit.name.selector] ?: return
        repeat(KEPT_TRIES) { attempt ->
            if (attempt > 0) delay(KEPT_GAP)
            // Without a form that holds the new text or the old one there is nothing to compare.
            val again = pages.edit(record) ?: return
            val now = session.fieldValue(again.name.selector).orEmpty()
            if (text.code in now) {
                judged++
                return othersUntouched(record, before - edit.name.selector)
            }
            if (now.trim() != old.trim()) return
        }
        judged++
        found(
            FailureReason.EDIT_LOST,
            "the site took a new text in '${label(
                edit.name,
            )}' (${result.describe()}), but its edit form holds the old one after it was opened again",
        )
    }

    private suspend fun valuesOf(
        record: MadeRecord,
        edit: EditForm,
    ): Map<String, String> =
        record.typed
            .mapNotNull { edit.like(it.field) }
            .mapNotNull { field -> session.fieldValue(field.selector)?.let { field.selector to it } }
            .toMap()

    /** Whether the record has its new name; a site that saves a while after it answered gets some tries. */
    private suspend fun isKept(
        record: MadeRecord,
        old: String,
        result: FormResult,
    ): Boolean {
        // An address made of the name moves with it.
        val landed = trace.currentUrl().substringBefore('?')
        val beside =
            landed.substringBeforeLast('/') ==
                record.own
                    .orEmpty()
                    .substringBefore('?')
                    .substringBeforeLast('/')
        if (record.own != null && result.moved && beside && !pages.isList(landed) && pages.shows(record.name.code)) record.own = landed
        var stillOld = 0
        repeat(KEPT_TRIES) { attempt ->
            if (attempt > 0) delay(KEPT_GAP)
            if (!pages.openHome(record)) return false
            if (pages.shows(record.name.code)) return true
            if (pages.shows(old, NOW)) stillOld++
            if (record.linked && pages.openList(record) && pages.shows(record.name.code, NOW)) {
                pages.ownLinks(record.name.code).firstOrNull()?.let { record.own = it }
            }
        }
        if (stillOld == KEPT_TRIES) {
            // A list may be the only thing that is late: what its edit form holds is what was kept.
            if (record.own == null && pages
                    .edit(record)
                    ?.name
                    ?.value
                    ?.contains(record.name.code) == true
            ) {
                return true
            }
            found(
                FailureReason.EDIT_LOST,
                "the site took a new name for it (${result.describe()}), but ${if (record.own == null) "the list" else "its own page"} shows the old one after it was opened again",
            )
        }
        return false
    }

    private suspend fun othersUntouched(
        record: MadeRecord,
        before: Map<String, String>,
    ) {
        suspend fun changed(): Map<String, String> {
            val edit = pages.edit(record) ?: return emptyMap()
            return before.filter { (selector, value) ->
                edit.fields.any { it.selector == selector } && session.fieldValue(selector)?.let { it != value } == true
            }
        }
        val first = changed().keys
        if (first.isEmpty()) return
        delay(LOOK_AGAIN)
        val fields = pages.edit(record)?.fields.orEmpty()
        for ((selector, value) in changed()) {
            if (selector !in first) continue
            val now = session.fieldValue(selector).orEmpty()
            val label = fields.firstOrNull { it.selector == selector }?.let(::label).orEmpty()
            found(
                FailureReason.RECORD_WRONG,
                "an edit that left '$label' alone changed it from '${short(value)}' to '${short(now)}'",
            )
        }
    }

    /** The list shows the new name too, once a site that draws it from a store has had its time. */
    private suspend fun listFollows(
        record: MadeRecord,
        old: String,
    ) {
        repeat(LIST_TRIES) { attempt ->
            if (attempt > 0) delay(LIST_GAP)
            if (!pages.openList(record) || pages.shows(record.name.code)) return
            if (!pages.shows(old, NOW)) return
        }
        found(FailureReason.RECORD_WRONG, "the list still shows its old name after an edit that was kept")
    }

    /** A text the form does not need is taken out again: once the site said it saved that, the text is gone. */
    private suspend fun emptied(record: MadeRecord) {
        // A site that loses every edit loses this one too.
        if (problems.any { it.reason == FailureReason.EDIT_LOST }) return
        val edit = pages.edit(record) ?: return
        val field =
            record.typed
                .filter { it.text != null && it.text.code != record.name.code && it.field.selector != edit.name.selector }
                .mapNotNull { edit.like(it.field) }
                .firstOrNull { it.selector != edit.name.selector && it.value.isNotBlank() && !it.required && !trace.mustBeFilled(it) }
                ?: return
        // As it stands in the field: [FormField.value] is one line of it.
        val before = session.fieldValue(field.selector)?.trim() ?: return
        trace.fill(field.selector, "")
        val result = trace.sendForm(edit.submit, emptyList(), mapOf(field.selector to ""))
        if (result.refused || result.waits || result.writes.isEmpty() || result.writes.any { it.status >= REFUSED }) return

        suspend fun back(): Boolean {
            val again = pages.edit(record) ?: return false
            val same = again.fields.singleOrNull { it.selector == field.selector && it.label == field.label } ?: return false
            return session.fieldValue(same.selector)?.trim() == before
        }
        judged++
        if (!back()) return
        delay(LOOK_AGAIN)
        if (!back()) return
        found(
            FailureReason.EDIT_LOST,
            "the site took '${label(field)}' without its text (${result.describe()}), but the old text is there again",
        )
    }

    /** Types another name into the edit form and leaves it without saving. */
    private suspend fun left(record: MadeRecord) {
        val edit = pages.edit(record)?.takeIf { it.named } ?: return
        val name = usual("saxlanmadı")
        if (typedAndSaved(edit.name, name)) return
        val how = if (pages.cancel()) "pressing the button that cancels" else "leaving the page"
        delay(LEFT_WAIT)
        if (saved(record, name)) found(FailureReason.RECORD_WRONG, "a new name typed into its edit form was saved by $how")
        judged++
    }

    /** Types [name] into [field]; true when the page saves while somebody types, so there is nothing to leave unsaved. */
    private suspend fun typedAndSaved(
        field: FormField,
        name: RecordText,
    ): Boolean {
        session.mutations(trace.now())
        val since = trace.now()
        trace.fill(field.selector, name.whole)
        delay(AUTOSAVE_WAIT)
        return session.mutations(since).isNotEmpty()
    }

    private suspend fun saved(
        record: MadeRecord,
        name: RecordText,
    ): Boolean {
        // A draft kept in the browser fills the form again, so only what stands beside it, or in the list, says "saved".
        if (record.listed != null) return pages.openList(record) && session.waitForText(name.code, SAVED_WAIT).found
        return pages.openOwn(record) && session.waitForText(name.code, SAVED_WAIT).found
    }

    /** Escape closes the dialog a form stands in, and saves nothing; only of a dialog that says it can be closed. */
    private suspend fun escaped(record: MadeRecord) {
        val opened: suspend () -> FormField? = {
            val edit = pages.edit(record)?.takeIf { it.named }
            if (edit != null && record.codes.any { pages.inDialog(it) }) {
                edit.name
            } else if (RunTrace.PRESSED in page) {
                trace.formOn(page, submit)?.let { RecordForm.of(it, page) }?.name
            } else {
                null
            }
        }
        val name = usual("saxlanmadı")
        val field = opened() ?: return
        if (!session.isSelectorVisible(field.selector) || !pages.saysItCloses()) return
        trace.fill(field.selector, "")
        if (typedAndSaved(field, name) || !pages.inDialog(name.code)) return
        trace.press(field.selector, "Escape")
        delay(LEFT_WAIT)
        if (saved(record, name)) found(FailureReason.RECORD_WRONG, "a name typed into its dialog was saved by pressing Escape")
        judged++
        // With nothing typed there is nothing to ask about, so the dialog has no reason to stay.
        val again = opened() ?: return
        repeat(2) {
            trace.press(again.selector, "Escape")
            delay(LEFT_WAIT)
            if (!session.isSelectorVisible(again.selector)) return
        }
        found(FailureReason.UNEXPECTED_RESULT, "Escape does not close the dialog of its form")
    }

    // --- what a site should not take ---------------------------------------------------------------------------------------

    private suspend fun blanks(valid: MadeRecord) {
        val fields = trace.formOn(page, submit) ?: return
        val form = RecordForm.of(fields, page) ?: return
        val marked = (listOf(form.name) + form.texts + form.others).filter { trace.mustBeFilled(it) }.take(MOST_BLANK)
        // What the record is called is asked for even where only the site itself says so.
        for (field in (listOf(form.name) + form.titles + marked).distinct()) {
            val what = "nothing but blanks in '${label(field)}'"

            suspend fun taken(text: String): Boolean {
                val made = send(what, Style.PLAIN, instead = { mapOf(field.selector to text) }) ?: return false
                val result = made.result
                val went = !result.refused && !result.waits && result.writes.isNotEmpty() && result.writes.all { it.status < REFUSED }
                if (!went) return false
                // Another text of the same record, found in the site, proves it; else the same way on as the valid one.
                if (field.selector != form.name.selector) return pages.find(made)
                return made.typed.any { it.text != null && pages.shows(it.text.code) } || result.sameAs(valid.result)
            }
            val needed = field in marked || !taken("")
            if (needed && taken(BLANKS)) {
                val why = if (field in marked) "which the page marks as needed" else "though it refuses an empty one"
                found(FailureReason.RULE_BROKEN, "it took $what, $why")
            }
            judged++
        }
    }

    private suspend fun long(form: RecordForm) {
        // One word of many letters is what [longWord] tries.
        if (form.name.length in 1..<LONG || taken == Style.WORD) return
        val before = places.widths(null)
        val made = send("a name of $LONG characters", Style.PLAIN, name = { RecordText.long(code(), LONG) }) ?: return
        if (!kept(made)) return
        judged++
        places.widened(made, before, "a name of $LONG characters").forEach { found(FailureReason.UNEXPECTED_RESULT, it) }
        val typed = made.typed.firstOrNull { it.text == made.name } ?: return

        suspend fun cut(): String? {
            val edit = pages.edit(made)?.takeIf { it.named }
            if (edit != null) {
                val value = session.fieldValue(edit.name.selector) ?: return null
                return value.takeIf { RecordTexts.inField(it, made.name) == TextFault.CUT }
            }
            val opened = if (made.own != null) pages.openOwn(made) else pages.openList(made)
            if (!opened) return null
            return RecordTexts.find(pages.text(made.name.code), made.name)?.takeIf { it.fault == TextFault.CUT }?.words
        }
        if (cut() == null) return
        delay(LOOK_AGAIN)
        val left = cut() ?: return
        val reason = if (made.own != null) FailureReason.RECORD_WRONG else FailureReason.UNEXPECTED_RESULT
        found(
            reason,
            "of the $LONG characters typed into '${label(
                typed.field,
            )}' only the first ones are left, and nothing says so: '…${left.takeLast(TAIL)}'",
        )
    }

    /** A name of one long word is allowed and has nowhere to break: the pages that show it must still hold together. */
    private suspend fun longWord(form: RecordForm) {
        val length = if (form.name.length in 1..<LONG_WORD) form.name.length else LONG_WORD
        val before = places.widths(null)
        val made = send("a name of one long word", Style.PLAIN, name = { oneWord(length) }) ?: return
        if (!kept(made)) return
        judged++
        places.broken(made, before).forEach { found(FailureReason.UNEXPECTED_RESULT, it) }
    }

    /** Saving an edit begun in a sorted list leads back to that list, sorted as it was. */
    private suspend fun editedInSorted(record: MadeRecord) {
        val sorted = places.openSorted(record) ?: return
        val edit = pages.editHere(record)?.takeIf { it.named } ?: return
        val name = usual("sıralandı")
        trace.fill(edit.name.selector, name.whole)
        val result = trace.sendForm(edit.submit, emptyList(), mapOf(edit.name.selector to name.whole))
        if (result.refused || result.waits || result.writes.isEmpty() || result.writes.any { it.status >= REFUSED }) return
        record.renamed(name)
        judged++
        if (places.forgot(sorted)) {
            found(FailureReason.UNEXPECTED_RESULT, "saving an edit in the list sorted by '${sorted.label}' puts the usual order back")
        }
    }

    /** Deletes the record, the check's own, from its list: it is gone everywhere, and the list stays as it was arranged. */
    private suspend fun deleted(record: MadeRecord) {
        val sorted = places.openSorted(record)
        if (sorted == null && !pages.openList(record)) return
        val code = record.codes.firstOrNull { pages.shows(it) } ?: return
        val answers = removal.fromRow(code) ?: return
        if (answers.any { it.status >= SERVER_ERROR }) {
            found(
                FailureReason.UNHEALTHY_PAGE,
                "the site answered with an error to deleting it (${answers.joinToString { it.describe() }})",
            )
            return
        }
        if (answers.any { it.status >= REFUSED }) return
        judged++
        if (sorted != null && places.forgot(sorted)) {
            found(FailureReason.UNEXPECTED_RESULT, "deleting it from the list sorted by '${sorted.label}' puts the usual order back")
        }
        repeat(LIST_TRIES) { attempt ->
            if (attempt > 0) delay(LIST_GAP)
            if (pages.openList(record) && pages.shows(code, NOW)) return@repeat
            return ownPageGone(record, code)
        }
        found(FailureReason.RECORD_WRONG, "the list still shows it after the site deleted it")
    }

    private suspend fun ownPageGone(
        record: MadeRecord,
        code: String,
    ) {
        val own = record.own ?: return

        suspend fun opens(): Boolean =
            pages.statusOf(own) in OPENS && pages.shows(code) && !KEPT_ASIDE.containsMatchIn(session.snapshot().visibleText)
        if (!opens()) return
        delay(LOOK_AGAIN)
        if (opens()) found(FailureReason.RECORD_WRONG, "its page $own still opens after the site deleted it")
    }

    private suspend fun belowZero(form: RecordForm) {
        val ruled = form.numbers.firstOrNull { field -> (field.min.toBigDecimalOrNull()?.signum() ?: -1) >= 0 }
        val field = ruled ?: FormValues.counted(form.numbers) ?: return
        val what = "$BELOW_ZERO in '${label(field)}'"
        val made = send(what, Style.PLAIN, instead = { mapOf(field.selector to BELOW_ZERO) }) ?: return
        if (made.typed.none { it.field.selector == field.selector && it.stood == BELOW_ZERO } || !kept(made)) return
        judged++
        // A site may turn it into a zero, which is its right.
        val edit = pages.edit(made)
        val stays =
            if (edit != null) {
                edit
                    .like(field)
                    ?.let { session.fieldValue(it.selector) }
                    ?.toBigDecimalOrNull()
                    ?.compareTo(BELOW_ZERO.toBigDecimal()) == 0
            } else {
                made.own != null && pages.openOwn(made) && MINUS_TWO.containsMatchIn(pages.text(made.name.code))
            }
        if (!stays) return
        if (ruled != null) {
            found(FailureReason.RULE_BROKEN, "it took $what, where the page says the least is ${ruled.min}")
        } else {
            found(FailureReason.WRONG_NUMBER_ACCEPTED, "it took $what")
        }
    }

    /** A field that holds whole numbers only refuses 1.5 or keeps it; a site that makes another number of it has to say so. */
    private suspend fun fraction(form: RecordForm) {
        val field = FormValues.counted(form.numbers) ?: form.numbers.firstOrNull() ?: return
        val what = "$FRACTION in '${label(field)}'"
        val made = send(what, Style.PLAIN, instead = { mapOf(field.selector to FRACTION) }) ?: return
        if (made.typed.none { it.field.selector == field.selector && it.stood == FRACTION } || !kept(made)) return
        val edit = pages.edit(made) ?: return
        val value = edit.like(field)?.let { session.fieldValue(it.selector) } ?: return
        judged++
        if (value.replace(',', '.').toBigDecimalOrNull()?.compareTo(FRACTION.toBigDecimal()) == 0) return
        found(FailureReason.UNEXPECTED_RESULT, "it took $what, but holds '${short(value)}' there and nothing says so")
    }

    private suspend fun turnedPeriod(form: RecordForm) {
        val (from, until) = form.period ?: return
        val what = "an end before the start ('${label(until)}' before '${label(from)}')"
        val made = send(what, Style.PLAIN, instead = { it.turned(today).orEmpty() }) ?: return
        judged++
        if (kept(made)) found(FailureReason.RULE_BROKEN, "it took $what")
    }

    private suspend fun twice(
        record: MadeRecord,
        rule: String,
    ) {
        if (record.listed == null) return
        val made = send("the same name twice", Style.PLAIN, name = { record.name }) ?: return
        judged++
        if (made.result.refused || !pages.openList(record) || !pages.shows(record.name.code)) return
        val rows = session.rowsWith(record.name.first)?.rows ?: return
        if (rows > 1) found(FailureReason.RULE_BROKEN, "it took the same name twice although the page says '$rule'")
    }

    /** A name that is no pattern may be refused with a reason; [send] tells an answer that says the site broke. */
    private suspend fun bracket() {
        if (send("a name with a bracket nobody closed", taken, name = { RecordText.bracket(code(), taken == Style.WORD) }) != null) judged++
    }

    /**
     * Two records of one name where the page says nothing about it: the site keeps both or refuses the second. One that
     * takes the second and shows one of them has lost the other without a word.
     */
    private suspend fun again() {
        val name = usual("eyni")
        val first = send("a new record", taken, name = { name })?.takeIf { kept(it) && it.listed != null } ?: return
        if (rowsOf(first) != 1) return
        val second = send("the same name twice", taken, name = { name }) ?: return
        judged++
        val result = second.result
        if (result.refused || result.waits || result.writes.isEmpty() || result.writes.any { it.status >= REFUSED }) return
        repeat(KEPT_TRIES) { attempt ->
            if (attempt > 0) delay(KEPT_GAP)
            if (rowsOf(first) != 1) return
        }
        found(
            FailureReason.UNEXPECTED_RESULT,
            "a second record with the same name was taken (${result.describe()}), but the list shows one of the two",
        )
    }

    /** In how many rows of its list [record] stands; null when the list cannot be read. */
    private suspend fun rowsOf(record: MadeRecord): Int? {
        if (!pages.openList(record) || !pages.shows(record.name.code)) return null
        return session.rowsWith(record.name.first)?.rows
    }

    /** The page's own words that a name may be taken only once. */
    private suspend fun saysUnique(): String? =
        session
            .snapshot()
            .visibleText
            .lines()
            .firstOrNull { UNIQUE.containsMatchIn(it) }
            ?.trim()
            ?.take(MAX_SHOWN)

    private fun label(field: FormField): String = field.label.ifEmpty { field.type }

    private fun short(text: String): String = text.replace('\n', ' ').let { if (it.length > MAX_SHOWN) it.take(MAX_SHOWN) + "…" else it }

    private companion object {
        val OPENS = 200..299

        /** A page of a thing in a bin, or of one that says itself that it is gone, may rightly open. */
        val KEPT_ASIDE = Regex("delet|trash|restore|archiv|\\bbin\\b|silin|bərpa|удал|корзин|восстанов", RegexOption.IGNORE_CASE)
        val NAMED =
            mapOf(Style.AWKWARD to "signs of all kinds", Style.PLAIN to "plain words", Style.WORD to "one plain word for a name")
        val ORDER =
            listOf(
                FailureReason.RECORD_WRONG,
                FailureReason.UNHEALTHY_PAGE,
                FailureReason.EDIT_LOST,
                FailureReason.RULE_BROKEN,
                FailureReason.WRONG_NUMBER_ACCEPTED,
                FailureReason.UNEXPECTED_RESULT,
            )
        const val CODES_APART = 100L
        const val LEAST_NAME = 30
        const val PLAIN_LENGTH = 30
        const val LINES_LENGTH = 100
        const val LONG = 300
        const val LONG_WORD = 80
        const val TAIL = 30
        const val MAX_SHOWN = 100
        const val MOST_BLANK = 2
        const val BLANKS = "   "
        const val BELOW_ZERO = "-2"
        const val FRACTION = "1.5"
        val MINUS_TWO = Regex("[-−–]\\s?[^\\d\\s]{0,3}\\s?2([.,]0+)?(?![\\d.,]*\\d)")
        const val SERVER_ERROR = 500
        const val REFUSED = 400
        val GONE = setOf(400, 404, 410)
        val NOTHING_TYPED = setOf(null, 0)
        val BOXES = setOf("checkbox", "radio", "file", "password")
        val NOT_THERE = Regex("\\b404\\b|not found|doesn't exist|does not exist|tapılmadı|не найден", RegexOption.IGNORE_CASE)
        val ABOUT_THE_SAVE =
            Regex(
                "commit|revision|change ?log|\\b(note|comment|message|reason|summary)s? (about|for|on|of) (this|the|your) |" +
                    "(change|update|edit|save)[-_ ]?(note|message|comment|summary|reason|description)|" +
                    "dəyişiklik(lə)? .*qeyd|qeyd.*dəyişiklik|" +
                    "комментарий к (правке|изменени)|описание (правки|изменени)",
                RegexOption.IGNORE_CASE,
            )
        val UNIQUE =
            Regex(
                "(name|title|(?<!\\p{L})ad(ı|lar)?(?!\\p{L})|başlıq|имя|название).{0,40}(unique|unikal|təkrarlan|уникальн)",
                RegexOption.IGNORE_CASE,
            )
        const val KEPT_TRIES = 3
        const val LIST_TRIES = 4
        val NOW = 300.milliseconds
        val KEPT_GAP = 2.seconds
        val LIST_GAP = 3.seconds
        val LOOK_AGAIN = 2.seconds
        val LEFT_WAIT = 1.seconds
        val AUTOSAVE_WAIT = 1500.milliseconds
        val SAVED_WAIT = 2.seconds
    }
}
