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

/**
 * How the buttons of a form in several parts ("Personal", "Account", "Review") are called. The explorer drafts by it and the
 * run goes by it, so both take the same button for the way on.
 */
object FormParts {
    private val ONWARD =
        Regex(
            "(?:next|continue|proceed)(?: step| to .{1,30})?|(?:növbəti|davam(?: et)?|irəli)(?: addım)?|" +
                "далее|продолжить|следующий(?: шаг)?|(?:sonraki(?: adım)?|devam(?: et)?|ileri)|următorul|continuă|înainte",
            RegexOption.IGNORE_CASE,
        )

    /** The way to the last part, within a form that led on already; elsewhere "Review" writes one. */
    private val LAST = Regex("review(?: (?:your|and|the) .{1,30})?", RegexOption.IGNORE_CASE)
    private val BACK =
        Regex(
            "(?:go )?back|prev(?:ious)?(?: step)?|geri(?: qayıt)?|əvvəlki(?: addım)?|назад|предыдущ(?:ий(?: шаг)?|ая|ее)|önceki(?: adım)?|înapoi",
            RegexOption.IGNORE_CASE,
        )

    /** What is behind such a button or on such a page is no part to try: it pays, orders, ends or writes to somebody. */
    private val DOES =
        Regex(
            "(?<!\\p{L})(?:pay|payments?|check ?-?out|orders?|purchase|buy|transfers?|withdraw\\p{L}*|" +
                "top ?-?up|delet\\p{L}+|remov\\p{L}+|" +
                "clos(?:e|ing)|deactivat\\p{L}+|cancel\\p{L}*|terminat\\p{L}+|invit\\p{L}+|reset|forgot|recover\\p{L}*|send|" +
                "ödə\\p{L}*|ödəniş\\p{L}*|sifariş\\p{L}*|köçür\\p{L}*|sil(?:mə\\p{L}*|inmə\\p{L}*)?|bağla\\p{L}*|ləğv|dəvət|bərpa|" +
                "оплат\\p{L}*|плат[её]ж\\p{L}*|заказ\\p{L}*|перевод\\p{L}*|удал\\p{L}*|закры\\p{L}*|отмен\\p{L}*|приглас\\p{L}*|" +
                "öde(?:me\\p{L}*)?|sipariş\\p{L}*|iptal|kapat\\p{L}*|davet)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    private val ASKS =
        Regex(
            "card ?(?:no|number|holder)|(?<!\\p{L})(?:cvv|cvc|iban)(?!\\p{L})|kart nömrəsi|номер карты|kart numarası",
            RegexOption.IGNORE_CASE,
        )
    private const val ENDS = " \n\t→←›‹»«><."

    /** Whether a button named [name] leads to the next part of a form; [within] one that led on already. */
    fun leadsOn(
        name: String,
        within: Boolean = false,
    ): Boolean = name.trim { it in ENDS }.let { (ONWARD.matches(it) || (within && LAST.matches(it))) && !DOES.containsMatchIn(it) }

    fun leadsBack(name: String): Boolean = BACK.matches(name.trim { it in ENDS })

    /** Why a part on the page [address] with the button [name] and these [fields] is not sent on, or null. */
    fun refusal(
        address: String,
        name: String,
        fields: List<String>,
    ): String? =
        when {
            DOES.containsMatchIn(name) -> "its button does more than lead on"
            DOES.containsMatchIn(WordMatching.readable(address).substringBefore('?')) -> "its page pays, orders, ends or sends something"
            fields.any(ASKS::containsMatchIn) -> "it asks for a card or an account"
            else -> null
        }
}
