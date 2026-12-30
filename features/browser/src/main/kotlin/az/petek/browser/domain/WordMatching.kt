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

package az.petek.browser.domain

import java.text.Normalizer
import java.util.Locale

/**
 * Compares the words of buttons, links and addresses however they are written: `ÇIXIŞ`, `Çıxış`, `cixis` and `/%C3%A7ıxış` are
 * one word. Every rule that tells what a link does ([UnsafeLinks], [EndingWords]) reads through it.
 */
object WordMatching {
    /** Combining marks belong to their word (`İ` lower-cases to `i` + U+0307), so they never split one. */
    private val SEPARATORS = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val MARKS = Regex("\\p{M}+")

    private val ESCAPED = Regex("(?:%[0-9A-Fa-f]{2})+")

    /** [text] with the letters an address escapes (`/%D0%BD%D0%B0…`) as people read them; any other text stays as it is. */
    fun readable(text: String): String =
        if ('%' !in text) {
            text
        } else {
            ESCAPED.replace(text) { match ->
                val bytes =
                    match.value
                        .drop(1)
                        .split('%')
                        .map { it.toInt(16).toByte() }
                        .toByteArray()
                val letters = String(bytes, Charsets.UTF_8)
                if (letters.any(Char::isLetter) && '\uFFFD' !in letters) letters else match.value
            }
        }

    /** Every word of [text], lower-cased, in order (duplicates kept). */
    fun words(text: String): List<String> = readable(text).lowercase(Locale.ROOT).split(SEPARATORS).filter { it.isNotEmpty() }

    /** [word] lower-cased without diacritics, `ı` as `i` and `ə` as `e`: `Çıxış` -> `cixis`, `ƏLAVƏ` -> `elave`. */
    fun fold(word: String): String {
        val lower = word.lowercase(Locale.ROOT).replace('ı', 'i').replace('ə', 'e')
        return MARKS.replace(Normalizer.normalize(lower, Normalizer.Form.NFD), "")
    }

    /**
     * True when a word of [text] is one of [stems], or starts with a stem of at least [MIN_PREFIX_STEM] characters.
     * Short stems must match whole words, so `sil` (delete) does not match `silver` and `drop` not `dropdown`; so must
     * a longer one that ends in [WHOLE_WORD], as `bağla!` (close) is no `bağlantı` (a link).
     */
    fun containsStem(
        text: String,
        stems: Collection<String>,
    ): Boolean {
        val folded = stems.map(::fold)
        return words(text).map(::fold).any { word ->
            folded.any { stem ->
                word == stem.removeSuffix(WHOLE_WORD) || (stem.length >= MIN_PREFIX_STEM && word.startsWith(stem))
            }
        }
    }

    /** True when the words of [phrase] occur in [text] one right after the other (`log in`, `daxil ol`), folded. */
    fun containsPhrase(
        text: String,
        phrase: String,
    ): Boolean {
        val wanted = words(phrase).map(::fold)
        if (wanted.isEmpty()) return false
        return words(text).map(::fold).windowed(wanted.size).any { it == wanted }
    }

    const val MIN_PREFIX_STEM = 5

    /** Ends a stem that no longer word may begin with, whatever its length. */
    const val WHOLE_WORD = "!"
}
