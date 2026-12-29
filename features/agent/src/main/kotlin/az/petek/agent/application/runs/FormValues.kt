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
import az.petek.core.time.HarnessTimestamp
import az.petek.identity.domain.Identity
import java.math.BigDecimal
import java.time.ZoneOffset

/** Harmless values for the fields of a form that code fills in (`empty_form`, `double_click`). */
internal object FormValues {
    private const val MONTH_CHARS = 7
    private val MAIL = Regex("e-?mail|e-?poçt|почт", RegexOption.IGNORE_CASE)
    private val PHONE = Regex("phone|mobile|telefon|mobil|телефон", RegexOption.IGNORE_CASE)

    /** How many of something are taken: people, places, pieces. */
    private val QUANTITY =
        Regex(
            "quantity|\\bqty\\b|how many|number of|people|persons|guests|seats|tickets|miqdar|\\bsay[ıi]?\\b|neçə|nəfər|ədəd|adam|количеств|сколько|человек",
            RegexOption.IGNORE_CASE,
        )
    private val COUNT =
        Regex(
            "quantity|amount|price|\\bage\\b|\\bsuma?\\b|miqdar|say[ıi]?\\b|məbləğ|qiymət|yaş|количеств|сумма|цена|возраст",
            RegexOption.IGNORE_CASE,
        )

    private val MONEY = Regex("amount|\\bsuma?\\b|məbləğ|сумма", RegexOption.IGNORE_CASE)
    private val ACCOUNT = Regex("user ?(name|id)|\\blogin\\b|nickname|istifadəçi|логин|пользовател", RegexOption.IGNORE_CASE)

    /** The first field that asks how much money goes out; a count of things is not one. */
    fun money(fields: List<FormField>): FormField? =
        fields.firstOrNull {
            (it.type == "number" || it.type == "text") && MONEY.containsMatchIn(it.label) &&
                !QUANTITY.containsMatchIn(it.label)
        }

    /** The first number field that says the most it takes. */
    fun limited(fields: List<FormField>): FormField? =
        fields.firstOrNull { (it.type == "number" || it.numeric) && it.max.toBigDecimalOrNull() != null }

    /** Whether the form opens an account: it asks for a password and for an address or a name to sign in with. */
    fun signsUp(fields: List<FormField>): Boolean = fields.any { it.type == "password" } && fields.any(::namesAccount)

    /**
     * A new address or user name for every field that names an account, so a site that takes each only once can be sent
     * its form again. [mark] is new each time. The address stays in the tester's own mail domain; the owner's account
     * ([Identity.ownAccount]) has no such domain, so its form gets one that nobody receives (`example.com`, RFC 2606).
     */
    fun newAccount(
        fields: List<FormField>,
        identity: Identity,
        mark: String,
    ): Map<String, String> {
        val address =
            if (identity.ownAccount) "petek-$mark@example.com" else identity.email.replaceFirst("@", "-$mark@")
        return fields.filter(::namesAccount).associate { it.selector to if (kindOf(it) == "email") address else "petek$mark" }
    }

    private fun namesAccount(field: FormField): Boolean =
        kindOf(field) == "email" || (field.type == "text" && ACCOUNT.containsMatchIn(field.label))

    /** The field that says how many are taken, when the form has exactly one of them. */
    fun quantity(fields: List<FormField>): FormField? =
        fields.singleOrNull { (it.type == "number" || it.type == "text") && QUANTITY.containsMatchIn(it.label) }

    /** A field whose number is never below zero: a quantity, a price, an age. */
    fun counted(fields: List<FormField>): FormField? =
        quantity(fields) ?: fields.firstOrNull { (it.type == "number" || it.type == "text") && COUNT.containsMatchIn(it.label) }

    /** Values by selector, [text] for every plain text; a field that cannot be filled safely (a slider, a file) is left as it is. */
    fun of(
        fields: List<FormField>,
        identity: Identity,
        now: HarnessTimestamp,
        text: String,
    ): Map<String, String> {
        val today = now.wall.atOffset(ZoneOffset.UTC).toLocalDate()
        return fields
            .mapNotNull { field ->
                val value =
                    when (kindOf(field)) {
                        "text", "textarea", "search" -> text
                        "email" -> identity.email
                        "tel" -> identity.phone
                        "url" -> "https://example.com"
                        "number" -> number(field)
                        "date" -> today.plusDays(1).toString()
                        "datetime-local" -> "${today.plusDays(1)}T10:00"
                        "time" -> "10:00"
                        "month" -> today.toString().take(MONTH_CHARS)
                        "password" -> identity.password.reveal()
                        "select" -> field.options.firstOrNull()
                        "checkbox", "radio" -> "on"
                        else -> null
                    }
                value?.let { field.selector to it }
            }.toMap()
    }

    /** What already stands there when that is a number the field takes, else the least it takes, 1 at the lowest. */
    private fun number(field: FormField): String {
        val min = field.min.toBigDecimalOrNull()
        val max = field.max.toBigDecimalOrNull()
        val now = field.value.toBigDecimalOrNull()
        val fits = now != null && now.signum() > 0 && (min == null || now >= min) && (max == null || now <= max)
        return when {
            fits || (field.numeric && now == null && field.value.any { it in '1'..'9' }) -> field.value
            min != null && min > BigDecimal.ONE -> field.min
            max != null && max < BigDecimal.ONE -> field.max
            else -> "1"
        }
    }

    /** Types [values] into [fields]; a field without a value is left as it is. */
    suspend fun fill(
        trace: RunTrace,
        fields: List<FormField>,
        values: Map<String, String>,
    ) {
        for (field in fields) {
            val value = values[field.selector] ?: continue
            when (field.type) {
                "select" -> trace.select(field.selector, value)
                "checkbox", "radio" -> if (trace.attribute(field.selector, "checked") == null) trace.click(field.selector)
                "password" -> trace.fillMasked(field.selector, value)
                else -> trace.fill(field.selector, value)
            }
        }
    }

    /** What a plain text field is for, by its label: an e-mail address typed as a name is refused by a working site. */
    fun kindOf(field: FormField): String =
        when {
            field.type != "text" -> field.type
            MAIL.containsMatchIn(field.label) -> "email"
            PHONE.containsMatchIn(field.label) -> "tel"
            field.numeric || COUNT.containsMatchIn(field.label) -> "number"
            else -> field.type
        }
}
