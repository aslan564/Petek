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

import az.petek.browser.domain.WordMatching

/** Rules about a record that a page states in its own words; what it only hints at, or says need not be, is none. */
internal object PageRules {
    /**
     * The sentence that a name may be taken only once, or null. The name must be what the rule is about; one with a word before or
     * after it ("project name") only when [label], what the form calls the field, has that word too.
     */
    fun unique(
        text: String,
        label: String = "",
    ): String? {
        val known = WordMatching.words(label).map(WordMatching::fold)
        return sentences(text).firstOrNull { sentence -> clauses(sentence).any { isUnique(it, known) } }
    }

    /** The sentence that an end must come after its start, or null. */
    fun endAfterStart(text: String): String? = sentences(text).firstOrNull { sentence -> clauses(sentence).any(::endsLast) }

    private fun sentences(text: String): List<String> = SENTENCE_END.split(text).map { it.trim() }.filter { it.length in 1..LONGEST }

    /** The parts of [sentence] that say something of their own; "the code and the name must be unique" is one about both. */
    private fun clauses(sentence: String): List<String> {
        val parts = mutableListOf<String>()
        for (part in CLAUSE_END.split(sentence)) {
            var from = 0
            for (and in AND.findAll(part)) {
                if (!RULES.containsMatchIn(folded(part.substring(from, and.range.first)))) continue
                parts += part.substring(from, and.range.first)
                from = and.range.last + 1
            }
            parts += part.substring(from)
        }
        return parts.map(::folded)
    }

    private fun folded(text: String): String = WordMatching.words(text).joinToString(" ", transform = WordMatching::fold)

    private fun isUnique(
        clause: String,
        label: List<String>,
    ): Boolean {
        if (CONDITION.containsMatchIn(clause)) return false
        val rule = UNIQUE.firstNotNullOfOrNull { it.matchEntire(clause) } ?: return false
        return rule.groupValues
            .drop(1)
            .flatMap { it.split(' ') }
            .all { it.isEmpty() || it in label }
    }

    /** Every word must be known: whatever else such a clause names may be what the rule is about. */
    private fun endsLast(clause: String): Boolean {
        val words = clause.split(' ')
        val rest = words.filterNot { word -> listOf(END, START, AFTER, BEFORE, NOT, MUST, BESIDE).any { it.matches(word) } }
        val ends = words.indices.filter { END.matches(words[it]) }
        val starts = words.indices.filter { START.matches(words[it]) }
        val after = words.any(AFTER::matches)
        val not = words.any(NOT::matches)
        if (rest.isNotEmpty() || ends.size != 1 || starts.size != 1 || after == words.any(BEFORE::matches)) return false
        if (NEED_NOT.containsMatchIn(clause) || words.none { MUST.matches(it) } || (MAY.containsMatchIn(clause) && !not)) return false
        // What stands first is what the rule is about: an end after its start, or a start before its end.
        return (after != not) == (ends.single() < starts.single())
    }

