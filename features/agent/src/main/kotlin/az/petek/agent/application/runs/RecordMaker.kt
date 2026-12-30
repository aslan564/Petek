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
import java.math.BigDecimal
import java.time.ZoneOffset

/** Fills the form of [submit] on [page] in for new records of `record_checks`, each with a code of its own, and sends it. */
internal class RecordMaker(
    private val trace: RunTrace,
    private val page: String,
    private val submit: String,
    private val pages: RecordPages,
    private val findings: RecordFindings,
) {
    /** How a record is filled in: with all that breaks pages, or like anybody would. */
    enum class Style { AWKWARD, PLAIN, WORD }

    private val session get() = trace.runtime.session
    private val made = mutableMapOf<String, MadeRecord>()
    private val refusals = RecordRefusals(trace, ::stands) { words -> findings.found(FailureReason.UNEXPECTED_RESULT, words) }
    private val start = trace.now().wall
    private val today = start.atOffset(ZoneOffset.UTC).toLocalDate()
    private var codes = 0

    /** What the site took the first record's name as: every later name is of the same kind. */
    var taken = Style.AWKWARD
        private set

    /** How the site answered the last first record it did not take. */
    var answer: String? = null
        private set

    fun code(): String = RecordText.code(start.toEpochMilli() * CODES_APART + codes++)

    /** A name the site has no reason to refuse. */
    fun usual(word: String): RecordText = if (taken == Style.WORD) RecordText.word(code()) else RecordText.plain(code(), word)

    fun oneWord(length: Int): RecordText =
        if (taken ==
            Style.WORD
        ) {
            RecordText.word(code()).let { it.copy(whole = it.first.padEnd(length, 'w')) }
        } else {
            RecordText.oneWord(code(), length)
        }

    /** The first record: with an awkward name, or with a plain one when the site refuses that, or with one word at last. */
    suspend fun create(): MadeRecord? {
        for (style in Style.entries) {
            taken = style
            val made = send("a new record with ${NAMED.getValue(style)}", style) ?: continue
            answer = made.result.describe()
            if (made.result.writes.any { it.status >= SERVER_ERROR }) continue
            // A site may send its form where nobody sees it, or go on to a page whose own words read like a refusal.
            if (!made.result.turnedDown || pages.stands(made)) return made
        }
        return null
    }

    /**
     * Fills the form in for a new record and sends it, [name] and [instead] in place of what it would type. An answer that
     * says the site broke is asked for a second time and then is a problem of its own.
     */
    suspend fun send(
        what: String,
        style: Style = taken,
        name: ((RecordForm) -> RecordText)? = null,
        instead: (RecordForm) -> Map<String, String> = { emptyMap() },
    ): MadeRecord? {
        var last: MadeRecord? = null
        repeat(2) {
            val fields = trace.formOn(page, submit) ?: return last
            val form = RecordForm.of(fields, page) ?: return last
            last = fill(form, style, name, instead)
            refusals.of(last, form.fields)
            made.putIfAbsent(last.name.whole, last)
            if (last.result.writes.none { it.status >= SERVER_ERROR }) return last
        }
        last?.let {
            findings.found(FailureReason.UNHEALTHY_PAGE, "the site answered with an error to $what, twice (${it.result.describe()})")
        }
        return last
    }

    private suspend fun fill(
        form: RecordForm,
        style: Style = taken,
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
        val values = FormValues.of(needed, trace.runtime.identity, trace.now(), "${OwnTexts.MARK}-${code()}").toMutableMap()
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
        val filled =
            form.fields.filter { field ->
                // An editor drawn after the page hides the field it took over: nobody could type into that one.
                val shown = field.selector in values && (field.type in BOXES || trace.isVisible(field.selector))
                if (shown) FormValues.fill(trace, listOf(field), values)
                shown
            }
        val typed =
            filled.filter { it.type !in BOXES }.mapNotNull { field ->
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

    /** Of a name sent before only a second row says that the site took it again. */
    private suspend fun stands(record: MadeRecord): Boolean {
        val earlier = made.values.firstOrNull { it !== record && it.name.whole == record.name.whole } ?: return pages.stands(record)
        return (pages.rowsOf(earlier) ?: 0) > 1
    }

    /** Whether the site keeps [record], as its own code found on a page says. */
    suspend fun kept(record: MadeRecord): Boolean {
        val result = record.result
        val taken = !result.refused && !result.waits && result.writes.isNotEmpty()
        return if (taken) pages.find(record) else pages.stands(record) && pages.find(record)
    }

    private companion object {
        val NAMED =
            mapOf(Style.AWKWARD to "signs of all kinds", Style.PLAIN to "plain words", Style.WORD to "one plain word for a name")
        const val CODES_APART = 100L
        const val PLAIN_LENGTH = 30
        const val LINES_LENGTH = 100
        const val SERVER_ERROR = 500
        val NOTHING_TYPED = setOf(null, 0)
        val BOXES = setOf("checkbox", "radio", "file", "password")
    }
}
