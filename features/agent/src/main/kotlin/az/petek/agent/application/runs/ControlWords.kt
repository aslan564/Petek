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
            setOf("temizle", "sıfırla", "yenile", "önceki", "sonraki", "iptal", "yukarı", "kaydet", "uygula", "anasayfa", "durdur", "atla")
    private val FOLDED = NOTHING_YET.map(WordMatching::fold).toSet()
    private const val MIN_LETTERS = 2

    fun worthAPress(control: PageControl): Boolean {
        val name = control.name
        return control.passed == null && name.count(Char::isLetter) >= MIN_LETTERS &&
            WordMatching.words(name).none { WordMatching.fold(it) in FOLDED } &&
            !UnsafeLinks.looksUnsafe(name) && !EndingWords.cancelsAnything(name) &&
            !WordMatching.containsStem(name, EndingWords.CLOSES)
    }
}
