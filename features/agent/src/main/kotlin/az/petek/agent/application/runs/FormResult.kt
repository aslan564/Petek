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
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.FormField
import az.petek.browser.domain.FormParts
import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.PageSnapshot
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

private const val INVALID_FIELD = "[aria-invalid=\"true\"]"

/** A message the page itself marks as good news, in whatever language it is. */
private const val PRAISE = ".success, .alert-success, .is-success, [class*=\"success-\"], [class*=\"-success\"], [class*=\"_success\"]"
private val SUCCESS = 200..299
internal const val REFUSED_FROM = 400
private const val BROKEN_FROM = 500
private val NO_RULE = setOf(401, 403, 408, 429)
private const val MIN_TYPED = 3

/** What a tester types into a part it only has to get past. */
private const val PART_TEXT = "Petek"
private const val MAX_LINE = 80
internal val FORM_WAIT = 10.seconds
private val EDITOR_LOADS = 1.seconds

/** What a visitor types into or chooses from, as the accessibility tree calls it. */
private val FIELD_ROLES = setOf("textbox", "spinbutton", "combobox", "searchbox", "checkbox", "radio", "listbox")

/** A name of blanks between quotes says as much as a name that was taken out of them. */
private val EMPTY_QUOTES = Regex("[\"'«“„]\\s*[\"'»”“]")

/** Whether somebody is signed in: the page names them, or offers to sign out. */
internal suspend fun RunTrace.signedIn(): Boolean =
    isVisible(TargetFlows.USER_NAME) || visibleLines(runtime.session).any(SiteWords.SIGN_OUT::containsMatchIn)

/** Opens [page] and reads the fields of the form [submit] sends; null when the button does not show up. */
internal suspend fun RunTrace.formOn(
    page: String,
    submit: String,
): List<FormField>? {
    // The button that shows the form may be gone once the form was sent often enough: every bill is paid.
    if (RunTrace.PRESSED !in page && RunTrace.PASSED !in page) {
        open(page)
    } else if (!opens(page)) {
        return null
    }
    if (!waitFor(submit, FORM_WAIT)) return null
    val fields = act("read the fields of the form") { runtime.session.formFields(submit) }
    if (fields?.any { it.type == "textarea" } != true) return fields
    // An editor that loads late takes the place of the plain field, which nobody can type in any more.
    delay(EDITOR_LOADS)
    return fields.filter { it.type != "textarea" || runtime.session.isSelectorVisible(it.selector) }
}

/** Why the open part of a form with [fields], which [button] sends, is not sent on ([FormParts.refusal]); null when it may be. */
internal suspend fun RunTrace.whyNotPassed(
    button: String,
    fields: List<FormField>,
): String? {
    val name = runtime.session.readText(button).orEmpty()
    return FormParts.refusal(ShownList.pathOf(currentUrl()), name, fields.map { "${it.label} ${it.names}" })
}

/** The last button of the page that [named] says is the one, as a selector. */
internal suspend fun RunTrace.buttonCalled(named: (String) -> Boolean): String? =
    runtime.session
        .snapshot()
        .elements
        .lastOrNull { it.role == "button" && named(it.name) }
        ?.let { "[data-petek-ref=\"${it.ref}\"]" }

/** The button that leads on from the open part of a form. */
internal suspend fun RunTrace.onward(): String? = buttonCalled { FormParts.leadsOn(it, within = true) }

