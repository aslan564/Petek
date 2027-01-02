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
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.ClosedPageException
import az.petek.browser.domain.FormField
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
    private val list: String?,
    private val belowZero: Boolean,
    private val budget: Duration,
) {
    private val session get() = trace.runtime.session
    private val pages = RecordPages(trace, page, submit, list)
    private val places = RecordPlaces(trace, pages)
    private val removal = RecordRemoval(trace)
    private val findings = RecordFindings(trace, page)
    private val maker = RecordMaker(trace, page, submit, pages, findings)
    private val renames = RecordRenames(trace, pages, maker, findings)
    private val shown = RecordShown(trace, pages, findings)
    private val start = trace.now().wall

    /** What the form for a new record refused for what was typed, which an edit should refuse as well. */
    private var refusesBlanks = false
    private var refusesSameName = false
    private val today: LocalDate = start.atOffset(ZoneOffset.UTC).toLocalDate()

    suspend fun run(): ActionOutcome {
        val fields = trace.formOn(page, submit) ?: return findings.notJudged("$submit was not shown")
        val button = "${session.readText(submit).orEmpty()} ${trace.attribute(submit, "value").orEmpty()}"
        RecordForm.refusal(page, submit, fields, button, listed = list != null)?.let { return findings.notJudged(it) }
        val form = RecordForm.of(fields, page) ?: return findings.notJudged("its form has no empty field for a name")
        if (form.name.length in 1..<LEAST_NAME) return findings.notJudged("its name holds only ${form.name.length} characters")
        val said = session.snapshot().visibleText
        val unique = PageRules.unique(said, form.name.label)?.take(MAX_SHOWN)
        val endsLast = PageRules.endAfterStart(said)?.take(MAX_SHOWN)

        val record =
            maker.create() ?: return findings.outcome("the site did not take the form filled in${maker.answer?.let { " ($it)" }.orEmpty()}")
        if (!pages.find(record)) return findings.outcome("no page shows the new record: ${record.result.describe()}")
        part("the record as typed") { shown.of(record) }
        part("an edit") { edited(record) }
        part("emptying a field") { emptied(record) }
        part("blanks") { blanks(record) }
        part("a long word in the name") { longWord(form) }
        part("a long text") { long(form) }
        if (belowZero) part("a number below zero") { belowZero(form) }
        part("a part of a whole number") { fraction(form) }
        part("an end before its start") { turnedPeriod(form, endsLast) }
        if (record.result.writes.isEmpty()) {
            // Where the site's requests cannot be seen, a page that saves while somebody types looks like one that does not.
            findings.untried += "leaving without saving"
        } else {
            part("leaving without saving") { left(record) }
        }
        part("an edit in a sorted list") { editedInSorted(record) }
        if (record.result.writes.isNotEmpty()) part("Escape") { escaped(record) }
        part("a bracket nobody closed") { bracket() }
        part("the same name twice") { if (unique != null) twice(record, unique) else again() }
        part("deleting it again") { deleted(record) }
        part(RecordRenames.NAME) { renames.check(refusesBlanks, refusesSameName) }
        return findings.outcome(null)
    }

    /** Runs [check] while there is time for it; what could not be tried is named in the summary. */
    private suspend fun part(
        name: String,
        check: suspend () -> Unit,
    ) {
        if ((trace.now().wall.toEpochMilli() - start.toEpochMilli()).milliseconds > budget) {
            findings.untried += name
            return
        }
        try {
            check()
        } catch (_: ClosedPageException) {
            findings.untried += name
        } catch (e: BrowserActionException) {
            // What the other parts found stands, whatever lies over a field of this one.
            if (!RunTrace.isCovered(e)) throw e
            findings.untried += "$name (something lay over what is to be pressed)"
        }
    }

    // --- changing it -----------------------------------------------------------------------------------------------------

    private suspend fun edited(record: MadeRecord) {
        val edit = pages.edit(record) ?: return run { findings.untried += "an edit (no edit form was found)" }
        val before = valuesOf(record, edit)
        if (!edit.named) return editedText(record, edit, before)
        val old = record.name.code
        val name = maker.usual("dəyişdi")
        trace.fill(edit.name.selector, name.whole)
        val number = record.typed.firstNotNullOfOrNull { typed -> edit.like(typed.field)?.takeIf { it.type == "number" } }
        val counted = number?.let { session.fieldValue(it.selector) }?.toBigDecimalOrNull()
        val raised = counted?.let { it + BigDecimal.ONE }?.takeIf { up -> number.max.toBigDecimalOrNull()?.let { up <= it } ?: true }
        if (raised != null) trace.fill(number.selector, raised.toPlainString())

        val result = trace.sendForm(edit.submit, emptyList(), mapOf(edit.name.selector to name.whole))
        if (result.writes.any { it.status >= SERVER_ERROR }) {
            findings.found(FailureReason.UNHEALTHY_PAGE, "the site answered with an error to an edit of it (${result.describe()})")
            return
        }
        val unclear = result.refused || result.waits || result.writes.isEmpty()
        if (unclear && !pages.standsAs(record, name.code, result)) return run { findings.untried += "an edit (${result.describe()})" }
        record.renamed(name)
        if (!isKept(record, old, result)) return
        findings.judged++
        othersUntouched(record, before - edit.name.selector - setOfNotNull(number?.selector.takeIf { raised != null }))
        listFollows(record, old)
    }

    /** Changes a text of a record whose name the site keeps for good, and looks for it in the form opened again. */
    private suspend fun editedText(
        record: MadeRecord,
        edit: EditForm,
        before: Map<String, String>,
    ) {
        val text = maker.usual("dəyişdi")
        trace.fill(edit.name.selector, text.whole)
        val result = trace.sendForm(edit.submit, emptyList(), mapOf(edit.name.selector to text.whole))
        if (result.writes.any { it.status >= SERVER_ERROR }) {
            findings.found(FailureReason.UNHEALTHY_PAGE, "the site answered with an error to an edit of it (${result.describe()})")
            return
        }
        if (result.refused || result.waits || result.writes.isEmpty()) return run { findings.untried += "an edit (${result.describe()})" }
        record.retyped(text)
        val old = before[edit.name.selector] ?: return
        repeat(KEPT_TRIES) { attempt ->
            if (attempt > 0) delay(KEPT_GAP)
            // Without a form that holds the new text or the old one there is nothing to compare.
            val again = pages.edit(record) ?: return
            val now = session.fieldValue(again.name.selector).orEmpty()
            if (text.code in now) {
                findings.judged++
                return othersUntouched(record, before - edit.name.selector)
            }
            if (now.trim() != old.trim()) return
        }
        findings.judged++
        findings.found(
            FailureReason.EDIT_LOST,
            "the site took a new text in '${labelOf(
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
            findings.found(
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
            val label = fields.firstOrNull { it.selector == selector }?.let(::labelOf).orEmpty()
            findings.found(
                FailureReason.RECORD_WRONG,
                "an edit that left '$label' alone changed it from '${shortOf(value)}' to '${shortOf(now)}'",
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
        findings.found(FailureReason.RECORD_WRONG, "the list still shows its old name after an edit that was kept")
    }

    /** A text the form does not need is taken out again: once the site said it saved that, the text is gone. */
    private suspend fun emptied(record: MadeRecord) {
        // A site that loses every edit loses this one too.
        if (findings.losesEdits) return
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
        if (!result.taken) return

        suspend fun back(): Boolean {
            val again = pages.edit(record) ?: return false
            val same = again.fields.singleOrNull { it.selector == field.selector && it.label == field.label } ?: return false
            return session.fieldValue(same.selector)?.trim() == before
        }
        findings.judged++
        if (!back()) return
        delay(LOOK_AGAIN)
        if (!back()) return
        findings.found(
            FailureReason.EDIT_LOST,
            "the site took '${labelOf(field)}' without its text (${result.describe()}), but the old text is there again",
        )
    }

    /** Types another name into the edit form and leaves it without saving. */
    private suspend fun left(record: MadeRecord) {
        val edit = pages.edit(record)?.takeIf { it.named } ?: return
        val name = maker.usual("saxlanmadı")
        if (typedAndSaved(edit.name, name)) return
        val here = trace.currentUrl()
        val pressed = pages.cancel()
        val how = if (pressed != null) "pressing the button that cancels" else "leaving the page"
        delay(LEFT_WAIT)
        val again = pressed != null && DISCARDS.containsMatchIn(pressed) && comesBack(record, edit.name, name, here)
        if (saved(record, name)) {
            findings.found(FailureReason.RECORD_WRONG, "a new name typed into its edit form was saved by $how")
        } else if (again) {
            findings.found(
                FailureReason.UNEXPECTED_RESULT,
                "a new name typed into its edit form and cancelled stands there again once the form is opened anew, so the next edit saves it",
            )
        }
        findings.judged++
    }

    /** Whether the edit form, cancelled and opened again without leaving the page at [here], still holds [name] in [field]. */
    private suspend fun comesBack(
        record: MadeRecord,
        field: FormField,
        name: RecordText,
        here: String,
    ): Boolean {
        suspend fun holds() = name.code in session.fieldValue(field.selector).orEmpty().lowercase()
        // A form that did not close, or that asks whether to discard it, holds what was typed all along.
        if (trace.currentUrl() != here || session.isSelectorVisible(field.selector) || pages.isCovered()) return false
        try {
            pages.editHere(record)
        } catch (e: ClosedPageException) {
            throw e
        } catch (_: BrowserActionException) {
            // Something stands over the page; the next check opens it anew.
            return false
        }
        if (trace.currentUrl() != here || !session.isSelectorVisible(field.selector) || !holds()) return false
        // It may be filled a moment after it opened.
        delay(LOOK_AGAIN)
        return holds()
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
        val name = maker.usual("saxlanmadı")
        val field = opened() ?: return
        if (!session.isSelectorVisible(field.selector) || !pages.saysItCloses()) return
        trace.fill(field.selector, "")
        if (typedAndSaved(field, name) || !pages.inDialog(name.code)) return
        trace.press(field.selector, "Escape")
        delay(LEFT_WAIT)
        if (saved(record, name)) findings.found(FailureReason.RECORD_WRONG, "a name typed into its dialog was saved by pressing Escape")
        findings.judged++
        // With nothing typed there is nothing to ask about, so the dialog has no reason to stay.
        val again = opened() ?: return
        repeat(2) {
            trace.press(again.selector, "Escape")
            delay(LEFT_WAIT)
            if (!session.isSelectorVisible(again.selector)) return
        }
        findings.found(FailureReason.UNEXPECTED_RESULT, "Escape does not close the dialog of its form")
    }

    // --- what a site should not take ---------------------------------------------------------------------------------------

    private suspend fun blanks(valid: MadeRecord) {
        val fields = trace.formOn(page, submit) ?: return
        val form = RecordForm.of(fields, page) ?: return
        val marked = (listOf(form.name) + form.texts + form.others).filter { trace.mustBeFilled(it) }.take(MOST_BLANK)
        // What the record is called is asked for even where only the site itself says so.
        for (field in (listOf(form.name) + form.titles + marked).distinct()) {
            val what = "nothing but blanks in '${labelOf(field)}'"

            suspend fun taken(text: String): Boolean {
                val made = maker.send(what, RecordMaker.Style.PLAIN, instead = { mapOf(field.selector to text) }) ?: return false
                val result = made.result
                // The form still stands there, or an answer of the server's says so: words on another page may be anything.
                val refused = result.ruled && (!result.doubtful || session.fieldValue(field.selector) != null)
                if (field == form.name && text == BLANKS && refused) refusesBlanks = true
                if (!result.taken) return field.selector != form.name.selector && pages.stands(made)
                // Another text of the same record, found in the site, proves it; else the same way on as the valid one.
                if (field.selector != form.name.selector) return pages.find(made)
                return made.typed.any { shownAfter(it) } || result.sameAs(valid.result)
            }
            val needed = field in marked || !taken("")
            if (needed && taken(BLANKS)) {
                val why = if (field in marked) "which the page marks as needed" else "though it refuses an empty one"
                findings.found(FailureReason.RULE_BROKEN, "it took $what, $why")
            }
            findings.judged++
        }
    }

    /** Whether the page shows what was typed into [field] and not only the form that still holds it, as after a refusal. */
    private suspend fun shownAfter(field: TypedField): Boolean {
        val code = field.text?.code ?: return false
        return code !in session.fieldValue(field.field.selector).orEmpty().lowercase() && session.waitForText(code, SAVED_WAIT).found
    }

    private suspend fun long(form: RecordForm) {
        // One word of many letters is what [longWord] tries.
        if (form.name.length in 1..<LONG || maker.taken == RecordMaker.Style.WORD) return
        val before = places.widths(null)
        val made =
            maker.send("a name of $LONG characters", RecordMaker.Style.PLAIN, name = { RecordText.long(maker.code(), LONG) }) ?: return
        if (!maker.kept(made)) return
        findings.judged++
        places.widened(made, before, "a name of $LONG characters").forEach { findings.found(FailureReason.UNEXPECTED_RESULT, it) }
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
        findings.found(
            reason,
            "of the $LONG characters typed into '${labelOf(
                typed.field,
            )}' only the first ones are left, and nothing says so: '…${left.takeLast(TAIL)}'",
        )
    }

    /** A name of one long word is allowed and has nowhere to break: the pages that show it must still hold together. */
    private suspend fun longWord(form: RecordForm) {
        val length = if (form.name.length in 1..<LONG_WORD) form.name.length else LONG_WORD
        val before = places.widths(null)
        val made = maker.send("a name of one long word", RecordMaker.Style.PLAIN, name = { maker.oneWord(length) }) ?: return
        if (!maker.kept(made)) return
        findings.judged++
        places.broken(made, before).forEach { findings.found(FailureReason.UNEXPECTED_RESULT, it) }
    }

    /** Saving an edit begun in a sorted list leads back to that list, sorted as it was. */
    private suspend fun editedInSorted(record: MadeRecord) {
        val sorted = places.openSorted(record) ?: return
        val edit = pages.editHere(record)?.takeIf { it.named } ?: return
        val name = maker.usual("sıralandı")
        trace.fill(edit.name.selector, name.whole)
        val result = trace.sendForm(edit.submit, emptyList(), mapOf(edit.name.selector to name.whole))
        if (!result.taken) return
        record.renamed(name)
        findings.judged++
        if (places.forgot(sorted)) {
            findings.found(
                FailureReason.UNEXPECTED_RESULT,
                "saving an edit in the list sorted by '${sorted.label}' puts the usual order back",
            )
        }
    }

    /** Deletes the record, the check's own, from its list: it is gone everywhere, and the list stays as it was arranged. */
    private suspend fun deleted(record: MadeRecord) {
        val sorted = places.openSorted(record)
        if (sorted == null && !pages.openList(record)) return
        val code = record.codes.firstOrNull { pages.shows(it) } ?: return
        if (!removal.offered(code)) return
        val answers = removal.fromRow(code)
        if (answers == null) {
            findings.untried += "deleting it again"
            return
        }
        if (answers.any { it.status >= SERVER_ERROR }) {
            findings.found(
                FailureReason.UNHEALTHY_PAGE,
                "the site answered with an error to deleting it (${answers.joinToString { it.describe() }})",
            )
            return
        }
        if (answers.any { it.status >= REFUSED_FROM }) return
        findings.judged++
        if (sorted != null && places.forgot(sorted)) {
            findings.found(
                FailureReason.UNEXPECTED_RESULT,
                "deleting it from the list sorted by '${sorted.label}' puts the usual order back",
            )
        }
        repeat(LIST_TRIES) { attempt ->
            if (attempt > 0) delay(LIST_GAP)
            if (pages.openList(record) && pages.shows(code, NOW)) return@repeat
            return ownPageGone(record, code)
        }
        findings.found(FailureReason.RECORD_WRONG, "the list still shows it after the site deleted it")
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
        if (opens()) findings.found(FailureReason.RECORD_WRONG, "its page $own still opens after the site deleted it")
    }

    private suspend fun belowZero(form: RecordForm) {
        val ruled = form.numbers.firstOrNull { field -> (field.min.toBigDecimalOrNull()?.signum() ?: -1) >= 0 }
        val field = ruled ?: FormValues.counted(form.numbers) ?: return
        val what = "$BELOW_ZERO in '${labelOf(field)}'"
        val made = maker.send(what, RecordMaker.Style.PLAIN, instead = { mapOf(field.selector to BELOW_ZERO) }) ?: return
        if (made.typed.none { it.field.selector == field.selector && it.stood == BELOW_ZERO } || !maker.kept(made)) return
        findings.judged++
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
            findings.found(FailureReason.RULE_BROKEN, "it took $what, where the page says the least is ${ruled.min}")
        } else {
            findings.found(FailureReason.WRONG_NUMBER_ACCEPTED, "it took $what")
        }
    }

    /** A field that holds whole numbers only refuses 1.5 or keeps it; a site that makes another number of it has to say so. */
    private suspend fun fraction(form: RecordForm) {
        val field = FormValues.counted(form.numbers) ?: form.numbers.firstOrNull() ?: return
        val what = "$FRACTION in '${labelOf(field)}'"
        val made = maker.send(what, RecordMaker.Style.PLAIN, instead = { mapOf(field.selector to FRACTION) }) ?: return
        if (made.typed.none { it.field.selector == field.selector && it.stood == FRACTION } || !maker.kept(made)) return
        val edit = pages.edit(made) ?: return
        val value = edit.like(field)?.let { session.fieldValue(it.selector) } ?: return
        findings.judged++
        if (value.replace(',', '.').toBigDecimalOrNull()?.compareTo(FRACTION.toBigDecimal()) == 0) return
        findings.found(FailureReason.UNEXPECTED_RESULT, "it took $what, but holds '${shortOf(value)}' there and nothing says so")
    }

    /** A site may have its reasons; only a rule in the page's own words, [rule], is broken by it. */
    private suspend fun turnedPeriod(
        form: RecordForm,
        rule: String?,
    ) {
        val (from, until) = form.period ?: return
        val what = "an end before the start ('${labelOf(until)}' before '${labelOf(from)}')"
        val made = maker.send(what, RecordMaker.Style.PLAIN, instead = { it.turned(today).orEmpty() }) ?: return
        findings.judged++
        if (!maker.kept(made)) return
        if (rule != null) {
            findings.found(FailureReason.RULE_BROKEN, "it took $what although the page says '$rule'")
        } else {
            findings.found(FailureReason.UNEXPECTED_RESULT, "it took $what")
        }
    }

    private suspend fun twice(
        record: MadeRecord,
        rule: String,
    ) {
        if (record.listed == null) return
        val made = maker.send("the same name twice", RecordMaker.Style.PLAIN, name = { record.name }) ?: return
        findings.judged++
        val rows = pages.rowsOf(record) ?: return
        refusesSameName = made.result.ruled && rows == 1
        if (made.result.refused) return
        if (rows > 1) findings.found(FailureReason.RULE_BROKEN, "it took the same name twice although the page says '$rule'")
    }

    /** A name that is no pattern may be refused with a reason; [send] tells an answer that says the site broke. */
    private suspend fun bracket() {
        if (maker.send("a name with a bracket nobody closed", maker.taken, name = {
                RecordText.bracket(
                    maker.code(),
                    maker.taken == RecordMaker.Style.WORD,
                )
            }) !=
            null
        ) {
            findings.judged++
        }
    }

    /**
     * Two records of one name where the page says nothing about it: the site keeps both or refuses the second. One that
     * takes the second and shows one of them has lost the other without a word.
     */
    private suspend fun again() {
        val name = maker.usual("eyni")
        val first = maker.send("a new record", maker.taken, name = { name })?.takeIf { maker.kept(it) && it.listed != null } ?: return
        if (pages.rowsOf(first) != 1) return
        val second = maker.send("the same name twice", maker.taken, name = { name }) ?: return
        findings.judged++
        val result = second.result
        if (result.ruled) refusesSameName = pages.rowsOf(first) == 1
        if (!result.taken || second.isAgain(first)) return
        repeat(KEPT_TRIES) { attempt ->
            if (attempt > 0) delay(KEPT_GAP)
            if (pages.rowsOf(first) != 1) return
        }
        findings.found(
            FailureReason.UNEXPECTED_RESULT,
            "a second record with the same name was taken (${result.describe()}), but the list shows one of the two",
        )
    }

    /** The very same was sent and the site leads to the page the list links [first] to: a second press of the button, nothing is lost. */
    private fun MadeRecord.isAgain(first: MadeRecord): Boolean =
        first.linked && first.own in listOf(landed, landed.substringBefore('?')) &&
            typed.map { it.field.selector to it.stood } == first.typed.map { it.field.selector to it.stood }

    private companion object {
        val OPENS = 200..299

        /** A page of a thing in a bin, or of one that says itself that it is gone, may rightly open. */
        val KEPT_ASIDE = Regex("delet|trash|restore|archiv|\\bbin\\b|silin|bərpa|удал|корзин|восстанов", RegexOption.IGNORE_CASE)
        const val LEAST_NAME = 30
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
        const val KEPT_TRIES = 3
        const val LIST_TRIES = 4
        val NOW = 300.milliseconds
        val KEPT_GAP = 2.seconds
        val LIST_GAP = 3.seconds
        val LOOK_AGAIN = 2.seconds

        /** "Close" and "Back" may keep a draft; these say that nothing is kept. */
        val DISCARDS = Regex("cancel|discard|ləğv|imtina|отмен|anulează|abbrechen|annuler|vazgeç|iptal|anuluj", RegexOption.IGNORE_CASE)
        val LEFT_WAIT = 1.seconds
        val AUTOSAVE_WAIT = 1500.milliseconds
        val SAVED_WAIT = 2.seconds
    }
}
