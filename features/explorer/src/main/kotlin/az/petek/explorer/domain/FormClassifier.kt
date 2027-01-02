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
import az.petek.browser.domain.FieldExample
import az.petek.browser.domain.FieldWords

/**
 * Classifies a form (or a lone button) by code from its test ids, ids, names, button texts, method and action path, in
 * English, Azerbaijani, Russian and Turkish; every list holds its words in this order, compared [Keywords.fold]ed. The
 * rules favour caution, because [ActionKind.CREATE] is what the trial touch may submit:
 * a form with editable fields is never taken for an approval (the e-mail code form's button also says "Təsdiqlə"),
 * anything that looks like logging out or posts to another site is [ActionKind.OTHER], a form sent with the DELETE
 * method is [ActionKind.DELETE], and sign-up and sign-in forms stay [ActionKind.REGISTER]/[ActionKind.LOGIN] also
 * without a password field (magic links, invitation codes).
 */
object FormClassifier {
    /** Fields that take one kind of value only, by their name or label. */
    val SHAPED =
        Regex(
            "amount|\\bsuma?\\b|price|quantity|\\bqty\\b|\\bage\\b|income|salary|\\bdate\\b|e-?mail|phone|\\biban\\b|" +
                "card ?(no|number)|\\bcvv|\\bcvc|\\bzip\\b|postcode|\\bcnp\\b|\\bssn\\b|məbləğ|qiymət|miqdar|tarix|telefon|e-?poçt|" +
                "сумма|цена|количеств|дата|почта|телефон|возраст|tutar|fiyat|miktar|tarih|e-?posta|posta kodu",
            RegexOption.IGNORE_CASE,
        )

    private val LOGOUT =
        setOf(
            "logout",
            "logoff",
            "signout",
            "çıxış",
            "çıxmaq",
            "выйти",
            "çıkış",
        )
    private val LOGOUT_PHRASES = listOf("log out", "sign out", "log off", "hesabdan çıx", "выход", "oturumu kapat", "çıx", "çık")
    private val DELETE = EndingWords.DELETES
    private val APPROVE =
        setOf(
            "approve",
            "accept",
            "təsdiq",
            "təsdiqlə",
            "qəbul",
            "одобрить",
            "утвердить",
            "принять",
            "подтвердить",
            "onay",
            "onayla",
            "kabul",
        )
    private val REJECT =
        setOf(
            "reject",
            "decline",
            "deny",
            "rədd",
            "imtina",
            "отклонить",
            "отказать",
            "reddet",
        )
    private val ASSIGN =
        setOf(
            "assign",
            "reassign",
            "təyin",
            "назначить",
            "переназначить",
            "görevlendir",
            "atama",
        )

    /** The verbs of [APPROVE], [REJECT] and [ASSIGN] as whole words: "Add assignment" and `/approvals` decide nothing. */
    private val DECIDE = (APPROVE + REJECT + ASSIGN + setOf("ata", "təsdiqləyin", "onaylayın", "reddedin")).map { "$it!" }

    /** A button that does less than the form can: it keeps a draft, shows it first or goes on to the next one. */
    private val LIMITED =
        setOf("only!", "draft", "preview", "another", "qaralama", "yalnız", "ancaq!", "önizlə", "başqa!", "черновик", "только!") +
            setOf("предпросмотр", "предварительн", "еще!", "taslak", "sadece!", "önizle", "başka!")
    private val UPDATE =
        setOf(
            "update",
            "edit",
            "save",
            "progress",
            "status",
            "start",
            "reopen",
            "resolve",
            "rename",
            "icra",
            "icraya",
            "yadda",
            "saxla",
            "dəyiş",
            "düzəliş",
            "redaktə",
            "yenilə",
            "başla!",
            "обновить",
            "изменить",
            "редактир",
            "сохранить",
            "статус",
            "начать",
            "возобновить",
            "переименовать",
            "güncelle",
            "düzenle",
            "değiştir",
            "kaydet",
            "başlat",
        ) + EndingWords.CLOSES
    private val CREATE =
        setOf(
            "create",
            "new",
            "add",
            "post",
            "publish",
            "send",
            "submit",
            "compose",
            "write",
            "yarat",
            "əlavə",
            "dərc",
            "göndər",
            "yeni",
            "yaz",
            "создать",
            "добавить",
            "новый",
            "новая",
            "новое",
            "отправить",
            "опубликовать",
            "написать",
            "oluştur",
            "ekle",
            "gönder",
            "yayınla!",
            "paylaş",
        )
    private val LOGIN =
        setOf(
            "login",
            "signin",
            "daxil",
            "войти",
            "вход",
            "авториз",
            "giriş",
            "oturum",
        )
    private val REGISTER =
        setOf(
            "register",
            "signup",
            "join",
            "invite",
            "registration",
            "qeydiyyat",
            "qoşul",
            "dəvət",
            "регистрация",
            "зарегистр",
            "пригласить",
            "присоединиться",
            "kaydol",
            "davet",
            "katıl!",
        )