/** Fills in the form of [button], one part of several, and sends it on; whether another part or page is shown now. */
internal suspend fun RunTrace.passForm(button: String): Boolean {
    if (!waitFor(button, FORM_WAIT)) return false
    val fields = act("read the fields of the form") { runtime.session.formFields(button) }.orEmpty()
    whyNotPassed(button, fields)?.let {
        throw RunFailure(FailureReason.MISSING_PREREQUISITE, "the form of ${describe(button)} is not passed: $it")
    }
    val result = sendForm(button, fields, FormValues.of(fields, runtime.identity, now(), PART_TEXT))
    return result.moved || (fields.isNotEmpty() && result.left)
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
    /** None of the form's fields is on the page any more. */
    val left: Boolean = false,
) {
    /** What was sent is to be confirmed first, so nothing is taken yet. */
    val waits get() = lines.any { SiteWords.PENDING.containsMatchIn(it.text) }
    val refused get() = invalid || writes.any { it.status >= REFUSED_FROM } || lines.any { it.refuses }

    /** The site took what was sent: every request it was asked by was answered well. */
    val taken get() = !refused && !waits && writes.isNotEmpty() && writes.all { it.status < REFUSED_FROM }

    /** Refused for what was sent, not for who sent it, how often, or because the site broke. */
    val ruled get() = refused && writes.none { it.status in NO_RULE || it.status >= BROKEN_FROM }

    /** A refusal, or nothing at all: the browser itself or the page kept the form back. */
    val turnedDown get() = refused || (writes.isEmpty() && !moved && lines.isEmpty())

    /** Not every request the form sent was refused, or none was seen: the words of the page alone may mislead. */
    val doubtful get() = writes.isEmpty() || writes.any { it.status < REFUSED_FROM }
    val accepted get() = !refused && (writes.isNotEmpty() || showed)

    /** Nothing was sent, but the page shows it did something; a search in the address (`?q=`) did nothing but read. */
    private val showed get() = writes.isEmpty() && !searched && (moved || lines.isNotEmpty())

    /**
     * Accepted beyond doubt: a site that sends the browser back to the same page without a word of what was typed
     * may as well have refused in words nobody listed here. A part of a longer form is taken when the next part is shown.
     */
    val confirmed
        get() =
            accepted &&
                (lines.any { it.typed } || (moved && writes.isNotEmpty()) || writes.any { it.status in SUCCESS } || (left && !searched))

    /** Nothing was sent, and the page says that it is done. */
    val done get() = showed && !refused && (praised || lines.any { SiteWords.DONE.containsMatchIn(it.text) })

    /** The line that tells most: a refusal, else what was said once the page was done working. */
    private val saying
        get() =
            lines.filter { it.text.isNotEmpty() }.let { said ->
                said.firstOrNull { it.refuses } ?: said.firstOrNull { !BUSY.containsMatchIn(it.text) } ?: said.firstOrNull()
            }

    fun describe(): String =
        listOfNotNull(
            writes.joinToString { it.describe() }.ifEmpty { "nothing was sent" },
            "now on $landed".takeIf { moved },
            saying?.let {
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
    val refuses get() = SiteWords.REFUSAL.containsMatchIn(text)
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
    val there = fields.filter { runtime.session.isSelectorVisible(it.selector) }
    val praisedBefore = runtime.session.isSelectorVisible(PRAISE)
    val address = currentUrl()
    // Read once before the start, so answers to earlier requests are not taken for this one's.
    runtime.session.mutations(now())
    val since = now()
    // A button the page holds back until the form is right refuses it without a word.
    if (!isHeldBack(submit)) clickUncovered(submit, values.keys)
    val (writes, shown) = settle(runtime.session, since, before)
    // A number is told like every other one: "limit: 5001" and "limit: 1" say the same.
    val typed = values.values.filter { it.length >= MIN_TYPED && it.any(Char::isLetter) }.sortedByDescending { it.length }
    val lines =
        shown
            .map { line ->
                val said = typed.fold(line) { text, value -> text.replace(value, "") }.replace(EMPTY_QUOTES, "\"\"")
                FormLine(said.withoutNumbers(), typed.any { it in line })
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
        there.isNotEmpty() && there.none { runtime.session.isSelectorVisible(it.selector) },
    )
}

/** Presses [submit]; the choices of one of the [typed] fields that stayed open over it are closed first, as somebody at the keyboard would. */
private suspend fun RunTrace.clickUncovered(
    submit: String,
    typed: Set<String>,
) {
    try {
        click(submit)
    } catch (e: BrowserActionException) {
        if (!RunTrace.isCovered(e)) throw e
        val last = typed.lastOrNull { runtime.session.isSelectorVisible(it) } ?: throw e
        press(last, "Escape")
        // A window that closed with it took the form along: there is nothing left to press.
        if (!runtime.session.isSelectorVisible(submit) || !runtime.session.isSelectorVisible(last)) throw e
        click(submit)
    }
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
