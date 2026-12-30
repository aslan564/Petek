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

/** An empty field of a page that shows what is typed into it. */
data class OpenField(
    val label: String,
    /** Its `name` and `id`. */
    val names: String = "",
    /** What the page tells the browser it is for (`autocomplete`). */
    val purpose: String = "",
    /** The other fields of its form by label and name; `password` for one that hides what is typed. */
    val beside: List<String> = emptyList(),
)

/** Tells by its words whether a field is for a secret. `form-fields.js` and `is-secret-field.js` ask the same inside of a page. */
object SecretWords {
    private val PASSWORD =
        Regex(
            "password|passwd|passphrase|pwd|parol|şifr|sifr[ei]|парол|contrase|passwort|(^|[^a-z])pass($|[^a-z])",
            RegexOption.IGNORE_CASE,
        )

    /** The end of a label or a name of its own: "pinned" is another word. */
    private val PIN = Regex("(?<!\\p{L})(?:pin|пин)(?:[ -]?(?:kodu?|code|код))?$", RegexOption.IGNORE_CASE)

    /**
     * Words about a password that are no password (its hint, its rules), one that is meant to be handed on (of a meeting, of a
     * guest network), and the personal number some papers call a PIN. Folded, like what they are looked for in.
     */
    private val ABOUT =
        Regex(
            "hint|name|(?<!\\p{L})adi(?!\\p{L})|policy|length|uzunlu|strength|manager|generat|link|e-?mail|e-?poct|expir|reset|" +
                "подсказ|длин|ipucu|\\?|meeting|wi-?fi|network|room|guest|toplanti|gorus|sebeke|otaq|конференц|сет[ьи]|" +
                "vesiqe|sexsiyyet|kimlik|(?<!\\p{L})fin(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )

    /** A code that is good once, or the "PIN code" of a town: everybody may read it. */
    private val NO_SECRET_CODE = Regex("pin-?_?code|postal|(?<!\\p{L})(?:zip|otp|sms|area)|verif|one-?time", RegexOption.IGNORE_CASE)
    private val ADDRESS =
        Regex("address|city|town|state|country|unvan|seher|küçə|kuce|адрес|город|улиц|adres|sehir|oras|strada", RegexOption.IGNORE_CASE)

    /** What a PIN belongs to: a sign-in, a card, an account money leaves. */
    private val MONEY =
        Regex(
            "password|card|(?<!\\p{L})kart|карт|cvv|cvc|iban|account|hesab|hesap|сч[её]т|amount|mebleg|(?<!\\p{L})sum[am]|сумм|tutar|(?<!\\p{L})cont(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    private const val MOST_WORDS = 4

    /** Whether [text], a label or a name, speaks of a password. */
    fun saysPassword(text: String): Boolean = PASSWORD.containsMatchIn(text) || PASSWORD.containsMatchIn(WordMatching.fold(text))

    /** Whether [field] is for a password, or for the PIN of a card or an account. */
    fun shouldHide(field: OpenField): Boolean {
        val label = WordMatching.fold(field.label)
        if (label.isEmpty() || label.split(' ').size > MOST_WORDS || ABOUT.containsMatchIn(label)) return false
        if (field.purpose in setOf("one-time-code", "postal-code")) return false
        return saysPassword(label) || (PIN.containsMatchIn(label) && isOfMoney(field))
    }

    private fun isOfMoney(field: OpenField): Boolean {
        val beside = field.beside.map(WordMatching::fold)
        return !NO_SECRET_CODE.containsMatchIn(field.names) && beside.none(ADDRESS::containsMatchIn) &&
            beside.any { MONEY.containsMatchIn(it) || saysPassword(it) }
    }
}
