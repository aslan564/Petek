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

/**
 * A counter that names one thing in the plural (`1 items`), on an English page. A whole line has to be the counter: a list
 * of nouns that are always counted, written small or as a title, with at most the words that stand around a counter. `1 items per page`,
 * `1 - 10 of 50`, `1.1 items`, a numbered step and a choice of a list's length are none; a page that does not say it is in
 * English is not judged. A missed counter is better than a wrong alarm.
 */
internal object CounterText {
    private const val NOUNS =
        "items|results|comments|messages|products|orders|reviews|users|members|files|documents|photos|images|records|entries|" +
            "tasks|tickets|notifications|customers|articles|replies|votes|followers|invoices|bookings|projects|events|jobs|pages|" +
            "minutes|hours|days|weeks|months|years|people|persons|" +
            "tags|commits|branches|issues|releases|labels|milestones|forks|stars|watchers|contributors|packages|repositories|" +
            "teams|organizations|groups|roles|rows|questions|dashboards|collections|cards|variants|categories|channels|" +
            "warehouses|accounts|contacts|companies|notes|attachments|links|tokens|fields|options|changes|additions|" +
            "deletions|contributions|views|downloads|subscribers|attendees|participants|guests|seats|rooms|nights|units|pieces|copies|points"
    private const val BEFORE = "(?:Showing|Found|Selected|Total:?|You have|There are) "
    private const val KIND = "(?:new|unread|open|closed|active|selected|matching|total|unique|available|pending|other|more|hidden|changed) "
    private const val AFTER =
        " (?:found|selected|total|available|left|remaining|ago|in (?:your|the) (?:cart|basket|list|inbox)|for [\"“'][^\"”']+[\"”'])"
    private val COUNTER = Regex("\\(?(?:$BEFORE)?1 (?:$KIND)?($NOUNS)(?:$AFTER)?\\)?[.!]?")
    private val NEXT_IN_ROW = Regex("(\\d+)[.)]? (\\p{L}+).*")

    /** `1 Tags` as a tab or a heading writes it; there it may be a numbered step too, so more lines after it are read. */
    private val TITLED = Regex("(?<=^\\(?1 )\\p{Lu}(?=\\p{Ll})")
    private const val STEPS = 4

    /** Lines that say the number under them is a list's length or part of a range. */
    private val LENGTH = Regex("per page|rows|page size|show(?:ing)?:?$|per row", RegexOption.IGNORE_CASE)

    /** What the page [visibleText] in [language] (its `lang`) counts wrongly; null when nothing is or it cannot be told. */
    fun problem(
        visibleText: String,
        language: String?,
    ): String? {
        if (language
                .orEmpty()
                .substringBefore('-')
                .substringBefore('_')
                .lowercase() != "en"
        ) {
            return null
        }
        // A page about grammar or about texts of programs shows such lines on purpose.
        if ("plural" in visibleText.lowercase()) return null
        val lines = visibleText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val wrong =
            lines.withIndex().firstOrNull { (at, line) ->
                val noun =
                    COUNTER.matchEntire(line.replace(TITLED) { it.value.lowercase() })?.groupValues?.get(1) ?: return@firstOrNull false
                !(at > 0 && LENGTH.containsMatchIn(lines[at - 1])) &&
                    !lines.drop(at + 1).take(if (TITLED in line) STEPS else 1).any { startsRow(noun, it) }
            }
        return wrong?.let { "counts one thing in the plural: \"${it.value}\"" }
    }

    /** Whether [next] goes on from `1 …`: the next step (`2 payment`) or the next choice of a length (`5 items`). */
    private fun startsRow(
        noun: String,
        next: String?,
    ): Boolean {
        val (number, word) = NEXT_IN_ROW.matchEntire(next.orEmpty())?.destructured ?: return false
        return word == noun || number == "2"
    }
}
