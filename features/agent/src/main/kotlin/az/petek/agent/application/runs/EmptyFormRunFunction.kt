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
import java.time.ZoneOffset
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
 * Fields the page calls optional (and coupons or remarks beside other fields) are filled in both times; so is
 * everything that is not text. Both sends write to the site, so this never runs in a visitor run.
 */
internal class EmptyFormRunFunction(
    private val engine: RunEngine,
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

            val fields = formOn(page, submit) ?: return@execute notJudged("$submit was not shown on $page")
            val texts = fields.filter { it.type in TEXT_TYPES && !it.optional }
            if (texts.isEmpty()) return@execute notJudged("the form of $submit on $page asks for no text")
            val values = values(fields, step)

            val empty = send(submit, fields, values, texts.toSet())
            // One field left empty is told apart from all of them: a site may check the e-mail and forget the name.
            val alone = if (texts.size > 1) texts.filter { it.required }.take(MAX_ALONE) else emptyList()
            val mail = fields.firstOrNull { it.type == "email" || (it.type == "text" && ADDRESS.matches(it.label)) }
            if (empty.turnedDown && alone.isEmpty() && mail == null) {
                return@execute succeeded("$page did not accept its form without ${named(texts)} (${empty.describe()}).")
            }
            captureScreenshot()

            val filled = again(page, submit, values, emptySet()) ?: return@execute notJudged("$submit was not shown on $page a second time")
            if (!filled.confirmed) {
                return@execute notJudged("the filled form was not clearly accepted either (${filled.describe()})")
            }
            var taken: Pair<List<FormField>, Result>? = if (empty.sameAs(filled)) texts to empty else null
            for (field in if (taken == null) alone else emptyList()) {
                val without = again(page, submit, values, setOf(field.selector)) ?: continue
                if (without.sameAs(filled)) {
                    captureScreenshot()
                    taken = listOf(field) to without
                    break
                }
            }
            val wrongMail =
                mail
                    ?.let { again(page, submit, values + (it.selector to NO_ADDRESS), emptySet()) }
                    ?.takeIf { it.sameAs(filled) }
            val addressTaken =
                wrongMail?.let {
                    captureScreenshot()
                    "$page accepted '$NO_ADDRESS' as an e-mail address in ${named(listOf(mail))} just like a real one (${it.describe()})."
                }
            taken?.let { (without, result) -> return@execute accepted(page, without, result, addressTaken) }
            addressTaken?.let { return@execute failed(FailureReason.WRONG_EMAIL_ACCEPTED, it) }
            val refused = if (mail == null) "" else ", nor with '$NO_ADDRESS' as the e-mail address"
            succeeded("$page did not take its form without ${named(texts)} like the filled one$refused (${empty.describe()}).")
        }

    private fun accepted(
        page: String,
        without: List<FormField>,
        result: Result,
        also: String?,
    ) = failed(
        FailureReason.EMPTY_FORM_ACCEPTED,
        "$page accepted its form without ${named(without)} just like the filled one (${result.describe()})." +
            also?.let { " Also: $it" }.orEmpty(),
    )

    private fun named(fields: List<FormField>): String = fields.joinToString { "'${it.label.ifEmpty { it.type }}'" }

    private suspend fun RunTrace.again(
        page: String,
        submit: String,
        values: Map<String, String>,
        emptied: Set<String>,
    ): Result? {
        val fields = formOn(page, submit) ?: return null
        return send(submit, fields, values, fields.filter { it.selector in emptied }.toSet())
    }

    private fun notJudged(why: String) = succeeded("could not judge the empty form: $why.")

    private suspend fun RunTrace.formOn(
        page: String,
        submit: String,
    ): List<FormField>? {
        open(page)
        if (!waitFor(submit, FORM_WAIT)) return null
        return act("read the fields of the form") { runtime.session.formFields(submit) }
    }

    /** What the site did with the form: its answers to the page's own requests, the address, and the new texts. */
    private class Result(
        val writes: List<ObservedMutation>,
        val moved: Boolean,
        val address: String,
        /** New lines of the page without numbers and typed values; [typed] when a line showed a typed value. */
        val lines: Set<Line>,
        /** The page marks a field as wrong (`aria-invalid`). */
        val invalid: Boolean,
    ) {
        val refused get() = invalid || writes.any { it.status >= REFUSED_FROM } || lines.any { it.refuses }

        /** A refusal, or nothing at all: the browser itself or the page kept the form back. */
        val turnedDown get() = refused || (writes.isEmpty() && !moved && lines.isEmpty())
        val accepted get() = writes.isNotEmpty() && !refused

        /**
         * Accepted beyond doubt: a site that sends the browser back to the same page without a word of what was typed
         * may as well have refused in words nobody listed here.
         */
        val confirmed get() = accepted && (moved || lines.any { it.typed } || writes.any { it.status in SUCCESS })

        fun describe(): String =
            listOfNotNull(
                writes.joinToString { it.describe() }.ifEmpty { "nothing was sent" },
                "now on $address".takeIf { moved },
                (lines.firstOrNull { it.refuses } ?: lines.firstOrNull { it.text.isNotEmpty() })?.let {
                    "it says '${it.text.take(
                        MAX_LINE,
                    )}'"
                },
            ).joinToString("; ")

        /** Whether this is what [filled], an accepted form, looks like too: neither said anything the other did not. */
        fun sameAs(filled: Result): Boolean {
            if (!accepted || address != filled.address || writes.map(::kindOf).toSet() != filled.writes.map(::kindOf).toSet()) return false
            val own = lines.map { it.text }.toSet()
            val same = own.all { said -> filled.lines.any { it.text == said } }
            val complete = filled.lines.all { it.typed || it.text in own }
            // A filled form that showed something, and an empty one that showed nothing, may be a refusal without a word.
            return same && complete && (moved || lines.isNotEmpty())
        }

        private fun kindOf(write: ObservedMutation) = "${write.method} ${write.origin} ${write.path.withoutNumbers()} ${write.status}"
    }

    private data class Line(
        val text: String,
        val typed: Boolean,
    ) {
        val refuses get() = REFUSAL.containsMatchIn(text)
    }

    private suspend fun RunTrace.send(
        submit: String,
        fields: List<FormField>,
        values: Map<String, String>,
        emptied: Set<FormField>,
    ): Result {
        for (field in fields) {
            val value = if (field in emptied) "" else values[field.selector] ?: continue
            when (field.type) {
                "select" -> select(field.selector, value)
                "checkbox", "radio" -> if (attribute(field.selector, "checked") == null) click(field.selector)
                "password" -> fillMasked(field.selector, value)
                else -> fill(field.selector, value)
            }
        }
        val before = visibleLines(runtime.session)
        val address = currentUrl()
        // Read once before the start, so answers to earlier requests are not taken for this one's.
        runtime.session.mutations(now())
        val since = now()
        click(submit)
        val (writes, shown) = settle(runtime.session, since, before)
        val typed = values.values.filter { it.length >= MIN_TYPED }.sortedByDescending { it.length }
        val lines =
            shown
                .map { line ->
                    Line(typed.fold(line) { text, value -> text.replace(value, "") }.withoutNumbers(), typed.any { it in line })
                }.toSet()
        val landed = currentUrl()
        return Result(
            writes,
            landed != address,
            landed.substringBefore('?').withoutNumbers(),
            lines,
            runtime.session.isSelectorVisible(INVALID_FIELD),
        )
    }

    /** Harmless values by selector; a field that cannot be filled safely is left as it is. */
    private fun RunTrace.values(
        fields: List<FormField>,
        step: StepContext,
    ): Map<String, String> {
        val today = now().wall.atOffset(ZoneOffset.UTC).toLocalDate()
        val mark = "Pətək ${step.templates.pass ?: step.scenarioStep}"
        return fields
            .mapNotNull { field ->
                val value =
                    when (kindOf(field)) {
                        "text", "textarea", "search" -> mark
                        "email" -> runtime.identity.email
                        "tel" -> runtime.identity.phone
                        "url" -> "https://example.com"
                        "number", "range" -> "1"
                        "date" -> today.plusDays(1).toString()
                        "datetime-local" -> "${today.plusDays(1)}T10:00"
                        "time" -> "10:00"
                        "month" -> today.toString().take(MONTH_CHARS)
                        "password" -> runtime.identity.password.reveal()
                        "select" -> field.options.firstOrNull()
                        "checkbox", "radio" -> "on"
                        else -> null
                    }
                value?.let { field.selector to it }
            }.toMap()
    }

    /** What a plain text field is for, by its label: an e-mail address typed as a name is refused by a working site. */
    private fun kindOf(field: FormField): String =
        when {
            field.type != "text" -> field.type
            MAIL.containsMatchIn(field.label) -> "email"
            PHONE.containsMatchIn(field.label) -> "tel"
            COUNT.containsMatchIn(field.label) -> "number"
            else -> field.type
        }

    private companion object {
        val MAIL = Regex("e-?mail|e-?poçt|почт", RegexOption.IGNORE_CASE)

        /** A label that asks for nothing but an address: "E-mail subject" takes any text. */
        val ADDRESS =
            Regex(
                "((your|work|contact|sizin) )?(e-?mail|e-?poçt|(электронная )?почта)( address| ünvanı(nız)?)?[\\s*:]*",
                RegexOption.IGNORE_CASE,
            )
        val PHONE = Regex("phone|mobile|telefon|mobil|телефон", RegexOption.IGNORE_CASE)
        val COUNT =
            Regex(
                "quantity|amount|price|\\bage\\b|miqdar|say[ıi]?\\b|məbləğ|qiymət|yaş|количеств|сумма|цена|возраст",
                RegexOption.IGNORE_CASE,
            )

        /** What a tester types where an e-mail address belongs: no site can send anything to it. */
        const val NO_ADDRESS = "wrong-address"
        const val INVALID_FIELD = "[aria-invalid=\"true\"]"
        val SUCCESS = 200..299

        /** How sites in the languages under test turn a form down without a status that says so. */
        val REFUSAL =
            Regex(
                "error|invalid|required|must |cannot|can't|can not|not valid|missing|failed|please (enter|fill|provide|type|select)|" +
                    "xəta|səhv|düzgün deyil|yanlış|yazın|yazmalı|doldur|daxil edin|daxil olunmalı|vacib|mütləq|məcburi|boş ola|boş qal|" +
                    "ошибк|неверн|некоррект|обязат|заполните|введите|укажите|не может быть",
                RegexOption.IGNORE_CASE,
            )
        val TEXT_TYPES = setOf("text", "textarea", "email", "tel", "url")
        val FORM_WAIT = 10.seconds
        const val MAX_ALONE = 3
        const val REFUSED_FROM = 400
        const val MIN_TYPED = 3
        const val MONTH_CHARS = 7
        const val MAX_LINE = 80
    }
}
