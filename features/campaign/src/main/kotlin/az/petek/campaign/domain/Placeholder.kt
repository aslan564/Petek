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

package az.petek.campaign.domain

/**
 * A `{name}` template placeholder, classified. Shared by [TemplateRenderer] (to resolve it) and [CampaignValidator]
 * (to reject names a campaign may not use before anything runs).
 */
sealed interface Placeholder {
    val name: String

    /**
     * `{last_id}`: id of the object of the step's own event, as supplied in [TemplateContext.lastId]: the event the step
     * waits for and, in its checks, the one it emits. Never "whatever happened last" (Faza 24.6); another step's object
     * is `{event.<name>.id}`.
     */
    data object LastId : Placeholder {
        override val name: String = LAST_ID
    }

    /**
     * `{pass}`: which execution of the steps a text belongs to, as `<run tag>-<n>` from [TemplateContext.pass], so a
     * text a step publishes differs in every execution and in every run: n is 1 in the first pass, the wave's number in
     * later waves and the next number in the account swap. Like [LastId] it follows the step's own event: in a step that
     * emits, the pass now running; in one that waits, the pass its event was published in (a setup event of the first
     * wave read in a later one); else the pass now running.
     */
    data object Pass : Placeholder {
        override val name: String = PASS
    }

    /** `{self.<field>}`: a field of the acting tester's identity, read from [TemplateContext.self]. */
    data class Self(
        val field: String,
    ) : Placeholder {
        override val name: String = "self.$field"
    }

    /** `{event.<event>.id}`: id of the object carried by the latest event named [event]. */
    data class EventId(
        val event: String,
    ) : Placeholder {
        override val name: String = "event.$event.id"
    }

    /**
     * `{tester.<role>.<n>.<field>}`: a field of the [index]-th tester (1-based, agent order) of [role], e.g.
     * `{tester.manager.1.email}` for the invitation a card must send (Faza 18). Testers never learn about each other
     * from their prompt; a card that needs another tester's name or e-mail names it this way, and the harness writes
     * the value in at the last moment without saying whose it is. Only [TESTER_FIELDS], never secrets.
     */
    data class Tester(
        val role: String,
        val index: Int,
        val field: String,
    ) : Placeholder {
        override val name: String = "tester.$role.$index.$field"

        /** The key of the tester in [TemplateContext.testers]: `<role>.<n>`. */
        val key: String get() = "$role.$index"
    }

    /**
     * `{date.today}`, `{date.plus_<n>}`, `{date.minus_<n>}`: the day the run started ([TemplateContext.today]) moved by
     * [offsetDays] (0 today, positive later, negative earlier), written as an ISO date (`2026-12-15`). A campaign that
     * needs "a week from now" says so instead of naming a calendar day that is in the past the next time it runs. The
     * day is fixed when the run starts, so a run that goes past midnight keeps one date.
     */
    data class Date(
        val offsetDays: Int,
    ) : Placeholder {
        override val name: String =
            when {
                offsetDays == 0 -> DATE_TODAY
                offsetDays > 0 -> "$DATE_PLUS$offsetDays"
                else -> "$DATE_MINUS${-offsetDays}"
            }
    }

