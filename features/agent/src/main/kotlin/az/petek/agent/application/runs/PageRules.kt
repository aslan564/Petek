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

/** Rules about a record that a page states in its own words; what it only hints at, or says need not be, is none. */
internal object PageRules {
    /** The sentence that a name may be taken only once, or null. */
    fun unique(text: String): String? =
        sentences(text).firstOrNull { UNIQUE.containsMatchIn(it) && MUST.containsMatchIn(it) && !NEED_NOT.containsMatchIn(it) }

    /** The sentence that an end must come after its start, or null. */
    fun endAfterStart(text: String): String? =
        sentences(text).firstOrNull {
            END.containsMatchIn(it) && START.containsMatchIn(it) && AFTER.containsMatchIn(it) && MUST.containsMatchIn(it) &&
                !NEED_NOT.containsMatchIn(it)
        }

    private fun sentences(text: String): List<String> = SENTENCE_END.split(text).map { it.trim() }.filter { it.length in 1..LONGEST }

    private const val LONGEST = 200
    private val SENTENCE_END = Regex("(?<=[.!?;])\\s+|\\n")
    private val UNIQUE =
        Regex(
            "(name|title|(?<!\\p{L})(?:ad(?:ı|lar)?|isim(?:ler)?)(?!\\p{L})|başlı[qk]|имя|имена|названи)" +
                ".{0,40}((?<!\\p{L})unique(?!\\p{L})|unikal|təkrarlan|уникальн|повторя|benzersiz|tekrarlan)",
            RegexOption.IGNORE_CASE,
        )
    private val MUST =
        Regex(
            "(?<!\\p{L})(?:must|ha(?:s|ve) to|should|needs? to|cannot|can['’]?t|can not|may not)(?!\\p{L})|" +
                "olmalı|məcburi|mütləq|bilm[əe]z|(?<!\\p{L})долж|обязан|не мо(?:жет|гут)|нельзя|zorunlu|zorunda|" +
                "(?<!\\p{L})olamaz|tekrarlanamaz",
            RegexOption.IGNORE_CASE,
        )
    private val NEED_NOT =
        Regex(
            "(?:do|does|did)(?: not|n['’]t) (?:have|need)|need(?: not|n['’]t)|not (?:required|necessar|be unique)|no need|" +
                "(?:məcburi|vacib|şərt|lazım|mütləq|unikal) deyil|olmaya bilər|olmamalı|gərək deyil|" +
                "не обязат|необязат|не долж|не требу|не нужно|" +
                "(?:zorunda|zorunlu|şart|gerekli) değil|gerek(?:mez|miyor)|gerek yok|olmayabilir",
            RegexOption.IGNORE_CASE,
        )
    private val START = Regex("(?<!\\p{L})(?:start|begin|başla|начал)", RegexOption.IGNORE_CASE)
    private val END = Regex("(?<!\\p{L})(?:end|finish|bitm|bitiş|son(?:a|u)? tarix|оконч|конец|конца|заверш)", RegexOption.IGNORE_CASE)
    private val AFTER =
        Regex(
            "(?<!\\p{L})(?:after|later|before|earlier|sonra|əvvəl|tez|после|позже|раньше|ранее|önce|erken)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
}
