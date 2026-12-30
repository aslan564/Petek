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

package az.petek.agent.application.runs

import az.petek.browser.domain.ClosedPageException
import az.petek.browser.domain.FormField
import az.petek.browser.domain.PageElement
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What stood in a field when the form was sent; [text] when it is one of the check's own texts. */
internal class TypedField(
    val field: FormField,
    val stood: String,
    val text: RecordText?,
)

/** A record `record_checks` made, what the site did with its form, and where the site shows it. */
internal class MadeRecord(
    name: RecordText,
    val typed: List<TypedField>,
    val result: FormResult,
    /** The full address the form led to. */
    val landed: String,
) {
    /** What it is called now. */
    var name: RecordText = name
        private set

    /** Every name it had, the newest first: a site may show the old one a while longer, or for ever. */
    val codes = mutableListOf(name.code)

    /** The address of the record's own page. */
    var own: String? = null

    /** The page that lists it, as [RunTrace.open] takes it. */
    var listed: String? = null

    /** The list links its name to [own]. */
    var linked = false

    /** The codes of its other texts, the newest first. */
    val others = typed.mapNotNullTo(mutableListOf()) { it.text?.code?.takeIf { code -> code != name.code } }

    /** A text that is not its name was changed. */
    fun retyped(to: RecordText) = others.add(0, to.code)

    fun renamed(to: RecordText) {
        name = to
        codes.add(0, to.code)
    }
}

/** The form a record is changed in: its button, the field that shows it is this record's, and all fields. */
internal class EditForm(
    val submit: String,
    val name: FormField,
    val fields: List<FormField>,
    /** [name] holds what the record is called; else the site keeps that for good, and [name] holds another text of it. */
    val named: Boolean,
)

