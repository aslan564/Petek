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
import az.petek.browser.domain.ObservedMutation
import az.petek.evidence.domain.StepStatus
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.time.Duration.Companion.seconds

/**
 * `empty_form`: a tester sends the form of the button `submit` on `page` with its text fields empty, then once more
 * filled in, and code compares what the site did (2026-12-29: a site that saved an order without a name). Fails with
 * `empty_form_accepted` when the site did the same both times: an accepted request to the same address, the same
 * address afterwards, and the same texts but for what was typed. Passes when the site refused, sent nothing or said
 * something else to the empty form. After that, up to three fields the page needs (`required`, a star, a name or a title) are left
 * empty one at a time, since a site may check the e-mail and forget the name. Without a filled form that was accepted there
 * is nothing to compare with, and the summary says so.
 *
 * An e-mail field is then sent with a text that is no address, everything else filled in; a site that takes it like the
 * real one fails with `wrong_email_accepted` (or is told beside the empty field that was taken first).
 *
 * A field that counts something (people, pieces, a price) is then sent with a number below zero and, when the page says how
 * many are left, with one more than that; taking either like the real one is `wrong_number_accepted`. A number of things
 * left that stays the same after the filled form took one is `left_unchanged`.
 *
 * A form that opens an account (a password and an address) gets a new address each time it is sent and is sent by a
 * signed-out browser; a repeated password that is another one must be refused (`password_mismatch_accepted`). More than a number
 * field says it takes, and more money than the balance the page shows, when that balance falls by what is sent, are
 * `wrong_number_accepted` too. A site without a server is judged by what it shows: the typed text in a new line.
 *
 * Last come values that are wrong on any site ([WrongValue]): a required name of spaces, letters for a telephone number or a
 * post code, one and a half things or years, an address that ends at its `@`.
 *
 * A form of one field that asks for a note, which stays there once it is saved, keeps that note: sending it empty clears it,
 * and that is not judged.
 *
 * Fields the page calls optional (and coupons or remarks beside other fields) are filled in both times; so is
 * everything that is not text. Both sends write to the site, so this never runs in a visitor run.
 */