    private const val LONGEST = 200
    private val SENTENCE_END = Regex("(?<=[.!?;])\\s+|\\n")
    private val CLAUSE_END =
        Regex(
            "[,;:()]|\\s[-–—]\\s|(?<!\\p{L})(?:but|whereas|while|amma|lakin|ancaq|но|однако|ama|fakat|ancak)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    private val AND = Regex("(?<!\\p{L})(?:and|və|и|а|ve)(?!\\p{L})", RegexOption.IGNORE_CASE)

    /** What makes a rule of a part of a sentence; all below is compared [WordMatching.fold]ed. */
    private val RULES =
        Regex(
            "(?<!\\p{L})(?:must|has to|have to|should|cannot|can|may|olmali|olmamali|biler|bilmez|" +
                "zorunda|olabilir|olamaz|долж|мо(?:жет|гут))|" +
                "(?:mali|meli)(?:dir)?(?!\\p{L})",
        )

    /** A rule for some cases, or for several fields taken together, is not that of the name. */
    private val CONDITION =
        Regex(
            "(?<!\\p{L})(?:only|if|unless|when|together|combination|yalniz|eger|birlikde|" +
                "если|только|вместе|сочетани\\p{L}*|sadece|birlikte|" +
                "within|per|for (?:each|every|a|an|one|the)|in (?:the|its|a|an|one|each|every) (?!\\p{L}* ?system)|" +
                "daxilinde|ucun|icerisinde|icinde|icin|basina|erazisinde|" +
                "в пределах|в рамках|внутри|для (?:кажд|одн|вс)\\p{L}*|в (?:кажд|одн|сво)\\p{L}*)(?!\\p{L})",
        )
    private const val WORDS_BESIDE = "((?:\\p{L}+ ){0,2})"
    private val UNIQUE =
        listOf(
            Regex(
                "(?:(?:the|a|an|each|every|all|this|your|its) )*$WORDS_BESIDE(?:names?|titles?) " +
                    "(?:(?:must|has to|have to|should|needs? to)(?: always| all)? be (?:\\p{L}+ly )?unique|" +
                    "(?:cannot|can not|can t|must not|mustn t|may not|should not) " +
                    "be (?:repeated|duplicated|reused|used twice|taken twice))(?: .*)?",
            ),
            Regex(
                "(?:(?:her|bu|butun|tum|bir) )*$WORDS_BESIDE" +
                    "(?:ad|adi|adlar|adlari|basliq|basligi|basliqlar|isim|ismi|isimler|baslik|basliklar) (?:hemise |her zaman |mutleq )?" +
                    "(?:(?:unikal|benzersiz|tekrarsiz) (?:olmali(?:dir)?|olmaq mecburiyyetindedir|" +
                    "olmak zorunda(?:dir)?)(?! deyil| degil)|" +
                    "tekrarlan(?:a bilmez|mamali(?:dir)?|amaz)|" +
                    "tekrar (?:olunmamali|olunmamalidir|edilemez|edilmemeli|edilmemelidir))(?: .*)?",
            ),
            Regex(
                "(?:(?:каждое|все|это|ваше) )*(?:название|названия|имя|имена|наименование|наименования|заголовок|заголовки) $WORDS_BESIDE" +
                    "(?:(?:должно|должны|должен|обязано|обязаны)(?: всегда)? быть уникальн\\p{L}+|" +
                    "не (?:должно|должны|должен|может|могут) (?:повторяться|дублироваться))(?: .*)?",
            ),
        )

    private val START = Regex("start|starts|starting|begin|begins|beginning|basla(?!q|yan)\\p{L}*|начал\\p{L}*")
    private val END = Regex("end|ends|ending|finish|bitm\\p{L}*|bitis\\p{L}*|окончани\\p{L}*|конец|конца|завершени\\p{L}*")
    private val AFTER = Regex("after|later|sonra|после|позже|позднее")
    private val BEFORE = Regex("before|earlier|evvel|tez|once|erken|раньше|ранее")
    private val NOT = Regex("not|cannot|t|bilmez|olmamali(?:dir)?|olamaz|не|нельзя")
    private val MUST =
        Regex(
            "must|mustn|has|have|should|shouldn|needs?|can|cannot|may|" +
                "olmali(?:dir)?|olmamali(?:dir)?|bilmez|olamaz|долж\\p{L}*|может|нельзя",
        )

    /** "May be later" allows; only with a "not" is it a rule. */
    private val MAY = Regex("(?<!\\p{L})(?:can|may|может)(?!\\p{L})")

    /** Words that name no other thing. */
    private val BESIDE =
        Regex(
            "the|a|an|its|your|to|be|come|than|of|on|or|as|same|equal|always|date|dates|time|day|" +
                "tarix\\p{L}*|tarih\\p{L}*|gun\\p{L}*|vaxt\\p{L}*|" +
                "saat\\p{L}*|ola|mutleq|дат\\p{L}*|день|дня|врем\\p{L}*|быть|чем|всегда",
        )
    private val NEED_NOT =
        Regex(
            "(?:do|does|did) (?:not|n t) (?:have|need)|(?:don|doesn|didn) t (?:have|need)|" +
                "need(?:s)? not|not (?:have|need) to|(?:has|have) not",
        )
}
