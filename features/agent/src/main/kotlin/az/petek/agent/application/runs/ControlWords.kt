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

import az.petek.browser.domain.EndingWords
import az.petek.browser.domain.PageControl
import az.petek.browser.domain.UnsafeLinks
import az.petek.browser.domain.WordMatching

/** Which controls of a page are worth a press, by what they say: one that may rightly do nothing now, or that ends something, is not. */
internal object ControlWords {
    /** On a page just opened there is nothing yet to clear, to undo or to go back to. */
    private val NOTHING_YET =
        setOf("clear", "reset", "refresh", "reload", "retry", "undo", "redo", "back", "previous", "prev", "first", "last", "latest") +
            setOf("next", "more", "top", "cancel", "stop", "pause", "home", "skip", "dismiss", "apply", "save", "update", "filter") +
            setOf(
                "təmizlə",
                "sıfırla",
                "yenilə",
                "geri",
                "əvvəlki",
                "növbəti",
                "sonrakı",
                "ləğv",
                "yuxarı",
                "saxla",
                "tətbiq",
                "dayandır",
            ) +
            setOf("daha", "əsas", "ilk", "son", "keç") +
            setOf("очистить", "сбросить", "обновить", "назад", "предыдущая", "предыдущий", "следующая", "следующий", "отмена", "отменить") +
            setOf("наверх", "вверх", "сохранить", "применить", "главная", "стоп", "пауза", "ещё", "еще", "далее", "пропустить") +
            setOf(
                "temizle",
                "sıfırla",
                "yenile",
                "önceki",
                "sonraki",
                "iptal",
                "yukarı",
                "kaydet",
                "uygula",
                "anasayfa",
                "durdur",
                "atla",
            ) +
            // What stands already on a page just opened: today's week, everything shown, nothing chosen.
            setOf("today", "collapse", "expand", "deselect", "unselect", "hide", "fit", "azi", "bugün", "сегодня") +
            setOf("gizlət", "yığ", "genişləndir", "свернуть", "развернуть", "скрыть", "gizle", "daralt", "genişlet") +
            setOf(
                "curăță",
                "șterge",
                "resetează",
                "actualizează",
                "reîncarcă",
                "înapoi",
                "anterior",
                "anteriorul",
                "următor",
                "următorul",
            ) +
            setOf("următoarea", "mai", "sus", "anulează", "oprește", "acasă", "salvează", "aplică", "astăzi", "restrânge", "extinde") +
            setOf("ascunde", "omite", "ultimul", "primul", "filtrează")
    private val FOLDED = NOTHING_YET.map(WordMatching::fold).toSet()

    /** A choice of these alone is what a page opens with; "View all" is another thing. */
    private val EVERYTHING = setOf("all", "hamısı", "все", "всё", "tümü", "hepsi", "toate").map(WordMatching::fold).toSet()

    /** The page one starts from, which is often the page one is on, and the day one is in. */
    private val HERE =
        Regex(
            "(?<!\\p{L})(?:home ?page|bu gün|pagina principală|ana (?:səhifə|sayfa)|главная страница|start page)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    private const val MIN_LETTERS = 2
    private const val MOST_SHOWN = 40

    fun worthAPress(control: PageControl): Boolean {
        val name = control.name
        return control.passed == null && name.count(Char::isLetter) >= MIN_LETTERS && !HERE.containsMatchIn(name) &&
            WordMatching.words(name).map(WordMatching::fold).let { said ->
                said.none { it in FOLDED } && said.singleOrNull() !in EVERYTHING
            } &&
            !UnsafeLinks.looksUnsafe(name) && !EndingWords.cancelsAnything(name) &&
            !WordMatching.containsStem(name, EndingWords.CLOSES)
    }

    /** Whether [control] can stand for another choice of the same row: only what it may do counts, not whether it must do something. */
    fun mayBePressed(control: PageControl): Boolean = control.passed == null && !UnsafeLinks.looksUnsafe(control.name)

    /** What a finding calls [control]: a part of a page may hold anything, somebody's card and name too. */
    fun shown(control: PageControl): String = shown(control.name)

    fun shown(name: String): String =
        PrivacyWords.withoutNumbers(name).let {
            if (it.length >
                MOST_SHOWN
            ) {
                it.take(MOST_SHOWN).trimEnd() + "…"
            } else {
                it
            }
        }
}
