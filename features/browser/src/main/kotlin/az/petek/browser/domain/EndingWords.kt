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

/** Words of buttons and links that end something, in English, Azerbaijani, Russian and Turkish, shared by every rule that refuses. */
object EndingWords {
    /** As stems of [WordMatching.containsStem]; `silindir` (a cylinder) and `kaldıraç` (leverage) begin like some of them. */
    val DELETES: Set<String> =
        setOf("delete", "deletion", "remove", "destroy", "erase", "purge") +
            setOf("sil", "silin!", "silinm", "silinsin", "silmə", "удали", "удалени", "удаля", "udalit", "стереть", "убрать!", "уберите!") +
            setOf("kaldır!", "kaldırın!", "kaldırma", "kaldırıl")

    /** Closing in the forms a button takes; `bağlantı` (a link) is none of them. */
    val CLOSES: Set<String> =
        setOf("close", "bağla!", "bağlayın!", "bağlamaq", "bağlanma", "bağlansın", "закрыть", "закройте", "kapat")

    private val ACCOUNT = Regex("^(?:(?:account|membership)s?$|hesa[bp](?!at|la(?!r))|uzvlu[kqy]|uyeli[gk]|аккаунт|счет(?!чик)|учетн)")
    private val ENDS =
        Regex(
            "^(?:close$|cancel$|dayandir|durdur|ayril|terminate|deactivate|disable$|bagla(?!nt|yici)|kapat|" +
                "sonlandir|dondur|deaktiv|devre$|legv$|iptal$|" +
                "закры(?!т[ыо])|закрои|отключ|деактив|аннулир)",
        )
    private val ORDER = Regex("^(?:(?:order|subscription|booking|reservation)s?$|sifaris|abune|rezerv|заказ|подписк|брон|siparis|abonel)")

    /** "Sipariş iptal ve iade koşulları" is a page to read. */
    private val RULES = Regex("^(?:kosul|sert|qayda|услови|правил|polic|terms|rules)")
    private val CANCELS = Regex("^(?:cancel$|legv|отмен[аи](?!л)|аннулир|iptal$|dayandir|sonlandir|durdur|vazgec|отказ|прекра|ayril)")
    private val SESSION = Regex("^(?:oturum|сеанс|sessiya|sessions?$)")
    private val ENDS_SESSION = Regex("^(?:end$|kapat|sonlandir|заверш|закрыть|bagla(?!nt))")

    /** "Close my account", "Hesabı bağlamaq", "Закрыть мой аккаунт", "Hesabımı kalıcı olarak kapat": the account and its end. */
    fun endsAccount(text: String): Boolean = both(text, ACCOUNT, ENDS)

    /** Cancelling an order or a subscription, or ending the session, whatever stands between the words. */
    fun cancels(text: String): Boolean =
        (both(text, ORDER, CANCELS) && WordMatching.words(text).none { RULES.containsMatchIn(WordMatching.fold(it)) }) ||
            both(text, SESSION, ENDS_SESSION)

    private fun both(
        text: String,
        what: Regex,
        end: Regex,
    ): Boolean {
        val words = WordMatching.words(text).map(WordMatching::fold)
        return words.any(what::containsMatchIn) && words.any(end::containsMatchIn)
    }
}
