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
 * "Təsdiqlə", "Подтвердить" and "Onayla" approve somebody's request, but they also confirm what the user typed: the code
 * of an e-mail, or the address an order goes to. Only these two are the user's own beyond doubt; a filter above a list of
 * requests, a card or an amount before such a button leave it a decision, and it is not pressed.
 */
internal object Confirmations {
    private val CONFIRM =
        setOf("confirm", "verify", "təsdiq", "təsdiqlə", "təsdiqləyin", "подтвердить", "подтвердите", "onayla", "onaylayın", "doğrula")
            .map(Keywords::fold)
            .toSet()

    /** Words that name nothing but the code itself and where it came, or carry no meaning beside "confirm". */
    private val CODE =
        setOf("code", "kod", "kodu", "kodunu", "код", "e", "mail", "email", "poçt", "poçtu", "posta", "postayı", "почту", "phone")
            .plus(setOf("telefon", "telefonu", "телефон", "number", "nömrəni", "номер", "numarayı"))
            .plus(setOf("the", "and", "continue", "et", "edin", "və", "davam", "и", "продолжить", "ve"))
            .map(Keywords::fold)
            .toSet()

    /** Whole words, so "Sifarişi təsdiqlə və ödə" (and pay) is none of them. */
    private val ORDER =
        setOf("order", "cart", "sifarişi", "sifarişimi", "səbəti", "заказ", "корзину", "siparişi", "siparişimi", "sepeti", "sepetimi")
            .map(Keywords::fold)
            .toSet()
    private val ADDRESS = setOf("address", "street", "postcode", "zipcode", "ünvan", "küçə", "адрес", "улица", "adres", "sokak", "cadde")
    private val MONEY =
        setOf("card", "cvc", "cvv", "iban", "amount", "expiry", "kart", "məbləğ", "карт", "сумма", "счет", "tutar") +
            // Stems this short match whole words only.
            setOf("cardnum", "cardno", "cardholder", "карта", "карты", "карте", "картой", "kartı", "kartın", "kartınız") +
            setOf("comment", "reason", "səbəb", "коммент", "причин", "neden")
    private const val MOST_CODE_FIELDS = 2

    fun isOwn(
        button: String,
        fields: List<ScannedField>,
    ): Boolean {
        val words = Keywords.words(button).map(Keywords::fold)
        if (words.none { it in CONFIRM }) return false
        val typed = fields.filter { it.type !in setOf("checkbox", "radio") }
        if (typed.any(FormClassifier::asksForCode)) return typed.size <= MOST_CODE_FIELDS && words.all { it in CONFIRM || it in CODE }
        return words.all { it in CONFIRM || it in ORDER || it == "et" } && typed.any { asks(it, ADDRESS) } && typed.none { asks(it, MONEY) }
    }

    private fun asks(
        field: ScannedField,
        what: Set<String>,
    ): Boolean =
        field.type != "search" &&
            Keywords.containsStem(listOfNotNull(field.name, field.id, field.label, field.placeholder).joinToString(" "), what)
}