    /**
     * Sign-up and sign-in words that hold without a password field. Narrower than [REGISTER]/[LOGIN]: an admin's
     * "invite" form creates an invitation, and `daxil et` (enter data) is not `daxil ol` (sign in).
     */
    private val PASSWORDLESS_REGISTER =
        setOf(
            "register",
            "signup",
            "registration",
            "join",
            "qeydiyyat",
            "qoşul",
            "регистрация",
            "зарегистр",
            "присоединиться",
            "kaydol",
            "katıl!",
        )
    private val PASSWORDLESS_REGISTER_PHRASES =
        listOf(
            "sign up",
            "kayıt ol",
            "üye ol",
            "hesap oluştur",
            "hesab yarat",
            "создать аккаунт",
        )
    private val PASSWORDLESS_LOGIN =
        setOf(
            "login",
            "signin",
            "войти",
        )
    private val PASSWORDLESS_LOGIN_PHRASES =
        listOf(
            "log in",
            "sign in",
            "daxil ol",
            "giriş yap",
            "oturum aç",
        )
    private val VERIFY =
        setOf(
            "verify",
            "verification",
            "code",
            "otp",
            "confirm",
            "təsdiq",
            "kod",
            "подтверд",
            "код",
            "проверить",
            "doğrula",
            "onayla",
        )
    private val SEARCH =
        setOf(
            "search",
            "find",
            "filter",
            "query",
            "axtar",
            "axtarış",
            "süzgəc",
            "поиск",
            "найти",
            "искать",
            "фильтр",
            "ara",
            "arama",
            "filtre",
        )
    private val CODE_FIELDS =
        setOf(
            "code",
            "otp",
            "token",
            "pin",
            "kod",
            "код",
        )

    private val SAVING =
        setOf(
            "add",
            "save",
            "update",
            "edit",
            "əlavə",
            "yadda",
            "saxla",
            "yenilə",
            "redaktə",
            "добавить",
            "сохранить",
            "обновить",
            "изменить",
            "ekle",
            "kaydet",
            "güncelle",
            "düzenle",
        )
    private val ACCOUNT =
        setOf(
            "account",
            "user",
            "member",
            "profile",
            "hesab",
            "istifadəçi",
            "üzv",
            "profil",
            "аккаунт",
            "пользовател",
            "профил",
            "учетн",
            "участник",
            "hesap",
            "hesabı",
            "kullanıcı",
            "üye",
        )

    /** A search reads; a form a script sends names no method. */
    private val SEARCH_WORDS = SEARCH.map(Keywords::fold).toSet()
    private const val SHORT_WORD = 5
    private val NO_LETTER = Regex("[^\\p{L}]+")
    private val SEARCH_METHODS = setOf("GET", "")
    private val SEARCH_FIELDS = setOf("q", "search", "query", "s")

    /** How the purpose of a form begins that saves nothing of the user's own: a search, a code from an e-mail, signing out. */
    val READING_FORMS = listOf("search form", "verification form", "logout form")

    /** A kind and a short human purpose, e.g. `LOGIN` and `login form 'Daxil ol'`. */
    data class Classification(
        val kind: ActionKind,
        val purpose: String,
    )

    /**
     * [actionPattern] is the generalised same-site path the form is sent to; [offSite] says it is sent to another
     * origin (then the form is [ActionKind.OTHER] whatever it says). [ScannedForm.method] is taken as the method that
     * is really sent, `_method` overrides included.
     */
    fun classify(
        form: ScannedForm,
        actionPattern: String?,
        offSite: Boolean = false,
    ): Classification {
        val submit = submitOf(form)
        val label = submit?.text?.takeIf { it.isNotBlank() }
        if (offSite) {
            val purpose = label?.let { "form '$it' sent to another site" } ?: "form sent to another site"
            return Classification(ActionKind.OTHER, purpose)
        }
        val words =
            listOfNotNull(form.testId, form.id, actionPattern, label, submit?.testId, submit?.id, submit?.name)
                .joinToString(" ")
        val editable = form.fields.filter { it.type !in setOf("checkbox", "radio") }
        val kind =
            when {
                form.fields.any { it.type == "password" } -> passwordForm(words, form, editable, actionPattern)
                else -> kindOf(words, editable, form, actionPattern)
            }
        val noun =
            when {
                kind == ActionKind.OTHER && leaves(words) -> "logout"
                kind == ActionKind.SUBMIT && isVerification(words, editable) -> "verification"
                kind == ActionKind.SUBMIT && isSearch(words, editable, form) -> "search"
                else -> kind.name.lowercase()
            }
        return Classification(kind, if (label != null) "$noun form '$label'" else "$noun form")
    }

