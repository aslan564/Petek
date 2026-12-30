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

package az.petek.explorer.domain

import az.petek.browser.domain.WordMatching

/**
 * Word matching shared by the explorer's rules (link safety, form classification, instruction grounding).
 * Text is split into lower-case words of letters and digits (Azerbaijani letters included). Two words match when one
 * starts with the other and the shorter has at least [MIN_STEM] characters, so `ticket` matches `tickets` and `elan`
 * matches `elanlar` without a stemmer. Matching compares [fold]ed words, so `ÇIXIŞ`, `Çıxış` and `cixis` are one word
 * (upper-case Azerbaijani text lower-cases to dotted `i`, and URLs often carry the ASCII spelling).
 */
object Keywords {
    const val MIN_STEM = 3

    /** Words that carry no meaning for grounding, in English and Azerbaijani. */
    private val STOP_WORDS =
        setOf(
            "the",
            "and",
            "for",
            "with",
            "from",
            "this",
            "that",
            "into",
            "onto",
            "about",
            "all",
            "any",
            "are",
            "was",
            "please",
            "test",
            "tests",
            "testing",
            "page",
            "pages",
            "site",
            "check",
            "make",
            "sure",
            "should",
            "must",
            "və",
            "ilə",
            "üçün",
            "bu",
            "bir",
            "da",
            "də",
            "ki",
            "olan",
            "olsun",
            "səhifə",
            "səhifəsi",
            "yoxla",
        )

    /** The meaningful words of owner instructions: at least [MIN_STEM] characters, no stop words, distinct. */
    fun of(text: String?): Set<String> =
        if (text == null) emptySet() else words(text).filter { it.length >= MIN_STEM && it !in STOP_WORDS }.toCollection(LinkedHashSet())

    /** See [WordMatching.readable]. */
    fun readable(text: String): String = WordMatching.readable(text)

    /** See [WordMatching.words]. */
    fun words(text: String): List<String> = WordMatching.words(text)

    /** See [WordMatching.fold]. */
    fun fold(word: String): String = WordMatching.fold(word)

    /** See [WordMatching.containsStem]. */
    fun containsStem(
        text: String,
        stems: Collection<String>,
    ): Boolean = WordMatching.containsStem(text, stems)

    /** See [WordMatching.containsPhrase]. */
    fun containsPhrase(
        text: String,
        phrase: String,
    ): Boolean = WordMatching.containsPhrase(text, phrase)

    fun matches(
        a: String,
        b: String,
    ): Boolean {
        val first = fold(a)
        val second = fold(b)
        val shorter = if (first.length <= second.length) first else second
        val longer = if (first.length <= second.length) second else first
        return shorter.length >= MIN_STEM && longer.startsWith(shorter)
    }

    /** How many of [keywords] occur in [text] (each keyword counts once). */
    fun score(
        keywords: Set<String>,
        text: String,
    ): Int {
        if (keywords.isEmpty()) return 0
        val candidates = words(text)
        return keywords.count { keyword -> candidates.any { matches(keyword, it) } }
    }
}
