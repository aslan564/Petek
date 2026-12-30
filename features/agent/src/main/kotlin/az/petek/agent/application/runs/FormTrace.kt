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

import java.math.BigDecimal

/** A message that asks to look again, or a last look before anything is done: it settles nothing. */
private val UNSETTLED =
    Regex(
        "(?<!\\p{L})(?:check (?:the|your)|try again|review (?:the|your)|preview|yoxlayın|yenidən cəhd|nəzərdən keçir|" +
            "проверьте|попробуйте|kontrol edin|tekrar deneyin)",
        RegexOption.IGNORE_CASE,
    )

/** Where a page sends somebody it does not let on: whatever form stands there is not the next step. */
private val TURNED_AWAY =
    Regex("error|fail|denied|log-?in|sign-?in|(?:^|/)(?:auth|giris|daxil)(?:/|$)", RegexOption.IGNORE_CASE)
private val OTHER_THAN_LETTERS = Regex("[^\\p{L}]+")
private val NO_NUMBER = Regex("(?<!\\p{L})(?:nan|infinity|undefined)(?!\\p{L})")
private const val MIN_TYPED = 3
private const val ONLY_A_NUMBER = "#"

/** The words of a line without its numbers and the [typed] values, `#` for one of nothing else, null for an empty one. */
internal fun wordsOf(
    line: String,
    typed: Collection<String> = emptyList(),
): String? {
    val plain =
        typed
            .filter { it.length >= MIN_TYPED && it.any(Char::isLetter) }
            .sortedByDescending { it.length }
            .fold(line) { text, value -> text.replace(value, ONLY_A_NUMBER, ignoreCase = true) }
            .lowercase()
            .replace(NO_NUMBER, ONLY_A_NUMBER)
    return OTHER_THAN_LETTERS
        .replace(plain, " ")
        .trim()
        .ifEmpty { ONLY_A_NUMBER.takeIf { plain.any { it.isDigit() || it == '#' } } }
}

/**
 * What a form that was sent left on the page, for a site that takes it without a request or a word that it is done
 * (2026-12-30): the next step at another address, a result, a new row. Only what the page did not show before counts, with
 * numbers and typed values taken out, so what two sends of one form left can be compared.
 */
internal class FormTrace(
    val address: String?,
    val words: Set<String>,
    /** A new line says one of the values that were typed. */
    val echoes: Boolean,
    /** The address is that of a page with a form of its own. */
    val nextStep: Boolean = false,
) {
    val clear get() = address != null || words.isNotEmpty()

    fun without(noise: Set<String>) = FormTrace(address, words - noise, echoes && (words - noise).isNotEmpty(), nextStep)

    fun sameAs(other: FormTrace): Boolean = clear && address == other.address && words == other.words

    companion object {
        private val NONE = FormTrace(null, emptySet(), echoes = false)

        /** The trace of [result]; none when the site turned the form down, asks for another look or only read something. */
        fun of(
            result: FormResult,
            typed: Collection<String>,
        ): FormTrace {
            val nextStep = result.moved && result.asksMore && !TURNED_AWAY.containsMatchIn(pathOf(result.address))
            val down = result.invalid || result.writes.any { it.status >= REFUSED_FROM } || (!nextStep && result.lines.any { it.refuses })
            val settled = result.lines.none { UNSETTLED.containsMatchIn(it.text) } && (nextStep || !result.waits)
            if (down || !settled || result.searched || (result.writes.isNotEmpty() && !result.moved)) return NONE
            if (result.moved && TURNED_AWAY.containsMatchIn(pathOf(result.address))) return NONE
            val before =
                result.before
                    .mapNotNull { wordsOf(it, typed) }
                    .groupingBy { it }
                    .eachCount()
            val now =
                result.after
                    .mapNotNull { wordsOf(it, typed) }
                    .groupingBy { it }
                    .eachCount()
            // A message that is gone again is in no line of the page now.
            val flashed = result.shown.mapNotNull { wordsOf(it, typed) }.filter { it !in now && it !in before }
            val risen = now.filter { (words, times) -> times > (before[words] ?: 0) }.keys + flashed
            val echo = result.shown.any { line -> wordsOf(line, typed) in risen && typed.any { says(line, it) } }
            return FormTrace(result.address.takeIf { result.moved }, risen, echo, nextStep)
        }

        private fun pathOf(address: String) = address.substringAfter("://").substringAfter('/', "").let { "/$it" }

        private fun says(
            line: String,
            typed: String,
        ): Boolean {
            val number = typed.trim().toBigDecimalOrNull() ?: return typed.length >= MIN_TYPED && line.contains(typed, ignoreCase = true)
            return SiteNumbers.shows(line, setOf(number))
        }
    }
}

