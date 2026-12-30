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

import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.FieldExample
import az.petek.browser.domain.FieldWords
import az.petek.browser.domain.FormField
import az.petek.core.time.HarnessTimestamp
import az.petek.identity.domain.Identity
import java.math.BigDecimal
import java.time.ZoneOffset

/** Harmless values for the fields of a form that code fills in (`empty_form`, `double_click`). */
internal object FormValues {
    /** How a scenario or a trial says that a box is not ticked. */
    private val OFF = setOf("unchecked", "off", "false", "no", "0", "")
    private const val MONTH_CHARS = 7

    /** One of [stems] at the start of a word, with whatever ending, or one of [anywhere], as in `unitPrice`. */
    private fun startsWith(
        stems: String,
        anywhere: String? = null,
    ) = Regex(listOfNotNull(anywhere, "(?<!\\p{L})(?:$stems)").joinToString("|"), RegexOption.IGNORE_CASE)

    /** One of [words], whole. */
    private fun whole(words: String) = "(?:$words)(?!\\p{L})"

    private val MAIL = Regex("e-?mail|e-?poçt|e-?posta|почт(?!ов\\p{L}* индекс)", RegexOption.IGNORE_CASE)
    private val PHONE = Regex("phone|телефон|(?<!\\p{L})(?:mobil|telefon)", RegexOption.IGNORE_CASE)

    /** Says by itself that a number is asked for. `say` is Azerbaijani, and only the last word of a label is it. */
    private val HOW_MANY =
        startsWith(
            "how many|number of|miqdar|miktar|neçə|ədəd|количеств|сколько|kişi say|" +
                whole("qty|kaç|adet|say[ıi]|sayısı") + "|say(?=[\\s*:]*$)",
            anywhere = "quantity",
        )

    /** What is counted: "Guests" asks how many, "Names of guests" does not. */
    private val COUNTED_THINGS = startsWith(whole("people|persons|guests|seats|tickets|nəfər|adam|человек"))
    private val COUNT =
        startsWith(
            "məbləğ|qiymət|gəlir|maaş|tutar|fiyat|gelir|ücret|сумм|цен[аы]|возраст|доход|зарплат|venit|salari|" +
                whole("age|suma?|yaş(?:ı|ın|ınız|ınızı)?"),
            anywhere = "amount|price|income|salary",
        )

    /** The field asks for words about the thing, not for the number itself. */
    private val IN_WORDS =
        startsWith(
            whole(
                "names?|title|subject|address|notes?|comments?|description|about|ad|adı|adları|soyad|soyadı|başlıq|başlık|ünvan|ünvanı|" +
                    "qeyd|təsvir|имя|имена|фио|название|адрес|описание|примечание|isim|adres|açıklama",
            ),
        )

    /** What somebody earns: a lender turns 1 down, so the field gets a usual salary. */
    private val INCOME = startsWith("gəlir|maaş|gelir|доход|зарплат|venit|salari", anywhere = "income|salary")
    private const val USUAL_INCOME = "3000"

    /** A number that says who somebody is: digits, as many as the field takes. */
    private val PERSONAL_NUMBER =
        startsWith(
            "national id|identity (?:number|card)|id number|personal (?:number|code)|social security|tax (?:id|number)|" +
                "şəxsiyyət|fin ?kod|vöen|снилс|паспорт|passport|kimlik (?:no|num)|vergi (?:no|num)|pasaport|" + whole("ssn|cnp|fin|инн"),
        )

    /** "Minutes", "Duration (hours)": the unit alone asks how many; "Opening hours" and "Minutes of the meeting" do not. */
    private val UNIT_OF_TIME =
        Regex(
            "(?:.*\\()?\\s*(?:(?:minute|hour|day|week|month|year)s|mins|dəqiqə|минут[аы]?|час(?:ы|ов)|дн(?:и|ей)|dakika)[\\s)*:]*",
            RegexOption.IGNORE_CASE,
        )

    /** A plain text field whose example shows a day. */
    private const val DAY = "day"
    private val ISO_DAY = Regex("\\d{4}-\\d\\d-\\d\\d(?:T\\d\\d:\\d\\d)?")
    private val DAYS = setOf("date", "datetime-local")

    /** The example is an e-mail address. */
    private val MAIL_EXAMPLE = Regex("[^\\s@]+@[^\\s@]+\\.\\p{L}+")
    private const val DIGITS = "1234567890"
    private const val USUAL_DIGITS = 10
    private const val MOST_DIGITS = 20
    private const val OPEN_DIGIT = "xX#_"
    private const val MIN_OPEN = 4
    private val OPEN_DIGITS = Regex("[+\\d() .\\-xX#_]{7,24}")
    private const val OTHER_SECRET = "Petek-secret-7"

    private const val USUAL_COLOUR = "#3366cc"
    private val COLOUR_CODE = Regex("#\\p{XDigit}{3,8}")
    private val COLOUR_LENGTHS = 4..9
    private val COLOUR = Regex("colou?r|rəng|цвет|renk", RegexOption.IGNORE_CASE)

