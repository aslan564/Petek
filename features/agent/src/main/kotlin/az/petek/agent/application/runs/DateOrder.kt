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

import az.petek.browser.domain.ListFacts
import java.time.Instant

/**
 * Lists whose dates stand in an order nobody can have wanted: sorted by the letters of the date instead of by the day
 * (`30.08.2025, 28.09.2025, 01.10.2025`), or called the latest while the oldest is first.
 */
internal object DateOrder {
    private const val DAY = "\\d{1,2}[./-]\\d{1,2}[./-]\\d{4}"
    private val WRITTEN_DAY = Regex("(?<![\\d./-])\\d{2}[./-]\\d{2}[./-]\\d{4}(?![\\d./-])")
    private val ANY_DAY =
        Regex(
            "(?<![\\d./-])(?:$DAY|\\d{4}-\\d{2}-\\d{2}|\\d{1,2} \\p{L}{3,12}\\.? \\d{4}|\\p{L}{3,12}\\.? \\d{1,2},? \\d{4})(?![\\d./-])",
        )

    /** A list the page itself calls the latest things. "Son" stands for the last of a series as well, so only beside such a thing. */
    private val LATEST =
        Regex(
            "^(?:recent(?:ly)?|latest|newest|son(?=\\s)|ən (?:son|yeni)|последние|недавние|en (?:son|yeni)|ultimele)(?!\\p{L})[^.!?\\d]*$",
            RegexOption.IGNORE_CASE,
        )

    /** A day something ends by ("Son ödəniş tarixi"), not a list of the latest: the nearest one stands first there. */
    private val LAST_DAY =
        Regex("tarix|tarih|(?<!\\p{L})(?:gün|müddət|vaxt|müraciət|başvuru|срок|день|дата|date|day)", RegexOption.IGNORE_CASE)

    /** What people say to each other is read from the oldest down, and its latest part is shown so. */
    private val TALK =
        Regex(
            "messag|comment|chat|repl(?:y|ies)|conversation|mesaj|ismarış|şərh|söhbət|yazışma|rəy|сообщени|коммент|чат|ответ|" +
                "yorum|sohbet|comentari|discu[țt]i|review|отзыв|recenzi|değerlendirme",
            RegexOption.IGNORE_CASE,
        )

    /** In order of when somebody did something to a thing, not of the day the thing shows. */
    private val TOUCHED =
        Regex(
            "(?<!\\p{L})(?:add(?:ed|itions)|view|visited|opened|updat|chang|edit|eklen)|" +
                "əlavə|baxıl|yenilən|dəyiş|добавл|просмотр|обновл|измен|" +
                "görüntülen|güncellen|değiş|adăugat|vizualizat|actualizat|modific",
            RegexOption.IGNORE_CASE,
        )
    private const val MOST_WORDS = 4
    private const val HEADING_ABOVE = 6

    /** So many different days stand in the order of their letters by chance in one list of some hundreds. */
    private const val MIN_AS_TEXT = 6

    /** Rows in order of something else stand so by chance in one of a hundred lists. */
    private const val MIN_LATEST = 5
    private const val MOST_YEARS = 3
    private const val YEAR = 4
    private const val A_DAY = 86_400

    /**
     * What is wrong with the days of [list] on a page that shows [visibleText] under [headings], those of its parts; null when
     * nothing is, or it cannot be told.
     */
    fun problem(
        list: ListFacts,
        visibleText: String,
        headings: List<String>,
        now: Instant,
    ): String? {
        val rows = list.rows.filterNot { it.pinned || it.nested }
        if (list.grouped || rows.size < MIN_LATEST) return null
        return sortedAsText(rows.map { it.text }) ?: oldestFirst(rows.map { it.text }, visibleText, headings, now)
    }

    private fun sortedAsText(rows: List<String>): String? {
        val days = rows.map { WRITTEN_DAY.findAll(it).singleOrNull()?.value ?: return null }
        if (days.distinct().size < MIN_AS_TEXT) return null
        val readings = ListValues.dates(days).ifEmpty { return null }
        // Birthdays go through the year, whatever year they were in.
        val years = days.map { it.takeLast(YEAR).toInt() }
        if (years.max() - years.min() > MOST_YEARS) return null
        if (!inOrder(days) || readings.any(::inOrder)) return null
        val at = readings.first().let { real -> brokenAt(days, real) } ?: return null
        return "lists its dates by their first digits, not by the day: ${days[at]} stands before ${days[at + 1]}, " +
            "then ${days[at + 2]}"
    }

    /** Where three neighbours go one way and then the other in time. */
    private fun brokenAt(
        days: List<String>,
        real: List<Long>,
    ): Int? {
        val turns = (0..days.size - 3).filter { (real[it] < real[it + 1]) != (real[it + 1] < real[it + 2]) }
        return turns.firstOrNull { days[it] != days[it + 1] && days[it + 1] != days[it + 2] } ?: turns.firstOrNull()
    }

    private fun <T : Comparable<T>> inOrder(values: List<T>): Boolean {
        val steps = values.zipWithNext { one, next -> one.compareTo(next) }
        return steps.all { it <= 0 } || steps.all { it >= 0 }
    }

    private fun oldestFirst(
        rows: List<String>,
        visibleText: String,
        headings: List<String>,
        now: Instant,
    ): String? {
        val days = rows.map { ANY_DAY.findAll(it).singleOrNull()?.value ?: return null }
        val readings = ListValues.dates(days).ifEmpty { return null }
        val up = readings.all { real -> real.distinct().size >= MIN_LATEST && real.zipWithNext().all { (one, next) -> one <= next } }
        // What is still to come stands with the nearest first, whatever it is called.
        if (!up || readings.any { it.last() > now.epochSecond + A_DAY }) return null
        val lines = visibleText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val first = lines.indexOfFirst { days.first() in it }
        if (first < 0) return null
        // The nearest heading is the list's own: one further up heads something else.
        val heading = lines.subList(maxOf(0, first - HEADING_ABOVE), first).lastOrNull { it in headings } ?: return null
        val claims = LATEST.containsMatchIn(heading) && heading.split(' ').size in 2..MOST_WORDS
        if (!claims || listOf(LAST_DAY, TALK, TOUCHED).any { it.containsMatchIn(heading) }) return null
        // Said once for every entry it is the entry's own label.
        if (lines.count { it == heading } > 1 || ShownList.OTHER_ORDER.containsMatchIn(visibleText)) return null
        return "calls a list \"$heading\", but it starts with the oldest (${days.first()} before ${days.last()})"
    }
}