/** What a page showed before and after a trial, to tell a result from what always stood there, such as a rule that names the number. */
internal class ShownBefore(
    private val before: List<String>,
    private val after: List<String>,
    private val flashed: Set<String>,
) {
    enum class Found { NEW, OLD, NONE }

    private val stood = before.toSet()

    fun find(wanted: String): Found {
        val now = after.filter { shows(it, wanted) }
        val whole = after.joinToString("\n")
        return when {
            flashed.any { shows(it, wanted) } || now.any { it !in stood } -> Found.NEW

            now.size > before.count { shows(it, wanted) } -> Found.NEW

            now.isNotEmpty() -> Found.OLD

            // A text may stand in several lines.
            !shows(whole, wanted) -> Found.NONE

            shows(before.joinToString("\n"), wanted) -> Found.OLD

            else -> Found.NEW
        }
    }

    /** The one place where the number [wanted] came up: the words of its line, or of the line above a bare number. */
    fun placeOf(wanted: String): String? {
        if (numberIn(wanted) == null) return null
        return after.indices
            .filter { after[it] !in stood && shows(after[it], wanted) }
            .mapNotNull(::placeAt)
            .distinct()
            .singleOrNull()
    }

    /** The one number that came up at one of [places], with how it is written; null when there is none, or more. */
    fun numberAt(places: Set<String>): Pair<String, Set<BigDecimal>>? {
        val at = after.indices.filter { after[it] !in stood && placeAt(it) in places }.singleOrNull() ?: return null
        return SiteNumbers.of(after[at]).singleOrNull()?.let { after[at] to it }
    }

    private fun placeAt(at: Int): String? {
        val words = wordsOf(after[at]) ?: return null
        if (words != ONLY_A_NUMBER) return words
        return after
            .getOrNull(at - 1)
            ?.let { wordsOf(it) }
            ?.takeIf { it != ONLY_A_NUMBER }
            ?.let { "$it $ONLY_A_NUMBER" }
    }

    companion object {
        private val SPACES = Regex("\\s+")

        /** `$12.50`, `12,50 AZN`: a number and at most a currency. */
        private val BARE = Regex("[^\\p{L}\\d]*(?:\\p{Lu}{3})?[^\\p{L}]*\\d[^\\p{L}]*(?:\\p{Lu}{3})?[^\\p{L}\\d]*")

        /** The number [wanted] is, when it is nothing else. */
        fun numberIn(wanted: String): Set<BigDecimal>? = wanted.takeIf(BARE::matches)?.let { SiteNumbers.of(it).singleOrNull() }

        fun shows(
            text: String,
            wanted: String,
        ): Boolean {
            if (contains(text, wanted)) return true
            val number = SiteNumbers.of(wanted).singleOrNull() ?: return false
            return SiteNumbers.shows(text, number)
        }

        /** Whether [text] still shows what must be gone: a number in any writing, but never a part of another number. */
        fun stillShows(
            text: String,
            gone: String,
        ): Boolean = numberIn(gone)?.let { SiteNumbers.shows(text, it) } ?: contains(text, gone)

        private fun contains(
            text: String,
            wanted: String,
        ): Boolean = SPACES.replace(text, " ").contains(SPACES.replace(wanted, " ").trim(), ignoreCase = true)
    }
}