    private val MONEY = startsWith("məbləğ|tutar|сумм|" + whole("sum[aă]?"), anywhere = "amount")
    private val ACCOUNT =
        Regex("user ?(name|id)|(?<!\\p{L})login(?!\\p{L})|nickname|istifadəçi|логин|пользовател|kullanıcı", RegexOption.IGNORE_CASE)

    private fun asksHowMany(words: String): Boolean =
        HOW_MANY.containsMatchIn(words) || (COUNTED_THINGS.containsMatchIn(words) && !IN_WORDS.containsMatchIn(words))

    private fun asksNumber(words: String): Boolean =
        asksHowMany(words) || UNIT_OF_TIME.matches(words) || (COUNT.containsMatchIn(words) && !IN_WORDS.containsMatchIn(words))

    /** The first field that asks how much money goes out; a count of things is not one. */
    fun money(fields: List<FormField>): FormField? =
        fields.firstOrNull {
            (it.type == "number" || it.type == "text") && MONEY.containsMatchIn(it.label) &&
                !asksHowMany(it.label)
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
        saidKindOf(field) == "email" ||
            (field.type == "text" && (ACCOUNT.containsMatchIn(field.label) || (saidKindOf(field) == "text" && says(field, ACCOUNT))))

    /** The field that says how many are taken, when the form has exactly one of them. */
    fun quantity(fields: List<FormField>): FormField? =
        fields.singleOrNull { (it.type == "number" || it.type == "text") && asksHowMany(it.label) }

    /** A field whose number is never below zero: a quantity, a price, an age. */
    fun counted(fields: List<FormField>): FormField? =
        quantity(fields) ?: fields.firstOrNull { (it.type == "number" || it.type == "text") && asksNumber(it.label) }

    /** A field that takes whole numbers alone: how many things or people, how many years. */
    fun whole(fields: List<FormField>): FormField? =
        quantity(fields) ?: fields.firstOrNull { (it.type == "number" || it.type == "text") && FieldWords.AGE.containsMatchIn(it.label) }

    /** Values by selector, [text] for every plain text; a field that cannot be filled safely (a slider, a file) is left as it is. */
    fun of(
        fields: List<FormField>,
        identity: Identity,
        now: HarnessTimestamp,
        text: String,
        signsUp: Boolean = signsUp(fields),
    ): Map<String, String> {
        val today = now.wall.atOffset(ZoneOffset.UTC).toLocalDate()
        // A stay ends after it began: every next day of the form is a later one.
        val days =
            fields
                .filter { (it.type in DAYS || kindOf(it) == DAY) && !says(it, FieldWords.BIRTH) }
                .withIndex()
                .associate { (at, field) -> field.selector to today.plusDays(at + 1L) }
        return fields
            .mapNotNull { field ->
                val value =
                    when (kindOf(field)) {
                        "text", "textarea", "search" -> text

                        "email" -> identity.email

                        "tel" -> phoneAs(field.example, identity.phone)

                        "url" -> "https://example.com"

                        "number" -> number(field)

                        "colour" -> field.value.trim().ifEmpty { USUAL_COLOUR }

                        "date" -> within(field, "${days[field.selector] ?: FieldWords.BIRTHDAY}")

                        "datetime-local" -> within(field, "${days[field.selector] ?: FieldWords.BIRTHDAY}T10:00")

                        "time" -> "10:00"

                        "month" -> today.toString().take(MONTH_CHARS)

                        "personal number" -> personalNumber(field)

                        DAY -> FieldExample.day(field.example, days[field.selector] ?: FieldWords.BIRTHDAY)

                        "code" -> code(field)

                        "post code" -> FieldWords.USUAL_POST_CODE

                        // A webhook's secret, a token: the tester's own password has no business there.
                        "password" -> if (signsUp) identity.password.reveal() else OTHER_SECRET

                        "select" -> field.options.firstOrNull()

                        "checkbox", "radio" -> "on"

                        else -> null
                    }
                value?.let { field.selector to it }
            }.toMap()
    }

    /** [phone], or in the form the page asks for when its example leaves the digits open (`07xx xxx xxx`): zeros, no real number. */
    private fun phoneAs(
        example: String,
        phone: String,
    ): String {
        val form = example.trim()
        if (!OPEN_DIGITS.matches(form) || form.count { it in OPEN_DIGIT } < MIN_OPEN) return phone
        val end = phone.filter(Char::isDigit).takeLast(2)
        var left = form.count { it in OPEN_DIGIT }
        return form.map { if (it in OPEN_DIGIT) end.getOrElse(end.length - left--) { '0' } else it }.joinToString("")
    }

    /** [day], or the first or last one the field takes when it lies outside; written alike, days compare as texts. */
    private fun within(
        field: FormField,
        day: String,
    ): String =
        when {
            field.max.isDayLike(day) && day > field.max -> field.max
            field.min.isDayLike(day) && day < field.min -> field.min
            else -> day
        }

    /** Whether the page's bound is written as [day] is; any other one the browser passes over, too. */
    private fun String.isDayLike(day: String): Boolean = ISO_DAY.matches(this) && length == day.length

    /**
     * The page's own example when it shows one, else as many digits as the field takes. The one place where an example is typed as
     * it stands: such a number carries a birthday and a check digit, and a working site refuses a made-up one.
     */
    private fun personalNumber(field: FormField): String {
        val example = field.example.filter { it.isDigit() }
        if (example.length in USUAL_DIGITS..MOST_DIGITS) return example
        val length = field.length.takeIf { it > 0 }?.coerceAtMost(MOST_DIGITS) ?: USUAL_DIGITS
        return DIGITS.repeat(length / DIGITS.length + 1).take(length)
    }

    /** What already stands there, or digits in the form of the example where the field takes such a number. */
    private fun code(field: FormField): String? {
        val made = FieldExample.code(field.example, named = says(field, FieldWords.CODE))
        val number = made?.toBigDecimalOrNull() ?: return made
        val fits =
            field.value.none { it in '1'..'9' } && field.max.toBigDecimalOrNull().let { it == null || number <= it } &&
                field.min.toBigDecimalOrNull().let { it == null || number >= it }
        return if (fits || !field.numeric) made else number(field)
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

            max == null && says(field, INCOME) -> USUAL_INCOME

            // A child of one opens no account: a grown person's age, where the field takes it.
            says(field, FieldWords.AGE) -> ageFor(field).takeIf { max == null || max >= it.toBigDecimal() } ?: "1"

            else -> "1"
        }
    }

