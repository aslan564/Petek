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

/** A form that makes a new record, the page it stands on and, when it was seen, the page that lists such records. */
data class NewRecordForm(
    val page: PageModel,
    val form: FormModel,
    val submit: String,
    val list: String?,
)

/**
 * The forms of a site model that make something a tester can name, find again and change (`record_checks`): one per kind of
 * record, however many pages show the same form. What signs up, searches, writes to somebody, gives rights, moves money or
 * belongs to the owner ([NotOurs]) is none of them.
 */
object NewRecordForms {
    fun of(model: SiteModel): List<NewRecordForm> =
        model.pages
            .flatMap { page -> page.forms.mapNotNull { form -> found(model, page, form) } }
            // A page of its own (`/items/new`) says more about the form than one that shows it beside a list.
            .sortedByDescending { it.form.fields.size }
            .distinctBy { it.form.actionPath ?: it.form.fields.map(FieldModel::key) }

    private fun found(
        model: SiteModel,
        page: PageModel,
        form: FormModel,
    ): NewRecordForm? {
        val submit = form.submitSelector ?: return null
        val says = arrayOf(form.purpose, submit, form.actionPath.orEmpty(), form.opener.orEmpty())
        val leftAlone =
            form.kind != ActionKind.CREATE || LinkPolicy.isAdminPage(page.urlPattern) || LinkPolicy.looksIrreversible(*says) ||
                FormClassifier.READING_FORMS.any { form.purpose.startsWith(it) } || NotOurs.reason(form, page.urlPattern) != null ||
                form.fields.any { it.type == "password" || (it.type == "file" && it.required) } || form.fields.none(::names) ||
                Keywords.fold(Keywords.readable("${page.urlPattern}/${form.actionPath.orEmpty()}")).split('/').any { it in ABOUT_OTHERS }
        return if (leftAlone) null else NewRecordForm(page, form, submit, listing(model, page, form))
    }

    /** A line of text somebody could call the record by; an address or a number is none. */
    private fun names(field: FieldModel): Boolean =
        (field.type == "text" || field.type == "textarea") && !field.prefilled &&
            !NOT_A_NAME.containsMatchIn("${field.label} ${field.name}")

    private fun listing(
        model: SiteModel,
        page: PageModel,
        form: FormModel,
    ): String? {
        val records =
            form.actionPath
                ?.trimEnd('/')
                ?.removeSuffix("/new")
                ?.removeSuffix("/create") ?: return null
        val plain = model.pages.filter { UrlPatterns.ID !in it.urlPattern && '{' !in it.urlPattern && it.id != page.id }
        val lists = plain.firstOrNull { "$records/${UrlPatterns.ID}" in it.lists } ?: plain.firstOrNull { it.urlPattern == records }
        return lists?.urlPattern
    }

    private val ABOUT_OTHERS =
        setOf("users", "members", "accounts", "roles", "permissions", "invitations", "invites", "invite", "webhooks", "hooks") +
            setOf("payments", "payment", "checkout", "transfers", "billing", "tokens", "api-keys", "messages", "emails", "contact") +
            setOf("feedback", "subscribe", "newsletter") +
            setOf("istifadeciler", "uzvler", "rollar", "icazeler", "devetler", "odenisler", "odenis", "kocurmeler", "mesajlar", "elaqe") +
            setOf("пользователи", "участники", "роли", "приглашения", "платежи", "оплата", "переводы", "сообщения", "контакты") +
            setOf("kullanicilar", "uyeler", "roller", "izinler", "davetler", "odemeler", "odeme", "transferler", "iletisim", "abonelik")
    private val NOT_A_NAME =
        Regex(
            "e-?mail|phone|telefon|address|ünvan|adres|адрес|\\burl\\b|price|amount|quantity|qiymət|məbləğ|say[ıi]?(?!\\p{L})|fiyat|tutar|miktar|adet|e-?poçt|e-?posta|количеств|сумма|почта|телефон|цена",
            RegexOption.IGNORE_CASE,
        )
}
