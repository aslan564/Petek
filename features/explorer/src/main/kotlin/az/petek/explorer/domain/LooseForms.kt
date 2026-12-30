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

import az.petek.browser.domain.EndingWords
import az.petek.browser.domain.FieldWords

/**
 * The forms of a page that is built without `<form>`, as many single-page apps are: a button sends the fields of the
 * nearest part of the page around it that has any, when it stands after them. So a payment and a card limit on one page
 * are two forms, not one form with all of the page's fields and its last button.
 *
 * A button that says it does something else (cancel, delete, show the password, sign out, another language), says nothing in
 * words or is a tab or a switch, sends no form. "Reset" clears a form, "Reset password" sends one.
 * Of several buttons around the same fields the main one sends them ([FormClassifier.mainButton]). A part that only joins the
 * fields of several forms has a button of the page's own, and one whose fields are a part of a bigger form's is a helper beside a field.
 */
object LooseForms {
    private const val MAX_FORMS = 10

    /** A summary and a line may stand between a form's last field and its button; a whole list of things may not. */
    private const val MAX_SECTIONS_BETWEEN = 3
    private val NOT_SENDING =
        setOf(
            "cancel",
            "close",
            "clear",
            "show",
            "hide",
            "toggle",
            "logout",
            "signout",
            "menu",
            "ləğv",
            "təmizlə",
            "göstər",
            "gizlət",
            "çıxış",
            "отмена",
            "отменить",
            "очистить",
            "показать",
            "скрыть",
            "выйти",
            "выход",
            "меню",
            "iptal",
            "vazgeç",
            "temizle",
            "göster",
            "gizle",
            "çıkış",
            "menü",
        ) + EndingWords.DELETES + EndingWords.CLOSES

    /** "Back" is no part of "Geri bildirim" (feedback) or "Geri arama" (a call back): it is the whole button or goes somewhere. */
    private val BACK =
        setOf("back", "geri", "назад", "previous", "prev", "əvvəlki", "предыдущий", "предыдущая", "предыдущее", "önceki")
            .map(Keywords::fold)
            .toSet()
    private val GOING_BACK = listOf("go back", "back to", "geri dön", "geri git", "geri qayıt", "вернуться назад")

    private val RESET = setOf("reset", "sıfırla", "сбросить")

    /** What is asked for anew rather than cleared. */
    private val RENEWED =
        setOf("password", "passcode", "token", "link", "email", "pin", "parol", "şifr", "пароль", "пароля", "şifre", "kod", "код")

    /** Buttons of the page around the form that change its language; each says its own name. */
    private val LANGUAGES =
        setOf(
            "english",
            "español",
            "français",
            "deutsch",
            "italiano",
            "português",
            "română",
            "polski",
            "türkçe",
            "azərbaycanca",
            "azərbaycan dili",
            "azərbaycan",
            "русский",
            "русский язык",
            "rus dili",
            "türk dili",
            "ingilis dili",
            "английский",
            "українська",
            "ქართული",
            "العربية",
            "中文",
            "日本語",
        ).map(Keywords::fold).toSet()

    /** The kinds a lone button may have that decide about an object; such a button beside a comment box sends no comment. */
    private val DECIDING = setOf(ActionKind.DELETE, ActionKind.APPROVE, ActionKind.REJECT, ActionKind.ASSIGN)

    /** The forms made of [fields] and [buttons], all of them shown and outside any `<form>`, in the page's order. */
    fun of(
        fields: List<ScannedField>,
        buttons: List<ScannedButton>,
    ): List<ScannedForm> {
        val senders = buttons.filter(::maySend)
        val groups =
            senders
                .mapNotNull { button -> fieldsOf(button, fields, senders)?.takeIf { isOwn(button, it) }?.let { it to button } }
                .filterNot { (own, button) ->
                    own.singleOrNull()?.let(FormClassifier::searches) == true && !FormClassifier.searches(button)
                }.groupBy({ it.first }, { it.second })
                .map { (own, around) -> own to (besideCoupon(own, around) ?: checkNotNull(FormClassifier.mainButton(around))) }
        val all = groups.map { it.first }
        return groups
            .filter { (own, _) -> !joins(own, all) && all.none { it.size > own.size && it.containsAll(own) && !joins(it, all) } }
            .take(MAX_FORMS)
            .map { (own, button) ->
                ScannedForm(
                    action = null,
                    method = "",
                    id = null,
                    testId = null,
                    fields = own,
                    buttons = listOf(button.copy(type = "submit")),
                )
            }
    }

