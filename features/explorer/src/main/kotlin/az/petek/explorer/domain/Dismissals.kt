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

/**
 * Tells a button that only puts something out of the way (a cookie banner's "Close", "Dismiss this message", "Got it")
 * from one that closes a record ("Close issue", "Close account"). Every word of the name must say so: one word that names
 * anything else makes it a real action.
 */
object Dismissals {
    private val VERBS =
        setOf("close", "dismiss", "hide", "skip", "ok", "okay", "got", "x", "×", "✕", "bağla", "gizlət", "keç", "anladım") +
            setOf("закрыть", "скрыть", "пропустить", "понятно", "kapat", "gizle", "geç", "anladım", "tamam")
    private val AROUND =
        setOf("this", "the", "it", "a", "now", "for", "bu", "bunu", "это", "этот") +
            setOf("banner", "dialog", "popup", "pop", "up", "modal", "notification", "message", "menu", "alert", "window", "ad") +
            setOf("advertisement", "tip", "hint", "tour", "announcement", "notice", "cookie", "cookies", "panel", "sidebar", "toast") +
            setOf("bildirişi", "mesajı", "pəncərəni", "reklamı", "menyunu", "баннер", "окно", "сообщение", "уведомление", "меню") +
            setOf("bildirimi", "pencereyi", "uyarıyı", "çerez", "çerezləri", "duyuruyu", "menüyü")

    fun isOne(name: String): Boolean {
        val words = Keywords.fold(name).split(SEPARATORS).filter { it.isNotEmpty() }
        return words.firstOrNull() in FOLDED_VERBS && words.drop(1).all { it in FOLDED_AROUND || it in FOLDED_VERBS }
    }

    private val FOLDED_VERBS = VERBS.map(Keywords::fold).toSet()
    private val FOLDED_AROUND = AROUND.map(Keywords::fold).toSet()
    private val SEPARATORS = Regex("[\\s.,!'’\"«»-]+")
}
