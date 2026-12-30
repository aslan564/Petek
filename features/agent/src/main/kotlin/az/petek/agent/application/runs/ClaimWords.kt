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

import az.petek.agent.application.runs.RowClaims.plain
import az.petek.agent.domain.Comparison
import az.petek.browser.domain.WordMatching

/**
 * What the names of the controls a tester used say about the choice made with them. A claim is judged only as far as the page's
 * own words carry it: that a filter means "at least" is the page's to say, not the model's.
 */
internal object ClaimWords {
    private val NOT =
        "not isn't isn except exclude excludes excluding without deyil xaric не кроме değil hariç".split(' ')
    private val EMPTY = "empty blank unset missing none null boş boşdur пусто пустой пустое пустые boştur".split(' ')
    private val UP =
        (
            "min minimum least from more greater above over after since higher later larger " +
                "minimal böyük çox yuxarı sonra от больше более минимум минимальная после выше büyük fazla"
        ).split(' ')
    private val DOWN =
        (
            "max maximum most to less below under before until till lower fewer earlier smaller " +
                "maksimum maksimal kiçik aşağı qədər əvvəl до меньше менее максимум максимальная ниже küçük önce kadar"
        ).split(' ')
    private val STARTS = "start starts starting begin begins beginning prefix başlayan başlayır начинается начало".split(' ')
    private val ENDS = "end ends ending suffix bitən bitir заканчивается конец biten".split(' ')
    private val NARROWS =
        "filter filters condition sort search column columns grouping süzgəc süzgəci filtr sırala axtar фильтр фильтры поиск filtre ara"
            .split(
                ' ',
            )
    private val CLOSES = "close bağla закрыть kapat".split(' ')
    private val SIGNS = listOf("≥", ">=", ">") to listOf("≤", "<=", "<")
    private val COUNTED = Regex("\\s*[(\\[]\\d[\\d.,  ]*[)\\]]\\s*$")

    /** `100` in `1,000`, or in `1002`, is no `100`. */
    private val GROUPS = Regex("(?<=\\d)[,  '’](?=\\d{3}(?!\\d))")

    /** Whether a button called [name] only shows a list otherwise, whatever verb it has: "Add filter", "Clear filters". */
    fun narrows(name: String): Boolean = name.has(NARROWS)

    fun closes(name: String): Boolean = folded(name) in CLOSES.map(WordMatching::fold)

    /** `Failed (2)` offers `Failed`. */
    fun withoutCount(option: String): String = option.replace(COUNTED, "")

    /** Whether the used controls, which say [used], ask for [comparison]. */
    fun ask(
        comparison: Comparison,
        used: List<String>,
    ): Boolean {
        val said = used.joinToString(" ")
        val negated = said.has(NOT) || "≠" in said || "!=" in said
        val up = said.has(UP) || SIGNS.first.any { it in said }
        val down = said.has(DOWN) || SIGNS.second.any { it in said }
        val part = said.has(STARTS) || said.has(ENDS)
        return when (comparison) {
            Comparison.IS -> !negated && !up && !down && !part && !said.has(EMPTY)
            Comparison.CONTAINS -> !negated && !up && !down && !part
            Comparison.IS_NOT, Comparison.NOT_CONTAINS -> negated && !up && !down && !part
            Comparison.STARTS -> said.has(STARTS) && !negated
            Comparison.ENDS -> said.has(ENDS) && !negated
            Comparison.MORE, Comparison.AT_LEAST -> up && !down && !negated
            Comparison.LESS, Comparison.AT_MOST -> down && !up && !negated
            Comparison.EMPTY -> said.has(EMPTY) && !negated
            Comparison.NOT_EMPTY -> said.has(EMPTY) && negated
        }
    }

    /** Whether one of the used controls names the column called [heading]: rows need not obey a choice about something else. */
    fun nameColumn(
        heading: String,
        used: List<String>,
    ): Boolean {
        val words = WordMatching.words(heading)
        return words.isNotEmpty() && used.any { said -> folded(heading) in folded(said) || WordMatching.containsStem(said, words) }
    }

    /** Whether [text], such as an address or the mark of a filter, says [value] as a whole. */
    fun isIn(
        text: String,
        value: String,
    ): Boolean {
        fun words(of: String) = folded(of.replace(GROUPS, "").replace('+', ' '))
        val wanted = words(withoutCount(value))
        return wanted.isNotEmpty() && " $wanted " in " ${words(text)} "
    }

    /** The words of [text], folded, one blank between them. */
    fun folded(text: String): String = WordMatching.words(text).joinToString(" ", transform = WordMatching::fold)

    private fun String.has(words: List<String>): Boolean {
        val said = WordMatching.words(this).map(WordMatching::fold).toSet()
        return words.any { WordMatching.fold(it) in said }
    }

    fun same(
        one: String,
        other: String,
    ): Boolean = folded(one).let { if (it.isEmpty()) one.plain() == other.plain() else it == folded(other) }
}
