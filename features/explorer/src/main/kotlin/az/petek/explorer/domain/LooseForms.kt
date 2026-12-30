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
 * The forms of a page that is built without `<form>`, as many single-page apps are: a button sends the fields of the
 * nearest part of the page around it that has any, when it stands after them. So a payment and a card limit on one page
 * are two forms, not one form with all of the page's fields and its last button.
 *
 * A button that says it does something else (cancel, delete, show the password, sign out, another language), or says nothing in words, sends no form.
 * Of two buttons around the same fields the first one sends them. A part that only joins the fields of several forms has a
 * button of the page's own, and one whose fields are a part of a bigger form's is a helper beside a field.
 */
object LooseForms {
    private const val MAX_FORMS = 10
    private val NOT_SENDING =
        setOf(
            "cancel",
            "back",
            "close",
            "clear",
            "reset",
            "delete",
            "remove",
            "show",
            "hide",
            "toggle",
            "logout",
            "signout",
            "menu",
            "ləğv",
            "geri",
            "bağla!",
            "təmizlə",
            "sil",
            "göstər",
            "gizlət",
            "çıxış",
            "sıfırla",
            "отмена",
            "отменить",
            "сбросить",
            "назад",
            "закрыть",
            "очистить",
            "удалить",
            "показать",
            "скрыть",
            "выйти",
            "выход",
            "меню",
            "iptal",
            "vazgeç",
            "kapat",
            "temizle",
            "kaldır!",
            "göster",
            "gizle",
            "çıkış",
            "menü",
        )

    /** Said by a button that does send, though a word of it alone would not: "Geri bildirim" is feedback, "geri" is back. */
    private val SENDING = Regex("geri bildirim", RegexOption.IGNORE_CASE)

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
        val groups =
            buttons
                .mapNotNull { button -> fieldsOf(button, fields)?.takeIf { maySend(button, it) }?.let { it to button } }
                .distinctBy { it.first }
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

    /** Whether [own] is nothing but the fields of several other groups together. */
    private fun joins(
        own: List<ScannedField>,
        groups: List<List<ScannedField>>,
    ): Boolean {
        val inner = groups.filter { it.size < own.size && own.containsAll(it) }
        return inner.size > 1 && inner.flatten().toSet() == own.toSet()
    }

    /** "Təsdiqlə" beside a comment approves a thing; beside the code of an e-mail it sends that code. */
    private fun maySend(
        button: ScannedButton,
        fields: List<ScannedField>,
    ): Boolean {
        val words = listOfNotNull(button.testId, button.id, button.name, button.text).joinToString(" ")
        val says = Keywords.fold(button.text.trim())
        // "↑", "+" and "×" move the page or a number; a button that sends says so in words.
        return says.any(Char::isLetter) && says !in LANGUAGES && button.type != "reset" &&
            !Keywords.containsStem(SENDING.replace(words, ""), NOT_SENDING) &&
            FormClassifier.buttonKind(words).let { kind ->
                kind !in DECIDING || (kind == ActionKind.APPROVE && fields.any(FormClassifier::asksForCode))
            }
    }

    private fun fieldsOf(
        button: ScannedButton,
        fields: List<ScannedField>,
    ): List<ScannedField>? {
        val place = button.place ?: return null
        for (part in place.around.asReversed()) {
            val own = fields.filter { part in it.place?.around.orEmpty() }
            if (own.isEmpty()) continue
            return own.takeIf { all -> all.all { (it.place?.order ?: 0) < place.order } }
        }
        return null
    }
}
