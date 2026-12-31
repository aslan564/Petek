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

import az.petek.browser.domain.AboutOthers
import az.petek.browser.domain.RecordCandidate
import az.petek.browser.domain.WordMatching

/** A form that makes a new record, the page it stands on and, when it was seen, the page that lists such records. */
data class NewRecordForm(
    val page: PageModel,
    val form: FormModel,
    val submit: String,
    val list: String?,
    /** It adds a rule to a part of the settings ([NewRecordForms]): it comes empty, so no text is there to write over. */
    val rule: Boolean,
)

/**
 * The forms of a site model that make something a tester can name, find again and change (`record_checks`): one per kind of
 * record, however many pages show the same form. What signs up, searches, writes to somebody, gives rights, moves money or
 * belongs to the owner ([NotOurs]) is none of them.
 */
object NewRecordForms {
    /**
     * Those first that a tester can follow best: under the target's own path, on or behind a button of the page that lists such
     * things, with a list elsewhere that leads to the record, on a page of their own (`/items/new`), near the target, with a field
     * that names the record; more fields only break a tie. A second form of one area of the site waits until every area had one.
     * Pages for those who run the site are left out, except where the owner's instructions ([area]) give their address.
     */
    fun of(
        model: SiteModel,
        area: AskedArea = AskedArea.of(null, model.target),
    ): List<NewRecordForm> {
        val target = segments(model.target.path.orEmpty())
        val found =
            candidates(model, area)
                .filter { about(model, it) == null }
                .sortedWith(
                    compareByDescending<NewRecordForm> { segments(it.page.urlPattern).take(target.size) == target }
                        .thenByDescending { it.form.opener != null || it.page.table || listsItself(model, it.page) }
                        .thenByDescending { it.list != null || it.page.lists.isNotEmpty() }
                        .thenByDescending { segments(it.page.urlPattern).lastOrNull()?.let(::isVerb) == true }
                        .thenBy { distance(segments(it.page.urlPattern), target) }
                        .thenByDescending { it.form.fields.any { field -> CALLED.containsMatchIn("${field.label} ${field.name}") } }
                        .thenByDescending { it.form.fields.size },
                )
        val kinds = mutableListOf<NewRecordForm>()
        for (form in found) if (kinds.none { sameKind(it, form) }) kinds += form
        val firsts = kinds.distinctBy { resourceOf(it.page) }
        return firsts + (kinds - firsts.toSet())
    }

    /** The forms that look like one for a new record but are none to try things on, with the reason ([AboutOthers]). */
    fun leftAlone(
        model: SiteModel,
        area: AskedArea = AskedArea.of(null, model.target),
    ): List<Pair<NewRecordForm, String>> = candidates(model, area).mapNotNull { form -> about(model, form)?.let { form to it } }

    private fun candidates(
        model: SiteModel,
        area: AskedArea,
    ): List<NewRecordForm> =
        model.pages
            .filter(area::mayWorkOn)
            .flatMap { page -> page.forms.mapNotNull { form -> found(model, page, form, area) } }

    /** What the things of [page] are, by its address without the word for making and what follows it. */
    private fun resourceOf(page: PageModel): List<String> = segments(page.urlPattern).takeWhile { !isVerb(it) && !it.startsWith('_') }

    private fun segments(path: String): List<String> = path.split('/', '#').filter { it.isNotEmpty() }

    private fun distance(
        page: List<String>,
        target: List<String>,
    ): Int = page.size + target.size - 2 * page.zip(target).takeWhile { (one, other) -> one == other }.size

    /**
     * Whether two forms make the same kind of record. The address alone does not say so, as every form of an app drawn by a script
     * may have the same one, or none that is known: such forms are one only on pages of the same things, or when no page is for
     * making and all else is the same (a small form every page shows). Else the fields of one must be among the other's. A form
     * whose address goes on after the word for making (`/files/new/main`, `/files/new/docs/readme`) is one form in many places.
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
        if (path == otherPath) {
            val alike = if (path == null) fields == others else fields.containsAll(others) || others.containsAll(fields)
            val saysNothing = path == null || path == "/"
            return alike && (!saysNothing || resourceOf(one.page) == resourceOf(other.page) || isEverywhere(one, other, fields == others))
        }
        if (path == null || otherPath == null || fields != others || one.submit != other.submit) return false
        val made = madeUnder(path)
        return made != null && made == madeUnder(otherPath)
    }

    private fun isEverywhere(
        one: NewRecordForm,
        other: NewRecordForm,
        sameFields: Boolean,
    ): Boolean =
        sameFields && one.submit == other.submit && one.form.opener == other.form.opener &&
            listOf(one, other).none { form -> segments(form.page.urlPattern).any(::isVerb) }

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
        area: AskedArea,
    ): NewRecordForm? {
        val submit = form.submitSelector ?: return null
        val action = model.actions.firstOrNull { it.pageId == page.id && it.selector == submit }
        val name = action?.name.orEmpty()
        val rule =
            addsARule(page, form, area) && isKeptInAList(page, form, name) &&
                !MaySend.decides(form.kind, form.purpose, form.actionPath.orEmpty(), name)
        val leftAlone =
            !(form.kind == ActionKind.CREATE || rule) ||
                MaySend.refusal(form, page.urlPattern, page.reachableBy, name, action?.httpPath.orEmpty()) != null ||
                FormClassifier.READING_FORMS.any { form.purpose.startsWith(it) } ||
                form.fields.any { it.type == "password" || (it.type == "file" && it.required) } || form.fields.none(::names)
        return if (leftAlone) null else NewRecordForm(page, form, submit, listing(model, page, form), rule)
    }

    /**
     * A part of the settings that keeps a list of its own (`/settings/tags`), where the owner asked for that address: its form
     * comes empty and wants a text, whatever kind its button was taken for ("Save rule", "Protect tag"). A form that shows what is set holds texts.
     */
    private fun addsARule(
        page: PageModel,
        form: FormModel,
        area: AskedArea,
    ): Boolean {
        val under = settingsOf(page)
        val letsIn =
            under.any { part ->
                LETS_IN_BY_WORD.containsMatchIn(part.replace(JOINED, "")) ||
                    WordMatching.words(part).any { it in LETS_IN }
            }
        return under.isNotEmpty() && !letsIn && area.covers(page.urlPattern) &&
            form.kind in setOf(ActionKind.CREATE, ActionKind.UPDATE, ActionKind.SUBMIT, ActionKind.OTHER) &&
            form.fields.any { it.required && names(it) } && form.fields.none { it.prefilled }
    }

