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
    private fun folded(words: String) = WordMatching.words(words).map(WordMatching::fold).toSet()

    /** On a page just opened there is nothing yet to clear, to undo or to go back to, and today's week or all of it is shown. */
    private val NOTHING_YET =
        folded(
            "clear reset refresh reload retry undo redo back previous prev next cancel stop pause skip dismiss apply save update filter " +
                "today collapse expand deselect unselect hide fit",
        ) +
            folded("təmizlə sıfırla yenilə geri əvvəlki növbəti sonrakı ləğv yuxarı saxla tətbiq dayandır gizlət yığ genişləndir") +
            folded("очистить сбросить обновить назад предыдущая предыдущий следующая следующий отмена отменить наверх вверх сохранить") +
            folded("применить главная стоп пауза далее пропустить сегодня свернуть развернуть скрыть") +
            folded("temizle sıfırla yenile önceki sonraki iptal yukarı kaydet uygula anasayfa durdur atla bugün gizle daralt genişlet") +
            folded("curăță șterge resetează actualizează reîncarcă înapoi anterior anteriorul următor următorul următoarea anulează") +
            folded("oprește acasă salvează aplică azi astăzi restrânge extinde ascunde omite filtrează") +
            // Nothing is new on a page where everything was read.
            folded("mark unread işarələ oxunmuş отметить прочитанные прочитано işaretle okundu marchează citite")

    /** The same, when nothing else is said but where to: "Learn more" and "Top offers" are other things. */
    private val NOTHING_YET_ALONE =
        folded("more top first last latest home daha əsas ilk son ещё еще mai sus ultimul primul") +
            folded("page to the səhifə страница sayfa pagina")

    /** What such a button works out or looks for in the fields beside it may be shown already. */
    private val WORKS_OUT =
        folded(
            "calculate compute convert search find show compare hesabla çevir axtar tap göstər рассчитать посчитать найти поиск искать",
        ) +
            folded("показать hesapla dönüştür ara bul göster calculează caută arată convertește")
    private val CHOOSES = folded("select choose seç выбрать selectează alege")

    /** Names of languages and currencies: the one the page is in leads nowhere, and nothing else says which one that is. */
    private val SPOKEN_OR_PAID =
        folded("english azərbaycan azərbaycanca русский türkçe română deutsch français español italiano українська polski العربية") +
            folded("az en ru tr ro de fr es it uk ua pl ar eng aze rus tur rom azn usd eur gbp rub try ron manat")

    /** A choice of these alone is what a page opens with; "View all" is another thing. */
    private val EVERYTHING = folded("all hamısı hamısını все всё tümü tümünü hepsi hepsini toate tot")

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
            !mayDoNothing(WordMatching.words(name).map(WordMatching::fold), control.besideField) &&
            !UnsafeLinks.looksUnsafe(name) && !EndingWords.cancelsAnything(name) &&
            !WordMatching.containsStem(name, EndingWords.CLOSES)
    }

    private fun mayDoNothing(
        said: List<String>,
        besideField: Boolean,
    ): Boolean =
        said.any { it in NOTHING_YET } || said.all { it in NOTHING_YET_ALONE } || said.all { it in SPOKEN_OR_PAID } ||
            said.singleOrNull() in EVERYTHING || (said.any { it in EVERYTHING } && said.any { it in CHOOSES }) ||
            (besideField && said.any { it in WORKS_OUT })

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
