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
import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.PageSnapshot
import kotlin.time.Duration.Companion.seconds

private const val INVALID_FIELD = "[aria-invalid=\"true\"]"

/** A message the page itself marks as good news, in whatever language it is. */
private const val PRAISE = ".success, .alert-success, .is-success, [class*=\"success-\"], [class*=\"-success\"], [class*=\"_success\"]"
private val SUCCESS = 200..299
internal const val REFUSED_FROM = 400
private const val MIN_TYPED = 3
private const val MAX_LINE = 80
internal val FORM_WAIT = 10.seconds

/** How sites in the languages under test turn a form down without a status that says so. */
private val REFUSAL_WORDS =
    Regex(
        "error|invalid|required|must |cannot|can't|can not|not valid|missing|failed|please (enter|fill|provide|type|select)|" +
            "xəta|səhv|düzgün deyil|yanlış|yazın|yazmalı|doldur|daxil edin|daxil olunmalı|vacib|mütləq|məcburi|boş ola|boş qal|" +
            "ошибк|неверн|некоррект|обязат|заполните|введите|укажите|не может быть|" + SiteWords.OTHER_REFUSALS,
        RegexOption.IGNORE_CASE,
    )
private val PENDING = Regex("pending|approv|confirm your|will be confirmed|təsdiq|gözləyir|ожида|подтвержд", RegexOption.IGNORE_CASE)

/** What a visitor types into or chooses from, as the accessibility tree calls it. */
private val FIELD_ROLES = setOf("textbox", "spinbutton", "combobox", "searchbox", "checkbox", "radio", "listbox")

/** Whether somebody is signed in: the page names them, or offers to sign out. */
internal suspend fun RunTrace.signedIn(): Boolean =
    isVisible(TargetFlows.USER_NAME) || visibleLines(runtime.session).any(SiteWords.SIGN_OUT::containsMatchIn)

/** Opens [page] and reads the fields of the form [submit] sends; null when the button does not show up. */
internal suspend fun RunTrace.formOn(
    page: String,
    submit: String,
): List<FormField>? {
    // The button that shows the form may be gone once the form was sent often enough: every bill is paid.
    if (RunTrace.PRESSED !in page) {
        open(page)
    } else if (!opens(page)) {
        return null
    }
    if (!waitFor(submit, FORM_WAIT)) return null
    return act("read the fields of the form") { runtime.session.formFields(submit) }
}

/** What the site did with the form: its answers to the page's own requests, the address, and the new texts. */
internal class FormResult(
    val writes: List<ObservedMutation>,
    val moved: Boolean,
    val address: String,
    val landed: String,
    /** New lines of the page without numbers and typed values; [typed] when a line showed a typed value. */
    val lines: Set<FormLine>,
    /** The page marks a field as wrong (`aria-invalid`). */
    val invalid: Boolean,
    /** A message marked as a success came up. */
    val praised: Boolean,
    /** The form led to an address with a question in it, as a form that only reads does. */
    val searched: Boolean,
    /** Every line of the page right before the form was sent and at the end, and those that came up meanwhile. */
    val before: List<String> = emptyList(),
    val after: List<String> = emptyList(),
    val shown: Set<String> = emptySet(),
    /** The form's own fields are gone and others stand there: the page went on to a next step. */
    val asksMore: Boolean = false,
) {
    /** What was sent is to be confirmed first, so nothing is taken yet. */
    val waits get() = lines.any { PENDING.containsMatchIn(it.text) }
    val refused get() = invalid || writes.any { it.status >= REFUSED_FROM } || lines.any { it.refuses }

    /** A refusal, or nothing at all: the browser itself or the page kept the form back. */
    val turnedDown get() = refused || (writes.isEmpty() && !moved && lines.isEmpty())
    val accepted get() = !refused && (writes.isNotEmpty() || showed)

    /** Nothing was sent, but the page shows it did something; a search in the address (`?q=`) did nothing but read. */
    private val showed get() = writes.isEmpty() && !searched && (moved || lines.isNotEmpty())

    /**
     * Accepted beyond doubt: a site that sends the browser back to the same page without a word of what was typed
     * may as well have refused in words nobody listed here.
     */
    val confirmed get() = accepted && (lines.any { it.typed } || (moved && writes.isNotEmpty()) || writes.any { it.status in SUCCESS })

    /** Nothing was sent, and the page says that it is done. */
    val done get() = showed && !refused && (praised || lines.any { SiteWords.DONE.containsMatchIn(it.text) })

    fun describe(): String =
        listOfNotNull(
            writes.joinToString { it.describe() }.ifEmpty { "nothing was sent" },
            "now on $landed".takeIf { moved },
            (lines.firstOrNull { it.refuses } ?: lines.firstOrNull { it.text.isNotEmpty() })?.let {
                "it says '${it.text.take(
                    MAX_LINE,
                )}'"
            },
        ).joinToString("; ")

    /** Whether this is what [filled], an accepted form, looks like too: neither said anything the other did not. */
    fun sameAs(filled: FormResult): Boolean {
        if (!accepted || address != filled.address || writes.map(::kindOf).toSet() != filled.writes.map(::kindOf).toSet()) return false
        // Both say that it is done in the same words; what else changed on the page need not be alike.
        if (lines.any { said -> SiteWords.DONE.containsMatchIn(said.text) && filled.lines.any { it.text == said.text } }) return true
        val own = lines.map { it.text }.toSet()
        val same = own.all { said -> filled.lines.any { it.text == said } }
        val complete = filled.lines.all { it.typed || it.text in own }
        // Both saved and went on to the same place: it may have drawn less of that place by now, but said nothing of its own.
        if (same && moved && filled.moved && writes.any { it.status in SUCCESS }) return true
        // A filled form that showed something, and an empty one that showed nothing, may be a refusal without a word.
        return same && complete && (moved || lines.isNotEmpty())
    }

    private fun kindOf(write: ObservedMutation) = "${write.method} ${write.origin} ${write.path.withoutNumbers()} ${write.status}"
}

