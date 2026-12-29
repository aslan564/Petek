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

import az.petek.browser.domain.LinkFact
import az.petek.core.model.PathSegments
import java.net.URI
import kotlin.math.abs

/**
 * The list a page shows, read from its links: the largest group of links to objects of one kind (`/requests/17`), in page
 * order. What the page itself says about it (how many there are, which comes first) is compared with it by code
 * (2026-12-29). A check speaks only when the page's words and its list can both be read without a guess.
 */
internal class ShownList private constructor(
    val entries: List<Entry>,
    private val kind: String,
) {
    data class Entry(
        val path: String,
        val title: String,
    )

    val addresses: Set<String> = entries.map { it.path }.toSet()

    /**
     * The number the page gives for this list when it is not the number of its entries; null when they agree or it says
     * none ([rowsAre] tells whether the page has that many rows, linked or not). Only a sentence that says nothing but the total and what is counted is read ("Total: 3 requests"): "2 open
     * requests" counts something else. A difference of more than [NEAR] is taken for a list that shows only a part.
     */
    suspend fun wrongCount(
        visibleText: String,
        headings: List<String>,
        rowsAre: suspend (Int) -> Boolean = { false },
    ): String? {
        val nouns = (headings.flatMap { it.words() } + kind.words()).filter { it.length >= STEM }.map { it.take(STEM) }.toSet()
        val said = visibleText.lines().flatMap { it.split(CLAUSE) }.mapNotNull { countIn(it.trim(), nouns) }
        val (clause, number) = said.distinctBy { it.second }.singleOrNull() ?: return null
        val shown = addresses.size
        if (number == shown || abs(number - shown) > NEAR || rowsAre(number)) return null
        return "says \"$clause\", but its list has $shown"
    }

    private fun countIn(
        clause: String,
        nouns: Set<String>,
    ): Pair<String, Int>? {
        val number = NUMBER.findAll(clause).singleOrNull()?.value ?: return null
        val words = clause.words()
        if (words.isEmpty() || !words.all { it in TOTAL || it in RESULTS || it.take(STEM) in nouns }) return null
        val names = words.any { it in RESULTS || it.take(STEM) in nouns }
        return if (names && words.any { it in TOTAL }) number.toIntOrNull()?.let { clause to it } else null
    }

    /** Whether the page says that the newest is first while its list, by its numbered addresses, starts with the oldest. */
    fun wrongOrder(visibleText: String): String? {
        val claim = visibleText.lines().firstNotNullOfOrNull { NEWEST_FIRST.find(it) }?.value ?: return null
        if (OTHER_ORDER.containsMatchIn(visibleText)) return null
        val ids = entries.distinctBy { it.path }.map { it.path.substringAfterLast('/').toLongOrNull() ?: return null }
        if (ids.size < MIN_ORDERED || ids.zipWithNext().any { (first, next) -> first >= next }) return null
        return "says \"$claim\", but its list starts with the oldest (${entries.first().path} before ${entries.last().path})"
    }

    /** Entries whose title is their own and long enough to be looked for on the page behind it: the first, middle and last. */
    fun telling(): List<Entry> {
        val own = entries.filter { it.title.length >= MIN_TITLE }.groupBy { it.title.plain() }
        val named = own.values.mapNotNull { same -> same.singleOrNull() }
        if (named.size < MIN_ENTRIES) return emptyList()
        return listOf(named.first(), named[named.size / 2], named.last()).distinct()
    }

    /**
     * What is wrong with the page behind [entry]: its main heading is the title of another entry and its own title is
     * nowhere on it. A page that shows neither is not judged.
     */
    fun wrongObject(
        entry: Entry,
        headings: List<String>,
        title: String,
        visibleText: String,
    ): String? {
        val own = entry.title.plain()
        if (own in title.plain() || own in visibleText.plain() || headings.any { own in it.plain() }) return null
        val heads = headings.map { it.plain() }
        val other = entries.firstOrNull { it.title.length >= MIN_TITLE && it.title.plain() in heads } ?: return null
        return "'${entry.title.take(MAX_TITLE)}' in its list opens '${other.title.take(MAX_TITLE)}' (${entry.path})"
    }

    companion object {
        private const val MIN_ENTRIES = 2
        private const val MIN_ORDERED = 3
        private const val MIN_TITLE = 4
        private const val MAX_TITLE = 60
        private const val STEM = 4
        private const val NEAR = 2
        private val CLAUSE = Regex("[,;()|·•]|\\. |\\.$| [-–—] ")
        private val NUMBER = Regex("(?<![\\d.,])\\d{1,6}(?![\\d.,%])")
        private val LETTERS = Regex("\\p{L}+")
        private val SPACES = Regex("\\s+")
        private val TOTAL = setOf("total", "found", "cəmi", "ümumi", "tapıldı", "tapılıb", "всего", "найдено")
        private val RESULTS = setOf("result", "results", "nəticə", "результат", "результата", "результатов")
        private val NEWEST_FIRST =
            Regex(
                "\\b(?:newest|latest|most recent) (?:first|on top|at the top)\\b|" +
                    "ən yeni(?:si|lər|ləri)? (?:yuxarıda|əvvəldə|əvvəl|birinci|üstdə|başda)|(?:сначала новые|новые (?:сверху|первыми))",
                RegexOption.IGNORE_CASE,
            )
        private val OTHER_ORDER = Regex("oldest|ən köhnə|\\bsort|sırala|сначала старые|сортир", RegexOption.IGNORE_CASE)

        /** The list [links] of the page at [here] make up; null when no two of them lead to objects of one kind of this site. */
        fun of(
            links: List<LinkFact>,
            here: String,
        ): ShownList? =
            links
                .filter { hostOf(it.url) == hostOf(here) || hostOf(here) == null }
                .mapNotNull { link ->
                    val path = pathOf(link.url)
                    // The object's own page, not something done to it (`/requests/17/edit`).
                    PathSegments.generalize(path, "*").takeIf { it.endsWith("/*") }?.let { it to Entry(path, link.text.trim()) }
                }.groupBy({ it.first }, { it.second })
                .maxByOrNull { (_, group) -> group.distinctBy { it.path }.size }
                ?.takeIf { (_, group) -> group.distinctBy { it.path }.size >= MIN_ENTRIES }
                ?.let { (kind, group) -> ShownList(group, kind) }

        private fun hostOf(url: String): String? = runCatching { URI(url.substringBefore('#').substringBefore('?')).authority }.getOrNull()

        fun pathOf(url: String): String =
            runCatching { URI(url.substringBefore('#').substringBefore('?')).rawPath }
                .getOrNull()
                .orEmpty()
                .trimEnd('/')
                .ifEmpty { "/" }

        private fun String.words(): List<String> = LETTERS.findAll(lowercase()).map { it.value }.toList()

        private fun String.plain(): String = lowercase().replace(SPACES, " ").trim()
    }
}