    /**
     * "Save rule", "Protect tag", `/settings/labels`: a form is let in among the settings only by what lists of rules keep, said by
     * its button, its address or a pattern it asks for; and never when its button makes a key.
     */
    private fun isKeptInAList(
        page: PageModel,
        form: FormModel,
        button: String,
    ): Boolean {
        val said = button.ifBlank { form.purpose }
        val asked = form.fields.filter { it.required }.map { "${it.label} ${it.name}" }
        return listOf(said, form.opener.orEmpty()).none { LETS_IN_BY_WORD.containsMatchIn(it) } &&
            ((settingsOf(page) + said).any { WordMatching.containsStem(it, KEPT) } || asked.any { WordMatching.containsStem(it, PATTERNS) })
    }

    /** The parts of the address of [page] below its settings: `tags` of `/shop/settings/tags`. */
    private fun settingsOf(page: PageModel): List<String> =
        page.urlPattern
            .split('/')
            .dropWhile { !it.equals("settings", ignoreCase = true) }
            .drop(1)
            .map { it.replace(GLUED, "-") }

    /** What `record_checks` asks of the page itself before it sends anything, asked of the model. */
    private fun about(
        model: SiteModel,
        candidate: NewRecordForm,
    ): String? {
        val (page, form, submit, list, rule) = candidate

        // A rule is added to a list of its own, which stands among the settings.
        fun place(path: String) = if (rule) path.replace("/settings/", "/") else path
        val name = model.actions.firstOrNull { it.pageId == page.id && it.selector == submit }?.name
        return AboutOthers.refusal(
            RecordCandidate(
                page = place(page.urlPattern),
                action = place(form.actionPath.orEmpty()),
                button = name.orEmpty(),
                says =
                    listOfNotNull(
                        form.purpose
                            .substringAfter(' ', "")
                            .removePrefix("form")
                            .ifBlank { null },
                        submit,
                    ),
                opener = form.opener.orEmpty(),
                fields = form.fields.map { RecordCandidate.Asked("${it.label} ${it.name}", it.type, it.label) },
                listed = rule || list != null,
            ),
        )
    }

    /** Whether [page] itself lists the things it makes: a page of one such thing stands under it. */
    private fun listsItself(
        model: SiteModel,
        page: PageModel,
    ): Boolean {
        val one = "${page.urlPattern.trimEnd('/', '#')}/${UrlPatterns.ID}"
        return segments(page.urlPattern).isNotEmpty() && (one in page.lists || model.pages.any { it.urlPattern == one })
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
        if (segments(records).isEmpty()) return null
        val plain = model.pages.filter { UrlPatterns.ID !in it.urlPattern && '{' !in it.urlPattern && it.id != page.id }
        val lists = plain.firstOrNull { "$records/${UrlPatterns.ID}" in it.lists } ?: plain.firstOrNull { it.urlPattern == records }
        return lists?.address ?: page.address.takeIf { listsItself(model, page) && !UrlPatterns.hasId(page.urlPattern) }
    }

    private val GLUED = Regex("(?<=[\\p{Ll}\\p{N}])(?=\\p{Lu})")
    private val JOINED = Regex("[-_]")
    private val PATTERNS = listOf("rule", "rules", "pattern", "qayda", "şablon", "правил", "шаблон", "kural", "desen")
    private val KEPT =
        PATTERNS + listOf("tag", "tags", "label", "teq", "teqlər", "etiket", "тег", "теги", "метка", "метки", "метку")

    /** Parts of words, as an address glues them (`apikeys`, `deployKeys`, `app-passwords`); one too many only leaves a form alone. */
    private val LETS_IN_BY_WORD =
        Regex(
            "key|pass|auth|token|secret|credential|saml|sso|ldap|2fa|mfa|factor|account|bank|payout|payment|billing|card|" +
                "firewall|allowlist|whitelist|denylist|blocklist|blacklist|automation|forward|integration|" +
                "açar|parol|şifrə|ключ|парол|anahtar|şifre",
            RegexOption.IGNORE_CASE,
        )

    /** Whole words of an address: what lets somebody or something in, sends something out, or is not the tester's to change. */
    private val LETS_IN =
        setOf(
            "ip",
            "network",
            "networks",
            "cors",
            "proxy",
            "routing",
            "sharing",
            "manager",
            "collaboration",
            "collaborators",
            "security",
            "access",
            "applications",
            "profile",
            "variables",
        ) +
            setOf(
                "ssh",
                "deploy",
                "hooks",
                "webhooks",
                "redirects",
                "domains",
                "blocked",
                "bans",
                "actions",
                "runners",
            ) +
            setOf(
                "email",
                "emails",
                "notifications",
                "members",
                "users",
                "teams",
                "roles",
                "permissions",
                "api",
                "developer",
                "developers",
            )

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