internal data class FormLine(
    val text: String,
    val typed: Boolean,
) {
    val refuses get() = REFUSAL_WORDS.containsMatchIn(text)
}

/** Types [values] into [fields], presses [submit] and tells what the site did with it. */
internal suspend fun RunTrace.sendForm(
    submit: String,
    fields: List<FormField>,
    values: Map<String, String>,
): FormResult {
    FormValues.fill(this, fields, values)
    val filled = runtime.session.snapshot()
    val before = visibleLines(runtime.session)
    val praisedBefore = runtime.session.isSelectorVisible(PRAISE)
    val address = currentUrl()
    // Read once before the start, so answers to earlier requests are not taken for this one's.
    runtime.session.mutations(now())
    val since = now()
    // A button the page holds back until the form is right refuses it without a word.
    if (!isHeldBack(submit)) click(submit)
    val (writes, shown) = settle(runtime.session, since, before)
    // A number is told like every other one: "limit: 5001" and "limit: 1" say the same.
    val typed = values.values.filter { it.length >= MIN_TYPED && it.any(Char::isLetter) }.sortedByDescending { it.length }
    val lines =
        shown
            .map { line ->
                FormLine(typed.fold(line) { text, value -> text.replace(value, "") }.withoutNumbers(), typed.any { it in line })
            }.toSet()
    val landed = currentUrl()
    val now = runtime.session.snapshot()
    return FormResult(
        writes,
        landed != address,
        landed.substringBefore('?').withoutNumbers(),
        landed.substringBefore('?'),
        lines,
        runtime.session.isSelectorVisible(INVALID_FIELD),
        !praisedBefore && runtime.session.isSelectorVisible(PRAISE),
        landed != address && '?' in landed,
        linesOf(filled),
        linesOf(now),
        shown,
        asksMore(fieldNames(filled), fieldNames(now), fields),
    )
}

internal fun linesOf(page: PageSnapshot): List<String> =
    page.visibleText
        .lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() }

private fun fieldNames(page: PageSnapshot): Set<String> =
    page.elements
        .filter { it.role in FIELD_ROLES }
        .map { it.name }
        .toSet()

private fun asksMore(
    before: Set<String>,
    now: Set<String>,
    fields: List<FormField>,
): Boolean {
    val own = fields.flatMap { listOf(it.label, it.example) }.filter { it.isNotEmpty() && it in before }
    return own.isNotEmpty() && own.none { it in now } && (now - before).isNotEmpty()
}
