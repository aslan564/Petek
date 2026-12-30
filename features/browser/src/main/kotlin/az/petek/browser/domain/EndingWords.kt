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
    private val CANCELS =
        Regex("^(?:cancel$|legv|отмен[аи](?!л)|аннулир|iptal$|dayandir|sonlandir|durdur|vazgec|отказ|прекра|заверш|ayril|(?:end|stop)$)")

    /** What cancels whatever stands beside it, or what its page is about when nothing does. */
    private val CANCELS_ALL =
        Regex(
            "^(?:cancel$|terminate$|legv|iptal$|dayandir(?!il)|sonlandir(?!il)|durdur(?!ul)|" +
                "отмен(?:ить|ите|а)$|прекрат(?:ить|ите)$|останов(?:ить|ите)$|расторг|аннулиров)",
        )

    /** On a button these end or give back something too; as a link they may lead to a page to read. */
    private val GIVES_BACK = Regex("^(?:cancellation$|refund$|unsubscribe$|возврат$|iade$)")
    private val ENDS_WHEN_FIRST = Regex("^(?:end|stop|quit|withdraw)$")

    /** "Ləğv edilmiş", "iptal edilenler": what was cancelled before. */
    private val CANCELLED = Regex("^(?:edil(?!sin)|olun(?!sun))")
    private const val WORDS_OF_A_BUTTON = 6
    private val SESSION = Regex("^(?:oturum|сеанс|sessiya|sessions?$)")
    private val ENDS_SESSION = Regex("^(?:end$|kapat|sonlandir|заверш|закрыть|bagla(?!nt))")

    /** "Close my account", "Hesabı bağlamaq", "Закрыть мой аккаунт", "Hesabımı kalıcı olarak kapat": the account and its end. */
    fun endsAccount(text: String): Boolean = both(text, ACCOUNT, ENDS)

    /** Whether a button that says [text] cancels, ends or gives back something, whatever it is. */
    fun cancelsAnything(text: String): Boolean =
        cancels(text) ||
            onButton(text) { words -> words.any(GIVES_BACK::containsMatchIn) || ENDS_WHEN_FIRST.containsMatchIn(words.first()) }

    /** Cancelling something, or ending the session, whatever stands between the words; a longer text only when it names an order. */
    fun cancels(text: String): Boolean =
        (both(text, ORDER, CANCELS) && WordMatching.words(text).none { RULES.containsMatchIn(WordMatching.fold(it)) }) ||
            both(text, SESSION, ENDS_SESSION) || onButton(text) { words -> words.any(CANCELS_ALL::containsMatchIn) }

    private fun onButton(
        text: String,
        says: (List<String>) -> Boolean,
    ): Boolean {
        val words = WordMatching.words(text).map(WordMatching::fold)
        return words.size in 1..WORDS_OF_A_BUTTON && words.none { RULES.containsMatchIn(it) || CANCELLED.containsMatchIn(it) } &&
            says(words)
    }

    private fun both(
        text: String,
        what: Regex,
        end: Regex,
    ): Boolean {
        val words = WordMatching.words(text).map(WordMatching::fold)
        return words.any(what::containsMatchIn) && words.any(end::containsMatchIn)
    }
}