    /** Whether a button that says [words] approves, rejects or hands on something. */
    fun decides(words: String): Boolean = Keywords.containsStem(words, DECIDE)

    /**
     * The button of [buttons] a form is meant to be sent by: the one the page marks as its main one, else the first, as the
     * browser itself takes on Enter; one that saves a draft only, or cancels, is passed over when another can be had.
     */
    fun mainButton(buttons: List<ScannedButton>): ScannedButton? {
        val whole =
            buttons.filter { button ->
                val says = button.text.ifBlank { listOfNotNull(button.testId, button.id, button.name).joinToString(" ") }
                !Keywords.containsStem(says, LIMITED) && !Keywords.containsStem(says, DELETE) && !EndingWords.cancelsAnything(says)
            }
        val first = buttons.firstOrNull()
        return whole.firstOrNull { it.primary } ?: first?.takeIf { it in whole }
            ?: whole.firstOrNull { Keywords.containsStem(it.text, CREATE + SAVING) } ?: whole.firstOrNull() ?: first
    }

    /** The button [form] is sent by ([mainButton]). */
    fun submitOf(form: ScannedForm): ScannedButton? =
        mainButton(form.buttons.filter { it.type == "submit" || it.type == "image" }) ?: form.buttons.firstOrNull()

    /** Signing out; its short words count alone only, as `выходные` (the weekend) and `çıkarma` begin like them. */
    private fun leaves(words: String): Boolean =
        Keywords.containsStem(words, LOGOUT) || LOGOUT_PHRASES.any { Keywords.containsPhrase(words, it) }

    /** Kind of a button outside any form, or null when its words say nothing about what it does. */
    fun buttonKind(words: String): ActionKind? =
        when {
            leaves(words) -> ActionKind.OTHER
            Keywords.containsStem(words, DELETE) -> ActionKind.DELETE
            Keywords.containsStem(words, APPROVE) -> ActionKind.APPROVE
            Keywords.containsStem(words, REJECT) -> ActionKind.REJECT
            Keywords.containsStem(words, ASSIGN) -> ActionKind.ASSIGN
            Keywords.containsStem(words, CREATE) -> ActionKind.CREATE
            Keywords.containsStem(words, UPDATE) -> ActionKind.UPDATE
            else -> null
        }

    /**
     * A form with a password field is a sign-in or a sign-up, unless it says otherwise: a webhook's secret or the password
     * of a mirror is a field of an ordinary form ([savesSettings]), nobody signs in to delete something, and new passwords
     * alone change the account's own, which no test may do.
     */
    private fun passwordForm(
        words: String,
        form: ScannedForm,
        editable: List<ScannedField>,
        actionPattern: String?,
    ): ActionKind =
        when {
            Keywords.containsStem(words, DELETE) -> ActionKind.DELETE

            editable.size > 1 && editable.all { it.type == "password" } -> ActionKind.OTHER

            Keywords.containsStem(words, REGISTER) || isPasswordlessSignUp(words) -> ActionKind.REGISTER

            Keywords.containsStem(words, LOGIN) -> ActionKind.LOGIN

            // e-mail + password (+ the password itself) is a sign-in; more fields ask for a new account.
            editable.size <= 2 -> ActionKind.LOGIN

            savesSettings(form, editable) -> kindOf(words, editable, form, actionPattern)

            else -> ActionKind.REGISTER
        }

    /** The button adds or saves a thing, none of its words speaks of an account, and only one password is asked for. */
    private fun savesSettings(
        form: ScannedForm,
        editable: List<ScannedField>,
    ): Boolean {
        val button = submitOf(form) ?: return false
        val says = listOfNotNull(form.testId, form.id, button.text, button.testId, button.id, button.name).joinToString(" ")
        return editable.count { it.type == "password" } == 1 && Keywords.containsStem(says, SAVING) && !Keywords.containsStem(says, ACCOUNT)
    }