    companion object {
        /** A placeholder is `{` + a name matching this pattern + `}`; any other brace text is literal. */
        val NAME_PATTERN: Regex = Regex("[a-z_][a-z0-9_.]*")

        /**
         * A name in two pairs of braces: the text itself in one pair, never a placeholder (`{{url}}` is `{url}`,
         * `{{{name}}}` is `{{name}}`). Braces around anything else are no escape and stay as written, so JSON
         * (`{"a":{"b":1}}`) and a quantifier need none. Group 1 is the text it stands for.
         */
        const val ESCAPED: String = """\{(\{\s*[A-Za-z_][A-Za-z0-9_.\-]*\s*\})\}"""
        private val ESCAPED_NAME = Regex(ESCAPED)

        /** [template] without its [ESCAPED] texts: what is left holds the real placeholders only. */
        fun withoutEscaped(template: String): String = if ("{{" in template) ESCAPED_NAME.replace(template, "") else template

        /**
         * [template] with each match of [placeholder] replaced by [value] of it and each [ESCAPED] text by what it stands
         * for, in one pass: a value put in is never read again.
         */
        inline fun render(
            template: String,
            placeholder: Regex,
            value: (MatchResult) -> String,
        ): String {
            val rendered = StringBuilder()
            var from = 0
            escapedOr(placeholder).findAll(template).forEach { match ->
                val escaped = match.groups[ESCAPED_GROUP]?.value
                rendered.append(template, from, match.range.first)
                rendered.append(escaped ?: value(requireNotNull(placeholder.matchAt(template, match.range.first))))
                from = match.range.last + 1
            }
            return rendered.append(template, from, template.length).toString()
        }

        /** `{[name]}` replaced by [value] before the text is rendered: its [ESCAPED] texts stay as written until then. */
        fun replaceAhead(
            template: String,
            name: String,
            value: String,
        ): String =
            if ("{$name}" !in template) {
                template
            } else {
                escapedOr(Regex(Regex.escape("{$name}"))).replace(template) { if (it.value == "{$name}") value else it.value }
            }

        /** [ESCAPED], whose text is group [ESCAPED_GROUP], or [placeholder]. */
        fun escapedOr(placeholder: Regex): Regex = Regex("$ESCAPED|(?:${placeholder.pattern})")

        const val ESCAPED_GROUP: Int = 1

        /**
         * `self` fields campaign files may use. The password is absent on purpose: secrets reach the page only when the
         * harness types them (AGENTS.md rule 10), never through rendered prompts, URLs or assertions.
         */
        val CAMPAIGN_SELF_FIELDS: Set<String> = linkedSetOf("email", "name", "agent_id", "department", "role", "phone")

        /**
         * `self` fields that tell one tester from every other (each tester's own e-mail, name, agent id and phone), so an
         * oracle path naming one finds that tester's objects only; a department or role is shared with colleagues.
         */
        val TESTER_SCOPED_SELF_FIELDS: Set<String> = linkedSetOf("email", "name", "agent_id", "phone")

        /**
         * `self` fields flows may use (see [Flow]): the campaign's, the display name split for sign-up forms that ask
         * for first and last name separately, and the password, which only the harness types (flows never reach the LLM).
         */
        val FLOW_SELF_FIELDS: Set<String> = CAMPAIGN_SELF_FIELDS + linkedSetOf("first_name", "last_name", "password")

        /** `{api}`: [TargetProfile.apiPrefix], replaced in campaign paths when the file is loaded (see [expandApiPrefix]). */
        const val API_PREFIX: String = "{api}"

        /** What a card may say about another tester: how to address them, nothing more. */
        val TESTER_FIELDS: Set<String> = linkedSetOf("name", "email")

        private const val LAST_ID = "last_id"
        private const val PASS = "pass"
        private const val TESTER_PREFIX = "tester."
        private const val SELF_PREFIX = "self."
        private const val EVENT_PREFIX = "event."
        private const val EVENT_SUFFIX = ".id"
        private const val DATE_TODAY = "date.today"
        private const val DATE_PLUS = "date.plus_"
        private const val DATE_MINUS = "date.minus_"

        /** The furthest a date may be from the run's day: a hundred years, written without a leading zero. */
        const val MAX_DATE_OFFSET_DAYS: Int = 36500

        private val DATE_OFFSET = Regex("[1-9][0-9]{0,4}")

        /** The days of `date.plus_<n>` / `date.minus_<n>` after [prefix]; null when [name] is not that form. */
        private fun dateOffset(
            name: String,
            prefix: String,
        ): Int? =
            name
                .takeIf { it.startsWith(prefix) }
                ?.removePrefix(prefix)
                ?.takeIf(DATE_OFFSET::matches)
                ?.toInt()
                ?.takeIf { it <= MAX_DATE_OFFSET_DAYS }

        /** Classifies a placeholder name (without braces); null when it is none of the supported forms. */
        fun parse(name: String): Placeholder? =
            when {
                name == LAST_ID -> {
                    LastId
                }

                name == PASS -> {
                    Pass
                }

                name == DATE_TODAY -> {
                    Date(0)
                }

                name.startsWith(DATE_PLUS) -> {
                    dateOffset(name, DATE_PLUS)?.let(::Date)
                }

                name.startsWith(DATE_MINUS) -> {
                    dateOffset(name, DATE_MINUS)?.let { Date(-it) }
                }

                name.startsWith(SELF_PREFIX) && name.length > SELF_PREFIX.length -> {
                    Self(name.removePrefix(SELF_PREFIX))
                }

                name.startsWith(TESTER_PREFIX) -> {
                    val parts = name.removePrefix(TESTER_PREFIX).split('.')
                    val index = parts.getOrNull(1)?.toIntOrNull()
                    if (parts.size == 3 && parts[0].isNotEmpty() && index != null && index >= 1 && parts[2].isNotEmpty()) {
                        Tester(parts[0], index, parts[2])
                    } else {
                        null
                    }
                }

                name.startsWith(EVENT_PREFIX) &&
                    name.endsWith(EVENT_SUFFIX) &&
                    name.length > EVENT_PREFIX.length + EVENT_SUFFIX.length -> {
                    EventId(name.substring(EVENT_PREFIX.length, name.length - EVENT_SUFFIX.length))
                }

                else -> {
                    null
                }
            }

        /** Human-readable list of the forms a campaign may use, for error messages. */
        val SUPPORTED_FORMS: String =
            (
                listOf("{$LAST_ID}", "{$PASS}") + CAMPAIGN_SELF_FIELDS.map { "{$SELF_PREFIX$it}" } + "{event.<event>.id}" +
                    "{tester.<role>.<n>.name|email}" + "{$DATE_TODAY}" + "{$DATE_PLUS<n>}" + "{$DATE_MINUS<n>}"
            ).joinToString(", ")
    }
}