    /** The button nearest a lone coupon field: the one that ends the order stands around it, too, and sends no coupon. */
    private fun besideCoupon(
        own: List<ScannedField>,
        around: List<ScannedButton>,
    ): ScannedButton? {
        val field = own.singleOrNull() ?: return null
        if (listOfNotNull(
                field.name,
                field.id,
                field.label,
                field.ariaLabel,
                field.placeholder,
            ).none(FieldWords.COUPON::containsMatchIn)
        ) {
            return null
        }
        val parts = field.place?.around.orEmpty()
        return around.maxByOrNull { button -> parts.count { it in button.place?.around.orEmpty() } }
    }

    /** Whether [own] is nothing but the fields of several other groups together. */
    private fun joins(
        own: List<ScannedField>,
        groups: List<List<ScannedField>>,
    ): Boolean {
        val inner = groups.filter { it.size < own.size && own.containsAll(it) }
        return inner.size > 1 && inner.flatten().toSet() == own.toSet()
    }

    /** Whether a button that says [text] shows the page in another language: it says the language's own name. */
    fun namesLanguage(text: String): Boolean = Keywords.fold(text.trim()) in LANGUAGES

    /** Whether [button] may send a form, by its words. */
    fun maySend(button: ScannedButton): Boolean {
        val words = listOfNotNull(button.testId, button.id, button.name, button.text).joinToString(" ")
        val says = Keywords.fold(button.text.trim())
        // "↑", "+" and "×" move the page or a number; a button that sends says so in words.
        return says.any(Char::isLetter) && !button.chooses && !namesLanguage(says) && button.type != "reset" &&
            says.trim { !it.isLetter() } !in BACK && GOING_BACK.none { Keywords.containsPhrase(button.text, it) } &&
            !Keywords.containsStem(words, NOT_SENDING) && (!Keywords.containsStem(words, RESET) || Keywords.containsStem(words, RENEWED)) &&
            FormClassifier.buttonKind(words).let { it !in DECIDING || it == ActionKind.APPROVE }
    }

    /** "Təsdiqlə" beside a comment approves a thing; what else it may mean is told by [Confirmations]. */
    private fun isOwn(
        button: ScannedButton,
        fields: List<ScannedField>,
    ): Boolean {
        val words = listOfNotNull(button.testId, button.id, button.name, button.text).joinToString(" ")
        return FormClassifier.buttonKind(words) != ActionKind.APPROVE || Confirmations.isOwn(button.text, fields)
    }

    /**
     * What [button] sends of the nearest part of the page around it. A heading or a line after another of the [senders]
     * begins the next form of the same part; headings between the fields of one button split nothing.
     */
    private fun fieldsOf(
        button: ScannedButton,
        fields: List<ScannedField>,
        senders: List<ScannedButton>,
    ): List<ScannedField>? {
        val place = button.place ?: return null
        for (part in place.around.asReversed()) {
            val own = fields.filter { part in it.place?.around.orEmpty() }
            if (own.isEmpty()) continue
            val others = senders.mapNotNull { it.place }.filter { part in it.around && it.order != place.order }
            val from = others.filter { it.order < place.order && it.section < place.section }.maxOfOrNull { it.order } ?: 0
            val (before, after) = own.filter { orderOf(it) > from }.partition { orderOf(it) < place.order }
            val ofNextForms = after.all { field -> sectionOf(field) > place.section && others.any { it.order > orderOf(field) } }
            val near = before.isNotEmpty() && place.section - sectionOf(before.last()) <= MAX_SECTIONS_BETWEEN
            return before.takeIf { near && ofNextForms }
        }
        return null
    }

    private fun orderOf(field: ScannedField) = field.place?.order ?: 0

    private fun sectionOf(field: ScannedField) = field.place?.section ?: 0
}
