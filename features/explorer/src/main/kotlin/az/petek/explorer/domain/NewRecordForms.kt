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

import az.petek.campaign.domain.AboutOthers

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
    /**
     * Those first that a tester can follow best: under the target's own path, with a list that leads to the record, on a page of
     * their own (`/items/new`), near the target, with a field that names the record. More fields only break a tie.
     */
    fun of(model: SiteModel): List<NewRecordForm> {
        val target = segments(model.target.path.orEmpty())
        val found =
            model.pages
                .flatMap { page -> page.forms.mapNotNull { form -> found(model, page, form) } }
                .sortedWith(
                    compareByDescending<NewRecordForm> { segments(it.page.urlPattern).take(target.size) == target }
                        .thenByDescending { it.list != null || it.page.lists.isNotEmpty() }
                        .thenByDescending { segments(it.page.urlPattern).lastOrNull()?.let(::isVerb) == true }
                        .thenBy { distance(segments(it.page.urlPattern), target) }
                        .thenByDescending { it.form.fields.any { field -> CALLED.containsMatchIn("${field.label} ${field.name}") } }
                        .thenByDescending { it.form.fields.size },
                )
        val kinds = mutableListOf<NewRecordForm>()
        for (form in found) if (kinds.none { sameKind(it, form) }) kinds += form
        return kinds
    }

    private fun segments(path: String): List<String> = path.split('/', '#').filter { it.isNotEmpty() }

    private fun distance(
        page: List<String>,
        target: List<String>,
    ): Int = page.size + target.size - 2 * page.zip(target).takeWhile { (one, other) -> one == other }.size

    /**
     * Whether two forms make the same kind of record. The address alone does not say so, as every form of an app drawn by a script
     * may have the same one: the fields of one must be among the other's. A form whose address goes on after the word for making
     * (`/files/new/main`, `/files/new/docs/readme`) is one form in many places.
     */
    private fun sameKind(
        one: NewRecordForm,
        other: NewRecordForm,
    ): Boolean {
        val fields =
            one.form.fields
                .map(FieldModel::key)
                .toSet()
        val others =
            other.form.fields
                .map(FieldModel::key)
                .toSet()
        val path = one.form.actionPath
        val otherPath = other.form.actionPath
        if (path == otherPath) return if (path == null) fields == others else fields.containsAll(others) || others.containsAll(fields)
        if (path == null || otherPath == null || fields != others || one.submit != other.submit) return false
        val made = madeUnder(path)
        return made != null && made == madeUnder(otherPath)
    }

    /** The part of [path] up to its word for making, when it goes on after it. */
    private fun madeUnder(path: String): List<String>? {
        val segments = segments(path)
        val at = segments.indexOfFirst { isVerb(it) || it.startsWith('_') }
        return if (at in 0 until segments.lastIndex) segments.take(at + 1) else null
    }

    private fun isVerb(segment: String): Boolean = Keywords.fold(Keywords.readable(segment)).trim('_') in Resources.VERB_SEGMENTS

    private fun found(
        model: SiteModel,
        page: PageModel,
        form: FormModel,
    ): NewRecordForm? {
        val submit = form.submitSelector ?: return null
        val action = model.actions.firstOrNull { it.pageId == page.id && it.selector == submit }
        val name = action?.name.orEmpty()
        val leftAlone =
            form.kind != ActionKind.CREATE || LinkPolicy.isAdminPage(page.urlPattern) ||
                MaySend.refusal(form, page.urlPattern, page.reachableBy, name, action?.httpPath.orEmpty()) != null ||
                FormClassifier.READING_FORMS.any { form.purpose.startsWith(it) } ||
                form.fields.any { it.type == "password" || (it.type == "file" && it.required) } || form.fields.none(::names) ||
                AboutOthers.page(page.urlPattern) || AboutOthers.page(form.actionPath.orEmpty()) ||
                AboutOthers.button(form.purpose, name, submit, form.opener.orEmpty())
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
            // A form a script sends has no address of its own, or that of the app.
            (form.actionPath?.takeIf { it != "/" } ?: page.urlPattern)
                .trimEnd('/')
                .removeSuffix("/new")
                .removeSuffix("/create")
        val plain = model.pages.filter { UrlPatterns.ID !in it.urlPattern && '{' !in it.urlPattern && it.id != page.id }
        val lists = plain.firstOrNull { "$records/${UrlPatterns.ID}" in it.lists } ?: plain.firstOrNull { it.urlPattern == records }
        return lists?.address
    }

    /** What a thing is called by, in the words forms use for it. */
    private val CALLED =
        Regex(
            "(?<!\\p{L})(?:name|title|subject|ad|adı|başlıq|başlığı|mövzu|название|наименование|заголовок|тема|başlık|konu|isim)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    private val NOT_A_NAME =
        Regex(
            "e-?mail|phone|telefon|address|ünvan|adres|адрес|\\burl\\b|price|amount|quantity|qiymət|məbləğ|say[ıi]?(?!\\p{L})|fiyat|tutar|miktar|adet|e-?poçt|e-?posta|количеств|сумма|почта|телефон|цена",
            RegexOption.IGNORE_CASE,
        )
}