/** Finds what `record_checks` made again: on the page its form led to, in the list, on its own page and in its edit form. */
internal class RecordPages(
    private val trace: RunTrace,
    private val form: String,
    private val submit: String,
    list: String?,
) {
    private val session get() = trace.runtime.session
    private val plainForm = form.substringBefore(RunTrace.PRESSED).substringBefore(RunTrace.PASSED)
    private val lists = listOfNotNull(list, parentOf(plainForm), plainForm).distinct()

    /** Looks for [record] until some page shows it: a site may save, or list, a while after it answered. */
    suspend fun find(record: MadeRecord): Boolean {
        repeat(FIND_ROUNDS) { round ->
            if (round > 0) delay(FIND_GAP)
            if (record.own == null && record.result.moved) look(record, record.landed, list = null)
            for (list in lists) if (record.listed == null) look(record, null, list)
            if (record.own != null || record.listed != null) return true
        }
        return false
    }

    /**
     * Whether [record] stands on the site although its form's answer reads like a refusal, or was not seen at all: one look at
     * where the form led and at the lists. Only its text counts, as a form that was turned down may keep what was typed. When every
     * request was refused there is nothing to look for.
     */
    suspend fun stands(record: MadeRecord): Boolean {
        val result = record.result
        if (!result.doubtful) return false
        if (result.moved && result.writes.none { it.status >= REFUSED_FROM }) look(record, record.landed, list = null, inText = true)
        for (list in lists) if (record.own == null && record.listed == null) look(record, null, list, inText = true)
        return record.own != null || record.listed != null
    }

    /** Whether the page about [record] says [code] after an edit whose answer, [result], says nothing clear. */
    suspend fun standsAs(
        record: MadeRecord,
        code: String,
        result: FormResult,
    ): Boolean = result.doubtful && openHome(record) && session.waitForText(code, SHOWN_WAIT).found

    /** In how many rows of its list [record] stands; null when the list cannot be read. */
    suspend fun rowsOf(record: MadeRecord): Int? {
        if (!openList(record) || !shows(record.name.code)) return null
        return session.rowsWith(record.name.first)?.rows
    }

    private suspend fun look(
        record: MadeRecord,
        address: String?,
        list: String?,
        inText: Boolean = false,
    ) {
        if (!opened { if (address != null) trace.openUrl(address) else trace.open(list!!) }) return
        val name = record.name.code
        if (!(if (inText) session.waitForText(name, SHOWN_WAIT).found else shows(name))) return
        val here = pathOf(session.currentUrl())
        val links = ownLinks(name)
        when {
            links.any { pathOf(it) != here } -> {
                record.listed = record.listed ?: list ?: address
                if (!record.linked) {
                    record.own = links.first { pathOf(it) != here }
                    record.linked = true
                }
            }

            list != null -> {
                if ((session.rowsWith(name)?.rows ?: 0) > 0) record.listed = list
            }

            else -> {
                record.own = record.own ?: address
            }
        }
    }

    fun isList(address: String): Boolean = pathOf(address).removePrefix(originOf(address)) in lists

    /** Whether the page shows [code] within a moment, in a text or in a field. */
    suspend fun shows(
        code: String,
        wait: Duration = SHOWN_WAIT,
    ): Boolean = session.waitForText(code, wait).found || elements().any { code in it.value.orEmpty().lowercase() }

    /** The addresses the page gives the thing whose name holds [code]; a "Delete <name>" is not one. */
    suspend fun ownLinks(code: String): List<String> {
        val site = originOf(session.currentUrl())
        return session
            .pageFacts()
            ?.links
            .orEmpty()
            .filter {
                it.text.contains(code, ignoreCase = true) && !NOT_ITS_PAGE.containsMatchIn(it.text) && originOf(it.url) == site &&
                    !ENDS.containsMatchIn(pathOf(it.url))
            }.map { it.url }
    }

    /** Runs [open]; false when the page is closed to testers. */
    private suspend fun opened(open: suspend () -> Unit): Boolean =
        try {
            open()
            true
        } catch (_: ClosedPageException) {
            false
        }

    /** What the site answered to the page [address], when it is opened; null when the browser cannot say. */
    suspend fun statusOf(address: String): Int? {
        val since = trace.now()
        if (!opened { trace.openUrl(address) }) return null
        return session.health(since, Duration.INFINITE).lastPage?.status
    }

    suspend fun openList(record: MadeRecord): Boolean {
        val list = record.listed ?: return false
        return opened { if (list.startsWith("/")) trace.open(list) else trace.openUrl(list) }
    }

    /** The list as it is before a record of its own is in it. */
    suspend fun openFirstList(): Boolean = lists.firstOrNull()?.let { list -> opened { trace.open(list) } } ?: false

    suspend fun openOwn(record: MadeRecord): Boolean {
        val own = record.own ?: return false
        return opened { trace.openUrl(own) }
    }

    /** What the page says once it shows [code], or once the wait for it is over. */
    suspend fun text(code: String): String {
        session.waitForText(code, SHOWN_WAIT)
        return session.snapshot().visibleText
    }

    /** Opens the page that is about [record] alone, or the list when it has none. */
    suspend fun openHome(record: MadeRecord): Boolean = if (record.own != null) openOwn(record) else openList(record)

    /**
     * The form [record] is changed in: on its own page, or behind the "Edit" of that page or of its row in the list. Only a form that holds the record's own
     * name is ever taken for it, so nothing else can be changed.
     */
    suspend fun edit(record: MadeRecord): EditForm? =
        (if (openHome(record)) editHere(record) else null)
            // What the list links the name to may show the record without a way to change it.
            ?: if (record.own != null && openList(record)) editHere(record) else null

    /** The same from the page that is open now. */
    suspend fun editHere(record: MadeRecord): EditForm? {
        val shown = record.codes.firstOrNull { shows(it) } ?: return null
        editForm(record)?.let { return it }
        if (!pressInRow(record, shown)) {
            // A link that holds what the record is called says more than one that only says "Edit": the page may list others.
            val address = editAddress { url -> record.codes.any { it in url.lowercase() } }
            if (address != null) {
                trace.openUrl(address)
            } else if (!pressEdit(record)) {
                val own = record.own?.takeUnless(::isList)?.let(::pathOf) ?: return null
                // A pencil without a name still says by its address what it opens.
                trace.openUrl(editAddress { pathOf(it).startsWith("$own/") } ?: return null)
            }
        }
        repeat(EDIT_LOOKS) {
            delay(EDIT_GAP)
            editForm(record)?.let { return it }
        }
        return null
    }

    /** Presses what is named as editing in the row that shows [shown]. */
    private suspend fun pressInRow(
        record: MadeRecord,
        shown: String,
    ): Boolean {
        if (isOwnPage(record)) return false
        // The innermost row alone: a column of a board holds the cards of others too.
        val row = "$ROWS:has-text(\"$shown\"):not(:has($ROWS:has-text(\"$shown\")))"
        val rows = ROW_OPENERS.map { "$row >> $it >> nth=0" }
        trace.click(rows.firstOrNull { session.isSelectorVisible(it) } ?: return false)
        return true
    }

    /** Presses what is named as editing on the page of [record] alone. */
    private suspend fun pressEdit(record: MadeRecord): Boolean {
        if (!isOwnPage(record)) return false
        val opener = elements().firstOrNull { it.role in PRESSED_ROLES && it.enabled && EDIT.matches(it.name.trim()) } ?: return false
        trace.paced("press '${opener.name}'") { session.click(opener.ref) }
        return true
    }

    /** Whether the open page is about [record] alone; a list that a form led back to is not. */
    private suspend fun isOwnPage(record: MadeRecord): Boolean {
        val here = session.currentUrl()
        return record.own?.let { pathOf(here) == pathOf(it) } == true && !isList(here)
    }

    /** The address of an edit form the open page links to, as far as [of] says that it is the record's. */
    private suspend fun editAddress(of: (String) -> Boolean): String? {
        val here = session.currentUrl()
        return session
            .pageFacts()
            ?.links
            .orEmpty()
            .map { it.url }
            .firstOrNull { originOf(it) == originOf(here) && EDITS.containsMatchIn(pathOf(it)) && of(it) }
    }

    /** The open form that holds what [record] is called, or, where that cannot be changed, another text typed into it. */
    private suspend fun editForm(record: MadeRecord): EditForm? {
        val buttons =
            elements()
                .filter { it.role == "button" && SAVE.containsMatchIn(it.name) && it.name.length <= MAX_BUTTON && '"' !in it.name }
                .map { "role=button[name=\"${it.name}\"]" }
        for (button in (listOf(submit) + buttons).distinct()) {
            if (!session.isSelectorVisible(button)) continue
            val fields = session.formFields(button).orEmpty()

            fun holds(codes: List<String>) = fields.firstOrNull { it.type in TEXTS && codes.any { code -> code in it.value } }
            holds(record.codes)?.let { return EditForm(button, it, fields, named = true) }
            holds(record.others)?.let { return EditForm(button, it, fields, named = false) }
        }
        return null
    }

    /** Presses what leaves the open form without saving and gives its words; null when nothing says it does. */
    suspend fun cancel(): String? {
        val all = elements().filter { it.role in PRESSED_ROLES && it.enabled && CANCEL.matches(it.name.trim()) }
        val button = all.firstOrNull { it.inDialog } ?: all.singleOrNull() ?: return null
        trace.paced("press '${button.name}'") { session.click(button.ref) }
        return button.name
    }

    /** The open dialog's field that holds [code], when the form stands in a dialog. */
    suspend fun inDialog(code: String): Boolean = elements().any { it.inDialog && code in it.value.orEmpty() }

    /** The dialog keeps the page behind it closed off, or shows how to close it: then Escape is expected to close it, too. */
    suspend fun saysItCloses(): Boolean =
        session.isSelectorVisible(MODAL) || elements().any { it.inDialog && it.role == "button" && CLOSE.matches(it.name.trim()) }

    /** Whether a dialog stands over the page. */
    suspend fun isCovered(): Boolean = session.isSelectorVisible("$MODAL, [role=dialog], [role=alertdialog]")

    private suspend fun elements(): List<PageElement> = session.snapshot().elements

    private companion object {
        const val FIND_ROUNDS = 3
        const val EDIT_LOOKS = 12
        const val MAX_BUTTON = 40
        val FIND_GAP = 2.seconds
        val EDIT_GAP = 500.milliseconds
        val SHOWN_WAIT = 4.seconds
        val TEXTS = setOf("text", "textarea", "search")
        val PRESSED_ROLES = setOf("link", "button", "menuitem", "clickable")
        const val ROWS = ":is(li, tr, article, [role=row], [role=listitem])"
        private const val EDIT_NAME = "[name=/^[^a-zа-яёəöüğışç]*(edit|redaktə|düzəliş|dəyiş|düzəlt|редактир|изменить|düzenle|değiştir)/i]"
        val ROW_OPENERS = listOf("role=button$EDIT_NAME", "role=link$EDIT_NAME")
        const val MODAL = "dialog[open], [aria-modal=\"true\"]"
        val EDITS = Regex("/_?edit(?:/|$)", RegexOption.IGNORE_CASE)
        val ENDS = Regex("delete|remove|destroy|logout|archive|/sil(in)?(/|$)|edit|/udalit|/kaldir", RegexOption.IGNORE_CASE)
        val EDIT =
            Regex(
                "[^\\p{L}]*(edit|modify|change|redaktə( et)?|düzəliş( et)?|dəyiş(dir)?|düzəlt|редактировать|изменить|правка|" +
                    "editează|modifică|bearbeiten|modifier|editar|düzenle|değiştir|edytuj)" +
                    "( (?!my\\b|your\\b|profile|account|settings|password|user|all\\b|columns?|view)[\\p{L}]+){0,2}[^\\p{L}]*",
                RegexOption.IGNORE_CASE,
            )
        val SAVE =
            Regex(
                "save|update|apply|submit|\\bdone\\b|\\bok\\b|yadda saxla|saxla|yenilə|təsdiqlə|сохранить|обновить|применить|" +
                    "güncelle|uygula|onayla|" +
                    "salvează|speichern|enregistrer|guardar|kaydet|zapisz",
                RegexOption.IGNORE_CASE,
            )
        val CANCEL =
            Regex(
                "[^\\p{L}]*(cancel|discard( changes)?|close|back|ləğv et|imtina( et)?|bağla|geri|отмена|отменить|закрыть|назад|" +
                    "anulează|abbrechen|annuler|cancelar|vazgeç|iptal( et)?|kapat|anuluj)[^\\p{L}]*",
                RegexOption.IGNORE_CASE,
            )
        val CLOSE = Regex("[×✕✖xX]|.*(close|cancel|bağla|ləğv|imtina|закрыть|отмена|iptal|kapat|vazgeç).*", RegexOption.IGNORE_CASE)
        val NOT_ITS_PAGE = Regex("^(delete|remove|edit|sil|redaktə|удалить|изменить|kaldır|düzenle)(?!\\p{L})", RegexOption.IGNORE_CASE)
        private val MAKES =
            setOf("new", "create", "add", "yeni", "yarat", "elave-et", "ekle", "olustur", "sozdat", "dobavit", "novo", "neu")

        /** `/items/new` stands beside its list `/items`. */
        fun parentOf(page: String): String? =
            page
                .takeIf { RunTrace.LISTED !in it && it.substringBefore('?').substringAfterLast('/').lowercase() in MAKES }
                ?.substringBefore('?')
                ?.substringBeforeLast('/')
                ?.ifEmpty { null }

        fun pathOf(url: String): String = url.substringBefore('#').substringBefore('?').trimEnd('/')

        fun originOf(url: String): String = url.split('/').take(3).joinToString("/")
    }
}