internal class EmptyFormRunFunction(
    private val engine: RunEngine,
    private val accounts: AccountForms,
) : RunFunction {
    override val name: String = RunFunctions.EMPTY_FORM

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            val page =
                args["page"]?.trim()?.takeIf { it.startsWith("/") }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "empty_form needs a page argument starting with '/'")
            val submit =
                args["submit"]?.trim()?.ifEmpty { null }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "empty_form needs a submit argument, the form's button")

            val fields = formOn(page, submit) ?: return@execute notJudged("$submit was not shown on ${addressOf(page)}")
            // Whoever is signed in already opens no account of its own: a form that adds one, or a secret, is the site's.
            val signsUp = accounts.opens(this, page, fields)
            val asked = fields.filter { !it.optional }
            // A form of numbers alone (a limit, an amount) is empty without its numbers.
            val texts = asked.filter { it.type in TEXT_TYPES }.ifEmpty { asked.filter { it.type == "number" } }
            if (texts.isEmpty()) return@execute notJudged("the form of $submit on ${addressOf(page)} asks for no text")
            val text = "Pətək & ${step.templates.pass ?: step.scenarioStep}"
            val form = Form(page, submit, text, FormValues.of(fields, runtime.identity, now(), text, signsUp), signsUp)
            accounts.around(this, signsUp) { judge(form, fields, texts) }
        }

    /** The form under test; a form that [signsUp] is sent by a signed-out browser, each time for a new account. */
    private class Form(
        val page: String,
        val submit: String,
        val text: String,
        var values: Map<String, String>,
        val signsUp: Boolean,
    ) {
        var sent = 0

        /** Sends that something lying over the button did not let through. */
        var blocked = 0

        /** How many more forms were meant to be sent and were not, for any reason. */
        var unsent = 0
    }

    private suspend fun RunTrace.judge(
        form: Form,
        fields: List<FormField>,
        texts: List<FormField>,
    ): ActionOutcome {
        val page = form.page
        val submit = form.submit
        val empty = send(form, fields, texts.emptied())
        // One field left empty is told apart from all of them: a site may check the e-mail and forget the name.
        val passwords = fields.filter { it.type == "password" }
        val alone =
            (if (texts.size > 1) texts.filter { it.required }.take(MAX_ALONE).map { listOf(it) } else emptyList()) +
                (if (form.signsUp) listOf(passwords) else emptyList())
        val repeated = passwords.takeIf { form.signsUp && it.size == 2 }?.last()
        val mail = fields.firstOrNull { it.type == "email" || (it.type == "text" && SiteWords.ADDRESS.matches(it.label)) }
        val counted = FormValues.counted(fields)
        val limited = FormValues.limited(fields)
        if (empty.turnedDown && alone.isEmpty() && mail == null && counted == null && limited == null) {
            return succeeded("${addressOf(page)} did not accept its form without ${named(texts)} (${empty.describe()}).")
        }
        captureScreenshot()

        val filled =
            again(form)?.let { longEnough(form, fields, it) }
                ?: return notJudged("$submit was not shown on ${addressOf(page)} a second time")
        // Read before the page is opened again, and only where it matters: a form that is gone would be waited for.
        val note = if (empty.sameAs(filled)) keptNote(form, fields) else null
        // A site without a server answers in words alone: words that say it is done.
        val told = filled.done
        if (!filled.confirmed && !told) {
            RefusalWords.problem(filled, fields)?.let { return failed(FailureReason.UNEXPECTED_RESULT, "${addressOf(page)}: $it.") }
            return notJudged("the filled form was not clearly accepted either (${filled.describe()})")
        }
        if (note != null) {
            return notJudged("${named(listOf(note))} is a note that stays in its field, so it may be cleared (${empty.describe()})")
        }
        var taken: Pair<List<FormField>, FormResult>? = if (empty.sameAs(filled)) texts to empty else null
        for (field in if (taken == null) alone else emptyList()) {
            val without = more(form, field.emptied()) ?: continue
            if (without.sameAs(filled)) {
                captureScreenshot()
                taken = field to without
                break
            }
        }
        val withWrongMail = mail?.let { more(form, mapOf(it.selector to NO_ADDRESS)) }
        val wrongMail = withWrongMail?.takeIf { it.sameAs(filled) }
        val addressTaken =
            wrongMail?.let {
                captureScreenshot()
                "${addressOf(
                    page,
                )} accepted '$NO_ADDRESS' as an e-mail address in ${named(listOf(mail))} just like a real one (${it.describe()})."
            }
        val withMismatch = repeated?.let { more(form, mapOf(it.selector to "${form.values[it.selector]}-2")) }
        val mismatchTaken =
            withMismatch
                ?.takeIf { it.sameAs(filled) }
                ?.let {
                    captureScreenshot()
                    "${addressOf(page)} opened an account although ${named(listOf(repeated))} was another password (${it.describe()})."
                }
        val unsent = form.unsent
        val sent = form.sent
        // Read before anything else is taken: the last form sent was accepted or changed nothing.
        val numbers =
            counted?.let { numbers(form, filled, FormValues.quantity(fields)?.selector, it) }.orEmpty() +
                listOfNotNull(
                    limited?.let { overLimit(form, filled, it) },
                    FormValues.money(fields)?.let { overBalance(form, filled, it) },
                )
        val numbersTried = form.unsent == unsent && form.sent > sent
        val wrong =
            WrongValue
                .of(fields)
                .filterNot { wrongMail != null && it.field == mail }
                .filterNot { given -> taken?.first?.any { it == given.field } == true }
                .mapNotNull { wrongTaken(form, filled, it) }
        val others = numbers + wrong
        val also = listOfNotNull(addressTaken, mismatchTaken) + others.map { it.second }
        taken?.let { (without, result) ->
            return accepted(page, without, result, also.joinToString(" Also: ").ifEmpty { null })
        }
        addressTaken?.let { return failed(FailureReason.WRONG_EMAIL_ACCEPTED, also.joinToString(" Also: ")) }
        mismatchTaken?.let { return failed(FailureReason.PASSWORD_MISMATCH_ACCEPTED, also.joinToString(" Also: ")) }
        others.firstOrNull()?.let { (reason, _) -> return failed(reason, also.joinToString(" Also: ")) }
        val untried = if (form.blocked == 0) "" else " ${form.blocked} of these could not be sent: something lay over the button."
        val refused =
            (if (withWrongMail == null) "" else ", nor with '$NO_ADDRESS' as the e-mail address") +
                (if (withMismatch == null) "" else ", nor with another password in ${named(listOf(repeated))}") +
                (counted ?: limited)?.takeIf { numbersTried }?.let { ", nor with a wrong number in ${named(listOf(it))}" }.orEmpty()
        return succeeded(
            "${addressOf(page)} did not take its form without ${named(texts)} like the filled one$refused (${empty.describe()}).$untried",
        )
    }

    /** What became of [filled], sent once more with a longer text when the site said that this one is too short. */
    private suspend fun RunTrace.longEnough(
        form: Form,
        fields: List<FormField>,
        filled: FormResult,
    ): FormResult {
        if (filled.confirmed) return filled
        val least = LeastLength.saidIn(filled.shown)?.takeIf { it > form.text.length } ?: return filled
        form.values = LeastLength.lengthened(fields, form.values, form.text, least)
        return again(form) ?: filled
    }

    /** The only field of [form] when it asks for a note and still holds what was sent: it changes a note, it adds none. */
    private suspend fun RunTrace.keptNote(
        form: Form,
        fields: List<FormField>,
    ): FormField? {
        val field = fields.singleOrNull()?.takeIf { !it.required && SiteWords.NOTE.containsMatchIn(it.label) } ?: return null
        if (!isVisible(form.submit)) return null
        val now = act("read what the note's field holds") { runtime.session.formFields(form.submit) }.orEmpty()
        return field.takeIf { now.any { it.selector == field.selector && it.value == form.values[field.selector] } }
    }

    private suspend fun RunTrace.wrongTaken(
        form: Form,
        filled: FormResult,
        wrong: WrongValue,
    ): Pair<FailureReason, String>? {
        val result = more(form, mapOf(wrong.field.selector to wrong.value))?.takeIf { it.sameAs(filled) } ?: return null
        captureScreenshot()
        return wrong.reason to
            "${addressOf(form.page)} accepted ${wrong.said} ('${wrong.value}') in ${named(listOf(wrong.field))} " +
            "just like a real value (${result.describe()})."
    }

    /** What is wrong with the numbers the site takes for [counted], and with what it says is left. */
    private suspend fun RunTrace.numbers(
        form: Form,
        filled: FormResult,
        quantity: String?,
        counted: FormField,
    ): List<Pair<FailureReason, String>> {
        val found = mutableListOf<Pair<FailureReason, String>>()
        val name = named(listOf(counted))
        val page = form.page
        more(form, mapOf(counted.selector to BELOW_ZERO))?.takeIf { it.sameAs(filled) }?.let {
            captureScreenshot()
            found +=
                FailureReason.WRONG_NUMBER_ACCEPTED to
                "${addressOf(page)} accepted $BELOW_ZERO in $name just like a real number (${it.describe()})."
        }
        if (quantity == null) return found
        val before = left(form) ?: return found
        val one = more(form)
        val after = left(form)
        if (one != null && one.sameAs(filled) && !one.waits && after == before) {
            captureScreenshot()
            found += FailureReason.LEFT_UNCHANGED to
                "${addressOf(page)} still says '${before.words}' after its form took ${form.values[quantity] ?: "one"} (${one.describe()})."
        }
        val most = (after ?: before).number
        val over = more(form, mapOf(quantity to "${most + 1}"))
        if (over != null && over.sameAs(filled)) {
            captureScreenshot()
            found += FailureReason.WRONG_NUMBER_ACCEPTED to
                "${addressOf(page)} accepted ${most + 1} in $name although it said '${(after ?: before).words}' (${over.describe()})."
        }
        return found
    }

    /** One more than [field] itself says it takes; a browser holds such a form back only when it is a real `<form>`. */
    private suspend fun RunTrace.overLimit(
        form: Form,
        filled: FormResult,
        field: FormField,
    ): Pair<FailureReason, String>? {
        val over = (field.max.toBigDecimalOrNull() ?: return null).add(BigDecimal.ONE).toPlainString()
        val result = more(form, mapOf(field.selector to over))?.takeIf { it.sameAs(filled) } ?: return null
        captureScreenshot()
        return FailureReason.WRONG_NUMBER_ACCEPTED to
            "${addressOf(
                form.page,
            )} accepted $over in ${named(listOf(field))} although the field takes ${field.max} at most (${result.describe()})."
    }

    /** More money than the page says there is, on a page whose balance falls by what its form sends. */
    private suspend fun RunTrace.overBalance(
        form: Form,
        filled: FormResult,
        field: FormField,
    ): Pair<FailureReason, String>? {
        val before = balance(form) ?: return null
        if (more(form)?.sameAs(filled) != true) return null
        val after = balance(form)?.takeIf { it < before && it.signum() >= 0 } ?: return null
        val over = after.setScale(0, RoundingMode.DOWN).add(BigDecimal.ONE).toPlainString()
        val result = more(form, mapOf(field.selector to over))?.takeIf { it.sameAs(filled) } ?: return null
        captureScreenshot()
        return FailureReason.WRONG_NUMBER_ACCEPTED to
            "${addressOf(
                form.page,
            )} accepted $over in ${named(listOf(field))} although the balance was ${after.toPlainString()} (${result.describe()})."
    }

    /** The balance the page shows, when it shows one. */
    private suspend fun RunTrace.balance(form: Form): BigDecimal? {
        formOn(form.page, form.submit) ?: return null
        val text = visibleLines(runtime.session).joinToString("\n")
        val number =
            SiteWords.BALANCE
                .findAll(text)
                .map { it.groupValues[1] }
                .distinct()
                .singleOrNull() ?: return null
        val plain = number.filterNot { it.isWhitespace() }
        val cents =
            CENTS
                .find(plain)
                ?.groupValues
                ?.get(1)
                .orEmpty()
        return (
            plain.dropLast(cents.length + if (cents.isEmpty()) 0 else 1).filter(Char::isDigit) + "." +
                cents.ifEmpty {
                    "0"
                }
        ).toBigDecimalOrNull()
    }

    /** How many the page says are left, when it says so once. */
    private data class Left(
        val number: Long,
        val words: String,
    )

    private suspend fun RunTrace.left(form: Form): Left? {
        open(form.page)
        if (!waitFor(form.submit, FORM_WAIT)) return null
        return visibleLines(runtime.session)
            .mapNotNull { line -> SiteWords.LEFT.find(line) }
            .map { match ->
                Left(
                    match.groupValues
                        .drop(1)
                        .first { it.isNotEmpty() }
                        .toLong(),
                    match.value.trim(),
                )
            }.singleOrNull()
    }

    private fun RunTrace.accepted(
        page: String,
        without: List<FormField>,
        result: FormResult,
        also: String?,
    ) = failed(
        FailureReason.EMPTY_FORM_ACCEPTED,
        "${addressOf(page)} accepted its form without ${named(without)} just like the filled one (${result.describe()})." +
            also?.let { " Also: $it" }.orEmpty(),
    )

    private fun named(fields: List<FormField>): String = fields.joinToString { "'${it.label.ifEmpty { it.type }}'" }

    private fun List<FormField>.emptied(): Map<String, String> = associate { it.selector to "" }

    /** [again] for one check more: what lies over the button leaves out that check, not what was found before it. */
    private suspend fun RunTrace.more(
        form: Form,
        instead: Map<String, String> = emptyMap(),
    ): FormResult? =
        try {
            again(form, instead).also { if (it == null) form.unsent++ }
        } catch (e: ControlCoveredException) {
            note("send the form once more", StepStatus.SKIPPED, e.message)
            form.blocked++
            form.unsent++
            null
        }

    /** The filled form once more, with [instead] in place of some of its values. */
    private suspend fun RunTrace.again(
        form: Form,
        instead: Map<String, String> = emptyMap(),
    ): FormResult? {
        if (form.signsUp) act("forget the sign-in") { runtime.session.forgetSignIn() }
        val fields = formOn(form.page, form.submit) ?: return null
        return send(form, fields, instead)
    }

    private fun notJudged(why: String) = couldNotJudge("the empty form", "$why.")

    private suspend fun RunTrace.send(
        form: Form,
        fields: List<FormField>,
        instead: Map<String, String>,
    ): FormResult {
        val mark = now().wall.toEpochMilli().toString(MARK_RADIX) + form.sent++
        val account = if (form.signsUp) FormValues.newAccount(fields, runtime.identity, mark) else emptyMap()
        val values = form.values + account + instead
        return sendForm(form.submit, fields, values)
    }

    private companion object {
        /** What a tester types where an e-mail address belongs: no site can send anything to it. */
        const val NO_ADDRESS = "wrong-address"

        const val BELOW_ZERO = "-2"
        val CENTS = Regex("[.,](\\d{1,2})$")
        const val MARK_RADIX = 36
        val TEXT_TYPES = setOf("text", "textarea", "email", "tel", "url")
        const val MAX_ALONE = 3
    }
}
