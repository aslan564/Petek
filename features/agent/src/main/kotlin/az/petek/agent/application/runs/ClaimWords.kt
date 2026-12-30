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
    private val STRICT = "greater larger higher more less fewer smaller lower böyük kiçik büyük küçük больше меньше".split(' ')
    private val EQUAL = "equal equals bərabər eşit равно равен".split(' ')
    private val FILLING =
        "is are does do be the a value or than with contains contain includes olan ya da и или равно bərabər eşit содержит".split(' ')
    private val APPLY =
        (
            "apply filter search find go ok show submit update done add save enter run view refresh tətbiq axtar göstər yenilə əlavə " +
                "применить найти показать обновить готово добавить uygula ara göster güncelle ekle tamam"
        ).split(' ')
    private val CLEAR = "clear reset remove təmizlə sıfırla очистить сбросить убрать temizle sıfırla kaldır".split(' ')
    private val JOINS = "or and və ya или и veya ve".split(' ')
    private val BY = "by üzrə görə по göre".split(' ')
    private val SEARCH = "search find axtar axtarış поиск найти искать ara arama".split(' ')
    private val TREES =
        (
            "category categories folder group parent section department location region kateqoriya qovluq qrup bölmə категория папка " +
                "группа раздел отдел kategori klasör grup bölüm"
        ).split(' ')
    private val UNIT = Regex("\\([^)]*\\)")
    private val CLOSES = "close bağla закрыть kapat".split(' ')
    private val SIGNS = listOf("≥", ">=", ">") to listOf("≤", "<=", "<")
    private val COUNTED = Regex("\\s*[(\\[]\\d[\\d.,  ]*[)\\]]\\s*$")

    private val COMPARING = (NOT + EMPTY + UP + DOWN + STARTS + ENDS + EQUAL + FILLING).map(WordMatching::fold).toSet()

    /** `100` in `1,000`, or in `1002`, is no `100`. */
    private val GROUPS = Regex("(?<=\\d)[,  '’](?=\\d{3}(?!\\d))")

    /** Whether a button called [name] only shows a list otherwise, whatever verb it has: "Add filter", "Clear filters". */
    fun narrows(name: String): Boolean = name.has(NARROWS)

    /** Whether [text] asks for what is empty, or is not: "Is empty", "Unassigned" does not. */
    fun saysEmpty(text: String): Boolean = text.has(EMPTY)

    /** Whether a field called [name] says what it goes by: "Search by e-mail". */
    fun saysWhereItLooks(name: String): Boolean = name.has(BY)

    fun searches(name: String): Boolean = name.has(SEARCH)

    fun closes(name: String): Boolean = folded(name) in CLOSES.map(WordMatching::fold)

    /** `Failed (2)` offers `Failed`. */
    fun withoutCount(option: String): String = option.replace(COUNTED, "")

    /** Whether the controls, which say [used], ask for [comparison] with [value]. */
    fun ask(
        comparison: Comparison,
        used: List<String>,
        value: String = "",
    ): Boolean {
        val said = used.joinToString(" ")
        val negated = isNegated(said)
        // "Assigned to: Anna" sets no limit.
        val ordered = value.isEmpty() || value.any(Char::isDigit)
        val up = ordered && (said.has(UP) || SIGNS.first.any { it in said })
        val down = ordered && (said.has(DOWN) || SIGNS.second.any { it in said })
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

    private fun isNegated(said: String): Boolean = said.has(NOT) || "≠" in said || "!=" in said

    /** Whether the controls leave out the very value: "greater than", not "min", "from" or "greater than or equal to". */
    fun strict(used: List<String>): Boolean {
        val said = used.joinToString(" ")
        val sign = Regex("[<>](?!=)").containsMatchIn(said)
        return (sign || said.has(STRICT)) && !said.has(EQUAL) && "≥" !in said && "≤" !in said && "<=" !in said && ">=" !in said
    }

    /** Whether [text] only says how to compare: "is not", "≥", "Less than or equal to". */
    fun compares(text: String): Boolean {
        val said = WordMatching.words(text).map(WordMatching::fold)
        return if (said.isEmpty()) text.any { it in "<>≤≥≠=" } else said.all { it in COMPARING }
    }

    /** Whether a control called [name] turns the choice round: "Exclude selected". */
    fun turnsRound(name: String): Boolean = isNegated(name)

    /** Whether a button called [name] makes the page go by what was typed, whatever else it does. */
    fun applies(name: String): Boolean = name.has(APPLY)

    fun clears(name: String): Boolean = name.has(CLEAR)

    /** Whether a field called [name] looks at more than one thing: "Search by name or phone". */
    fun joins(name: String): Boolean = name.has(JOINS) || Regex("\\p{L}\\s*[/,&+]\\s*\\p{L}").containsMatchIn(name)

    /** Things of these kinds hold others: what is filed under a part of the one chosen is there too. */
    fun isTree(heading: String): Boolean = heading.has(TREES)

    /**
     * Which of the [headings] a control that says [said] is about: the one whose words it says all, and more of them than of any
     * other; empty when it names none, all of them when two are named alike.
     */
    fun columnsNamed(
        said: String,
        headings: List<String>,
    ): List<String> {
        val scored =
            headings.mapNotNull { heading ->
                val words = WordMatching.words(heading.replace(UNIT, " "))
                val all = words.isNotEmpty() && words.all { WordMatching.containsStem(said, listOf(it)) }
                (heading to words.size).takeIf { all }
            }
        val most = scored.maxOfOrNull { it.second } ?: return emptyList()
        return scored.filter { it.second == most }.map { it.first }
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