    private fun ageFor(field: FormField): String = FieldWords.usualAge("${field.label} ${otherNames(field)}")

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
                "checkbox", "radio" -> tick(trace, field, on = value.trim().lowercase() !in OFF)
                "password" -> trace.fillMasked(field.selector, value)
                else -> trace.fill(field.selector, value)
            }
        }
    }

    /** Leaves the box [field] ticked or not; what is chosen among radio buttons can only be changed by another one. */
    private suspend fun tick(
        trace: RunTrace,
        field: FormField,
        on: Boolean,
    ) {
        if (!on && field.type == "radio") return
        if ((trace.attribute(field.selector, "checked") != null) == on) return
        try {
            trace.click(field.selector)
        } catch (e: BrowserActionException) {
            // A drawn box may lie over the real one; the keyboard reaches it all the same.
            if (!RunTrace.isCovered(e)) throw e
            trace.press(field.selector, "Space")
        }
    }

    /**
     * What a plain text field is for, by its label, or by its name and placeholder where the label says nothing of the kind:
     * an e-mail address typed as a name is refused by a working site.
     */
    fun kindOf(field: FormField): String =
        when {
            field.type != "text" -> field.type
            isColour(field) -> "colour"
            else -> kindBy(field.label) ?: kindBy(otherNames(field)) ?: kindOfExample(field) ?: saidKindOf(field)
        }

    /** As [kindOf], but an example proves nothing: a user name may look like an address and need not be one. */
    fun saidKindOf(field: FormField): String =
        when {
            field.type != "text" -> field.type
            isColour(field) -> "colour"
            else -> kindBy(field.label) ?: kindBy(otherNames(field)) ?: if (field.numeric) "number" else field.type
        }

    /** A colour written as a code (`#3366cc`): its placeholder says so, or its name does and it holds no more than that. */
    private fun isColour(field: FormField): Boolean =
        COLOUR_CODE.matches(field.example.trim()) || COLOUR_CODE.matches(field.value.trim()) ||
            (field.length in COLOUR_LENGTHS && COLOUR.containsMatchIn("${field.label} ${field.names}"))

    /** The names behind a field without a label of its own: its placeholder is then all the page says. */
    private fun otherNames(field: FormField): String = if (field.label.isEmpty() || field.label == field.example) field.names else ""

    /** What the example shows when no word on the field tells what it takes. */
    private fun kindOfExample(field: FormField): String? {
        val example = field.example.trim()
        return when {
            FieldExample.isTelephone(example) -> "tel"
            MAIL_EXAMPLE.matches(example) -> "email"
            FieldExample.day(example, FieldWords.BIRTHDAY) != null -> DAY
            FieldExample.code(example, named = says(field, FieldWords.CODE)) != null -> "code"
            FieldExample.isNumber(example) -> "number"
            else -> null
        }
    }

    private fun kindBy(words: String): String? =
        when {
            MAIL.containsMatchIn(words) -> "email"
            PHONE.containsMatchIn(words) -> "tel"
            PERSONAL_NUMBER.containsMatchIn(words) -> "personal number"
            FieldWords.POST_CODE.containsMatchIn(words) -> "post code"
            asksNumber(words) -> "number"
            else -> null
        }

    private fun says(
        field: FormField,
        words: Regex,
    ): Boolean = words.containsMatchIn(field.label) || words.containsMatchIn(otherNames(field))
}
