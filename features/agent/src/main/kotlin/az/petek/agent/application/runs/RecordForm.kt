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

import az.petek.browser.domain.AboutOthers
import az.petek.browser.domain.FormField
import az.petek.browser.domain.RecordCandidate
import java.time.LocalDate

/**
 * What `record_checks` reads out of a form for a new record: the field that names the record, the texts beside it, a start
 * and an end, and why some forms are not its business at all.
 */
internal class RecordForm private constructor(
    val fields: List<FormField>,
    val name: FormField,
) {
    /** Longer texts of its own, a description: those hold several lines. */
    val texts: List<FormField> = fields.filter { it.type == "textarea" && it != name && FormValues.kindOf(it) == "textarea" }

    /** The other plain texts of one line; a code or an address of some kind is not one. */
    val others: List<FormField> =
        fields.filter { it.type == "text" && it != name && FormValues.kindOf(it) == "text" && !SHAPED.containsMatchIn(words(it)) }

    /** Texts of one line that take one shape only: left as they are unless the page asks for them. */
    val shaped: List<FormField> =
        fields.filter { it.type == "text" && it != name && FormValues.kindOf(it) == "text" && it !in others }

    val numbers: List<FormField> = fields.filter { it.type == "number" || FormValues.kindOf(it) == "number" }

    /** Lists whose choice does not decide where, or whether, a record is shown. */
    val choices: List<FormField> =
        fields.filter { it.type == "select" && !DECIDING.containsMatchIn(words(it)) && it.options.size > 1 }

    /** The one start and the one end the form asks for. */
    val period: Pair<FormField, FormField>? =
        run {
            val dates = fields.filter { it.type == "date" || it.type == "datetime-local" }
            val start = dates.singleOrNull { START.containsMatchIn(words(it)) && !END.containsMatchIn(words(it)) }
            val end =
                dates.singleOrNull { field ->
                    val said = words(field)
                    listOf(END, LIMIT).any { it.containsMatchIn(said) } && !START.containsMatchIn(said)
                }
            if (start != null && end != null && start.type == end.type && belongTogether(start, end)) start to end else null
        }

    /** A period that ends after it starts. */
    fun dates(today: LocalDate): Map<String, String> =
        period
            ?.let { (start, end) -> mapOf(start.selector to day(start, today.plusDays(2)), end.selector to day(end, today.plusDays(5))) }
            .orEmpty()

    /** A period that ends before it starts, both days still to come. */
    fun turned(today: LocalDate): Map<String, String>? =
        period?.let { (start, end) -> mapOf(start.selector to day(start, today.plusDays(5)), end.selector to day(end, today.plusDays(2))) }

    companion object {
        private val CALLED =
            Regex(
                "^((your|full|first|last|item|product|project|task|issue|event|display) ?)?(name|title|subject|summary|headline)$|" +
                    "^(ad|adı|adınız|başlıq|başlığı|mövzu|məhsulun adı|məhsul adı)$|^(имя|название|заголовок|тема|наименование)$|" +
                    "^(nume|titlu|denumire|titel|titre|nom|nombre|título|nome|nazwa|başlık|konu|(ürün|proje|görev) adı|isim)$",
                RegexOption.IGNORE_CASE,
            )

        /** "Voucher name", "Channel title": of any kind of thing, but not of a person, a file or a machine. */
        private val CALLED_OF_ITS_KIND =
            Regex(
                "^(?!(?:user|login|nick|account|sender|contact|owner|company|legal|billing|shipping|card|file|host|server|domain|" +
                    "branch|tag)(?!\\p{L}))\\p{L}+[ _-]?(?:name|title)$",
                RegexOption.IGNORE_CASE,
            )

        private val ABOUT_THE_CHANGE =
            Regex(
                "(about|of|for|describe) (this|the|your) (\\p{L}+ )?(change|update|edit|revision)|(commit|change|edit|update|revision) ?" +
                    "(note|message|summary|comment|reason)|dəyişiklik\\p{L}* (haqqında|barədə|səbəb)|(описание|причина|комментарий к) " +
                    "(правк|изменени)|değişiklik\\p{L}* (hakkında|açıklama|nedeni|notu)",
                RegexOption.IGNORE_CASE,
            )

        /** Whether [field] asks for words about one change of the record, not about the record itself. */
        fun isAboutTheChange(field: FormField): Boolean = ABOUT_THE_CHANGE.containsMatchIn(words(field))

        /** Texts of one kind only, which free words would break. */
        private val SHAPED =
            Regex(
                "slug|\\bcode\\b|\\bkey\\b|\\bsku\\b|barcode|colou?r|\\bzip\\b|post(al)? ?code|\\burl\\b|link|website|domain|\\bhost\\b|" +
                    "\\bip\\b|version|branch|\\bdate\\b|\\btime\\b|prefix|currency|country|locale|language|" +
                    "\\bkod\\b|rəng|poçt|tarix|vaxt|" +
                    "(?<!\\p{L})код(?!\\p{L})|renk|posta|(?<!\\p{L})saat(?!\\p{L})|bağlantı|цвет|индекс|дата|время|" +
                    "tags?\\b|labels?\\b",
                RegexOption.IGNORE_CASE,
            )

        /** Choices a site hides, moves or hands on a record by. */
        private val DECIDING =
            Regex(
                "status|state|stage|visib|privacy|access|publish|archiv|active|role|permission|assign|owner|parent|template|" +
                    "currency|country|" +
                    "vəziyyət|görün|icazə|məsul|valyuta|ölkə|статус|состояни|видим|доступ|ответствен|валют|стран|" +
                    "(?<!\\p{L})durum|görünürlük|(?<!\\p{L})izin|sorumlu|para birimi|ülke",
                RegexOption.IGNORE_CASE,
            )
        private val START =
            Regex(
                "\\b(start|starts|begin|begins|from|check-?in|departure)\\b|start_|_start|_from|başla(?!ık)|(?<!\\p{L})(?:начал|с даты)",
                RegexOption.IGNORE_CASE,
            )
        private val END =
            Regex(
                "\\b(end|ends|finish|check-?out|return)\\b|end_|_end|bitmə|bitiş|(?<!\\p{L})(?:оконч|конец)",
                RegexOption.IGNORE_CASE,
            )

        /** The last day for something, which is often another thing than what the start is about. */
        private val LIMIT =
            Regex(
                "\\b(until|till|due|deadline)\\b|due_|_until|son tarix|(?<!\\p{L})срок",
                RegexOption.IGNORE_CASE,
            )
        private val BARE_LIMIT = Regex("\\b(until|till)\\b", RegexOption.IGNORE_CASE)
        private val DATE_WORDS =
            setOf("date", "day", "time", "datetime", "the", "and", "for", "son", "tarix", "tarixi", "gün", "günü", "vaxt", "vaxtı") +
                setOf("üçün", "дата", "день", "время", "для", "tarih", "tarihi", "için", "saat", "saati")
        private const val LEAST_WORD = 3
        private const val LEAST_STEM = 5
        private val OTHER_THAN_LETTERS = Regex("[^\\p{L}]+")

        /** An end is the end of what the start begins only when both name the same thing, or neither names any. */
        private fun belongTogether(
            start: FormField,
            end: FormField,
        ): Boolean {
            val begins = thingsOf(start)
            val limits = thingsOf(end)
            if (begins.isEmpty() && limits.isEmpty()) return listOf(END, BARE_LIMIT).any { it.containsMatchIn(words(end)) }
            return limits.isNotEmpty() && limits.all { isAmong(it, begins) } && begins.all { isAmong(it, limits) }
        }

        private fun isAmong(
            word: String,
            others: List<String>,
        ): Boolean = others.any { it == word || alike(it, word) || alike(word, it) }

        private fun alike(
            stem: String,
            word: String,
        ): Boolean = stem.length >= LEAST_STEM && word.startsWith(stem)

        private val SAYS_WHEN = listOf(START, END, LIMIT)

        /** The words of [field] that say of what it is the date; its name in the page's code only when its label tells nothing. */
        private fun thingsOf(field: FormField): List<String> {
            val said = field.label.takeIf { label -> SAYS_WHEN.any { it.containsMatchIn(label) } } ?: words(field)
            return OTHER_THAN_LETTERS.split(said.lowercase()).filter { word ->
                word.length >= LEAST_WORD && word !in DATE_WORDS && SAYS_WHEN.none { it.containsMatchIn(word) }
            }
        }

        private val GLUED = Regex("(?<=[a-z])(?=[A-Z])")

        /** What somebody else would feel, pay or be let in by: never a record to try things on. */
        private val NOT_FOR_TRIALS =
            Regex(
                "card ?(no|number|holder)|\\bcvv|\\bcvc|\\biban\\b|webhook|callback|\\bapi[ _-]?key|\\btoken\\b|permission|\\broles?\\b|" +
                    "kart nömrəsi|icazələr|номер карты|права доступа|вебхук|" +
                    "kart numarası|(?<!\\p{L})izinler",
                RegexOption.IGNORE_CASE,
            )

        /** Why the form of [submit], a button that says [button], on [page] is left alone, or null; [listed]: its list is known. */
        fun refusal(
            page: String,
            submit: String,
            fields: List<FormField>,
            button: String = "",
            listed: Boolean = false,
        ): String? {
            val path = page.substringBefore(RunTrace.PRESSED).substringBefore('?')
            val opener = page.substringAfter(RunTrace.PRESSED, "")
            val asked = fields.map { RecordCandidate.Asked("${it.label} ${it.names}", it.type) }
            return when {
                fields.any { it.type == "password" } -> "its form asks for a password"
                fields.any { NOT_FOR_TRIALS.containsMatchIn(words(it)) } -> "its form asks for a card, a connection or permissions"
                else -> AboutOthers.refusal(RecordCandidate(path, "", button, listOf(submit), opener, asked, listed))
            }
        }

        /** Null for a form without a text that could name a record, or with somebody's text in that field already. */
        fun of(fields: List<FormField>): RecordForm? {
            val lines = fields.filter { it.type == "text" && FormValues.kindOf(it) == "text" && !SHAPED.containsMatchIn(it.label) }
            val name =
                lines.firstOrNull { CALLED.matches(it.label.trim(' ', '*', ':')) }
                    ?: lines.firstOrNull { CALLED_OF_ITS_KIND.matches(it.label.trim(' ', '*', ':')) }
                    ?: lines.firstOrNull { it.required }
                    ?: lines.firstOrNull { !it.optional }
                    ?: fields.firstOrNull { it.type == "textarea" }
                    ?: return null
            return RecordForm(fields, name).takeIf { name.value.isBlank() }
        }

        private fun words(field: FormField): String = GLUED.replace("${field.label} ${field.names}", " ")

        private fun day(
            field: FormField,
            day: LocalDate,
        ): String = if (field.type == "date") "$day" else "${day}T10:00"
    }
}

/**
 * Whether the page says itself that [field] must be filled; [FormField.required] also holds for a field that is only called
 * a name.
 */
internal suspend fun RunTrace.mustBeFilled(field: FormField): Boolean =
    '*' in field.label || attribute(field.selector, "required") != null || attribute(field.selector, "aria-required") == "true"
