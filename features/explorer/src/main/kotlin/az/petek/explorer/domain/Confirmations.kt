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
 * of an e-mail, or the order of a checkout. Only what the words and the fields say together tells the two apart; when they do
 * not, the button decides about a thing and is left alone.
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
    private val ORDER = Regex("^(?:order$|cart$|purchase$|sifaris|sebet|заказ|корзин|покупк|siparis|sepet|alisveris)")
    private val COMMENT =
        setOf("comment", "note", "reason", "şərh", "qeyd", "səbəb", "коммент", "причин", "примечан", "yorum", "açıklama", "neden", "not")
    private const val MOST_CODE_FIELDS = 2
    private const val FEWEST_OWN_FIELDS = 2

    fun isOwn(
        button: String,
        fields: List<ScannedField>,
    ): Boolean {
        val words = Keywords.words(button).map(Keywords::fold)
        if (words.none { it in CONFIRM }) return false
        val typed = fields.filter { it.type !in setOf("checkbox", "radio") }
        if (typed.any(FormClassifier::asksForCode)) return typed.size <= MOST_CODE_FIELDS && words.all { it in CONFIRM || it in CODE }
        val own = typed.filterNot(::comments)
        val bare = words.all { it in CONFIRM || it == "et" }
        return (words.any(ORDER::containsMatchIn) && own.isNotEmpty()) || (bare && own.size >= FEWEST_OWN_FIELDS && own.size == typed.size)
    }

    private fun comments(field: ScannedField): Boolean =
        field.tag == "textarea" ||
            Keywords.containsStem(listOfNotNull(field.name, field.id, field.label, field.placeholder).joinToString(" "), COMMENT)
}