    private fun kindOf(
        words: String,
        editable: List<ScannedField>,
        form: ScannedForm,
        actionPattern: String?,
    ): ActionKind {
        if (leaves(words)) return ActionKind.OTHER
        if (Keywords.containsStem(words, DELETE) || form.method == "DELETE") return ActionKind.DELETE
        if (editable.isEmpty() || editable.all { it.tag == "select" }) {
            buttonOnlyKind(words, editable)?.let { return it }
        }
        return when {
            isVerification(words, editable) -> ActionKind.SUBMIT
            isSearch(words, editable, form) -> ActionKind.SUBMIT
            isPasswordlessSignUp(words) -> ActionKind.REGISTER
            isPasswordlessSignIn(words) -> ActionKind.LOGIN
            Keywords.containsStem(words, ASSIGN) -> ActionKind.ASSIGN
            Keywords.containsStem(words, REJECT) -> ActionKind.REJECT
            Keywords.containsStem(words, UPDATE) && actionPattern?.let(UrlPatterns::hasId) == true -> ActionKind.UPDATE
            editable.isEmpty() -> ActionKind.SUBMIT
            Keywords.containsStem(words, CREATE) -> ActionKind.CREATE
            form.method == "POST" && actionPattern != null && !actionPattern.endsWith(UrlPatterns.ID) -> ActionKind.CREATE
            Keywords.containsStem(words, UPDATE) -> ActionKind.UPDATE
            else -> ActionKind.SUBMIT
        }
    }

    private fun isPasswordlessSignUp(words: String): Boolean =
        Keywords.containsStem(words, PASSWORDLESS_REGISTER) || PASSWORDLESS_REGISTER_PHRASES.any { Keywords.containsPhrase(words, it) }

    private fun isPasswordlessSignIn(words: String): Boolean =
        Keywords.containsStem(words, PASSWORDLESS_LOGIN) || PASSWORDLESS_LOGIN_PHRASES.any { Keywords.containsPhrase(words, it) }

    /** Forms that are just a button (and maybe a choice): approve, reject, assign, a status change. */
    private fun buttonOnlyKind(
        words: String,
        editable: List<ScannedField>,
    ): ActionKind? =
        when {
            Keywords.containsStem(words, APPROVE) -> ActionKind.APPROVE
            Keywords.containsStem(words, REJECT) -> ActionKind.REJECT
            Keywords.containsStem(words, ASSIGN) -> ActionKind.ASSIGN
            Keywords.containsStem(words, UPDATE) -> ActionKind.UPDATE
            editable.isEmpty() -> ActionKind.SUBMIT
            else -> null
        }

    private fun isVerification(
        words: String,
        editable: List<ScannedField>,
    ): Boolean =
        editable.isNotEmpty() &&
            editable.size <= 2 &&
            editable.any(::asksForCode) &&
            (Keywords.containsStem(words, VERIFY) || editable.size == 1)

    /** Whether [field] takes the code of an e-mail, a text message or an app. */
    fun asksForCode(field: ScannedField): Boolean =
        listOfNotNull(field.name, field.id, field.autocomplete).any { it.lowercase() in CODE_FIELDS || it == "one-time-code" }

    /** Whether [field] says itself that it searches. */
    fun searches(field: ScannedField): Boolean =
        field.type == "search" || field.name?.lowercase() in SEARCH_FIELDS ||
            listOfNotNull(
                field.label,
                field.ariaLabel,
                field.placeholder,
            ).any { Keywords.fold(it.trim()).split(NO_LETTER).first() in SEARCH_WORDS }

    /** Whether [button] may send a search: it says so, or says no more than "Go" or "OK". */
    fun searches(button: ScannedButton): Boolean {
        val words = listOfNotNull(button.testId, button.id, button.name, button.text).joinToString(" ")
        return Keywords.containsStem(words, SEARCH) || button.text.trim().length <= SHORT_WORD
    }

    private fun isSearch(
        words: String,
        editable: List<ScannedField>,
        form: ScannedForm,
    ): Boolean =
        editable.size == 1 &&
            (
                editable.single().type == "search" ||
                    editable.single().name?.lowercase() in SEARCH_FIELDS ||
                    (form.method in SEARCH_METHODS && Keywords.containsStem(words, SEARCH))
            )

    /** Whether a text of the tester's own fits the field: no amount, date, phone number, code or address of one kind. */
    fun takesText(field: FieldModel): Boolean =
        field.type in setOf("text", "textarea") && !SHAPED.containsMatchIn("${field.label} ${field.name}") &&
            !FieldWords.COUPON.containsMatchIn("${field.label} ${field.name}") && !FieldExample.takesNoText(field.example) &&
            // An input the page says nothing of may as well be a number of pieces.
            (field.type == "textarea" || (field.label + field.name + field.example).isNotBlank())
}
