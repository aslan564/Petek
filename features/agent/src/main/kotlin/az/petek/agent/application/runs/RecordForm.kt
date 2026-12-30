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
        fields.filter {
            it.type == "text" && it != name && FormValues.kindOf(it) == "text" && !SHAPED.containsMatchIn(words(it)) &&
                // The search of a list of choices sends nothing itself, so nothing calls it by a name.
                (it.names.isNotBlank() || it.label.isNotBlank())
        }

    /** Another text a record is called by, beside its [name]: a release has a tag and a title. */
    val titles: List<FormField> = others.filter { CALLED.matches(it.label.trim(' ', '*', ':')) }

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
            val end = dates.singleOrNull { END.containsMatchIn(words(it)) && !START.containsMatchIn(words(it)) }
            if (start != null && end != null && start.type == end.type) start to end else null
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
                "^(?!.*\\b(user|login|host|domain|file|branch|bank|holder|company|street|city)\\b)(\\p{L}+ ){0,2}" +
                    "(name|title|subject|summary|headline)$|^(full|first|last|display)name$|" +
                    "^(ad|adı|adınız|başlıq|başlığı|mövzu|məhsulun adı|məhsul adı)$|^(имя|название|заголовок|тема|наименование)$|" +
                    "^(nume|titlu|denumire|titel|titre|nom|nombre|título|nome|nazwa|başlık|konu)$",
                RegexOption.IGNORE_CASE,
            )

        /** Texts of one kind only, which free words would break. */
        private val SHAPED =
            Regex(
                "slug|\\bcode\\b|\\bkey\\b|\\bsku\\b|barcode|colou?r|\\bzip\\b|post(al)? ?code|\\burl\\b|link|website|domain|\\bhost\\b|" +
                    "\\bip\\b|version|branch|\\bdate\\b|\\btime\\b|prefix|currency|country|locale|language|" +
                    "\\bkod\\b|rəng|poçt|tarix|vaxt|" +
                    "(?<!\\p{L})код(?!\\p{L})|цвет|индекс|дата|время|" +
                    "tags?\\b|labels?\\b",
                RegexOption.IGNORE_CASE,
            )

        /** What a rule is known by, where the form asks for nothing else that names it. */
        private val RULE = Regex("pattern|\\btags?\\b|\\bbranch|\\bcode\\b|şablon|шаблон", RegexOption.IGNORE_CASE)

        /** Choices a site hides, moves or hands on a record by. */
        private val DECIDING =
            Regex(
                "status|state|stage|visib|privacy|access|publish|archiv|active|role|permission|assign|owner|parent|template|" +
                    "currency|country|" +
                    "vəziyyət|görün|icazə|məsul|valyuta|ölkə|статус|состояни|видим|доступ|ответствен|валют|стран",
                RegexOption.IGNORE_CASE,
            )
        private val START =
            Regex(
                "\\b(start|starts|begin|begins|from|check-?in|departure)\\b|start_|_start|_from|" +
                    "başla|(?<!\\p{L})(начал|с даты)",
                RegexOption.IGNORE_CASE,
            )
        private val END =
            Regex(
                "\\b(end|ends|finish|until|till|due|deadline|check-?out|return)\\b|end_|_end|due_|_until|bitmə|bitiş|son tarix|" +
                    "(?<!\\p{L})(оконч|конец|срок)",
                RegexOption.IGNORE_CASE,
            )

        /** An address that makes a new thing: `/things/new`, `/wiki?action=_new`. */
        private val FOR_NEW = Regex("[/=][_-]?(new|create|add)(?=$|[/?&#])", RegexOption.IGNORE_CASE)
        private val GLUED = Regex("(?<=[a-z])(?=[A-Z])")

        /** What somebody else would feel, pay or be let in by: never a record to try things on. */
        private val NOT_FOR_TRIALS =
            Regex(
                "card ?(no|number|holder)|\\bcvv|\\bcvc|\\biban\\b|webhook|callback|\\bapi[ _-]?key|\\btoken\\b|permission|\\broles?\\b|" +
                    "kart nömrəsi|icazələr|номер карты|права доступа|вебхук",
                RegexOption.IGNORE_CASE,
            )
        private val NOT_OUR_PAGES =
            setOf(
                "users",
                "user",
                "members",
                "admins",
                "accounts",
                "roles",
                "permissions",
                "invitations",
                "invites",
                "invite",
                "webhooks",
                "hooks",
                "integrations",
                "payments",
                "payment",
                "pay",
                "checkout",
                "transfers",
                "billing",
                "tokens",
                "api-keys",
                "login",
                "signin",
                "register",
                "signup",
                "password",
                "unsubscribe",
                "messages",
                "emails",
            )
        private val NOT_OUR_BUTTONS =
            Regex(
                "delete|remove|destroy|\\bpay\\b|\\bbuy\\b|checkout|transfer|invite|\\bsend\\b|\\bsil\\b|" +
                    "ödə|köçür|dəvət|göndər|удалить|оплат|перевести|пригласить|отправить",
                RegexOption.IGNORE_CASE,
            )

        /**
         * The settings themselves are left alone. A part of them that keeps a list of rules (`/settings/tags`) has an empty form
         * for a new one, which is a record like any other.
         */
        private fun changesSettings(
            path: String,
            fields: List<FormField>,
        ): Boolean {
            val under = path.trimEnd('/').split('/').dropWhile { it != "settings" }
            val texts = fields.filter { it.type in setOf("text", "textarea", "email", "url") }
            return under.size == 1 || (under.isNotEmpty() && (texts.none { it.required } || texts.any { it.value.isNotBlank() }))
        }

        /** Why the form of [submit] on [page] is left alone, or null. */
        fun refusal(
            page: String,
            submit: String,
            fields: List<FormField>,
        ): String? {
            val path = page.substringBefore(RunTrace.PRESSED).substringBefore('?').lowercase()
            return when {
                fields.any { it.type == "password" } -> "its form asks for a password"

                fields.any { NOT_FOR_TRIALS.containsMatchIn(words(it)) } -> "its form asks for a card, a connection or permissions"

                path
                    .split(
                        '/',
                    ).any { it in NOT_OUR_PAGES } || changesSettings(path, fields) -> "its page is about people, access, money or messages"

                NOT_OUR_BUTTONS.containsMatchIn(submit) -> "its button does more than save a record"

                else -> null
            }
        }

        /**
         * Null for a form without a text that could name a record, or with somebody's text in that field already; on a page
         * that is for a new record the text is only a proposal, and typing over it changes nothing.
         */
        fun of(
            fields: List<FormField>,
            page: String,
        ): RecordForm? {
            val texts = fields.filter { it.type == "text" && FormValues.kindOf(it) == "text" }
            val lines = texts.filter { !SHAPED.containsMatchIn(words(it)) }
            val name =
                texts.firstOrNull { CALLED.matches(it.label.trim(' ', '*', ':')) }
                    ?: lines.firstOrNull { it.required }
                    ?: texts.firstOrNull { it.required && RULE.containsMatchIn(words(it)) }
                    ?: lines.firstOrNull { !it.optional }
                    ?: fields.firstOrNull { it.type == "textarea" }
                    ?: return null
            return RecordForm(
                fields,
                name,
            ).takeIf { name.value.isBlank() || FOR_NEW.containsMatchIn(page.substringBefore(RunTrace.PRESSED)) }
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
