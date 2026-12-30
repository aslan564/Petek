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

/** What [HtmlScanner] found in a page's DOM. */
data class ScannedDocument(
    val links: List<ScannedLink>,
    val forms: List<ScannedForm>,
    /** Fields and buttons outside any `<form>` (single-page apps often have no forms at all). */
    val looseFields: List<ScannedField>,
    val looseButtons: List<ScannedButton>,
    /** Every `data-testid` on the page, in document order, without duplicates. */
    val testIds: List<String>,
    val imagesWithoutAlt: Int,
    /**
     * Whether the DOM carries snapshot refs (`data-petek-ref`, written by the browser snapshot). When it does,
     * an element without a ref was not visible.
     */
    val hasRefs: Boolean,
    /** A table with headings over at least three rows of cells: a list of things. */
    val hasTable: Boolean = false,
    /** Several entries of one kind side by side, each with things to press: a list of things drawn without a table. */
    val hasRows: Boolean = false,
) {
    companion object {
        val EMPTY = ScannedDocument(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), 0, false)
    }
}

data class ScannedLink(
    val href: String,
    val text: String,
    val ref: Int?,
)

/**
 * A `<form>`. [methodOverride] is the value of a hidden `_method` field (`DELETE`, `PATCH`, …), which frameworks such
 * as Rails and Laravel use to send other methods than POST from a plain form.
 */
data class ScannedForm(
    val action: String?,
    val method: String,
    val id: String?,
    val testId: String?,
    val fields: List<ScannedField>,
    val buttons: List<ScannedButton>,
    val methodOverride: String? = null,
)

/** An editable control: `input` (not hidden, not a button), `select` or `textarea`. */
data class ScannedField(
    val tag: String,
    val type: String,
    val name: String?,
    val id: String?,
    val testId: String?,
    val label: String?,
    val ariaLabel: String?,
    val placeholder: String?,
    val required: Boolean,
    val ref: Int?,
    /** Labels of the selectable options of a `select` (options without a value, i.e. placeholders, are left out). */
    val options: List<String>,
    val autocomplete: String?,
    val place: DomPlace? = null,
)

/**
 * Where a field or button stands: [order] among the page's elements and the elements [around] it, outermost first;
 * [section] counts the headings and lines before it. [LooseForms] tells by it which button sends which fields outside any
 * `<form>`. [within] are the selectors of the elements around it that have a test id or an id, the nearest first.
 */
data class DomPlace(
    val order: Int,
    val around: List<Int>,
    val section: Int = 0,
    val within: List<String> = emptyList(),
)

/**
 * A `button` or an `input` of type submit/button/reset/image. [formAction] and [formMethod] (`formaction`,
 * `formmethod`) replace the form's own action and method when this button submits it.
 */
data class ScannedButton(
    val tag: String,
    val type: String,
    val text: String,
    val name: String?,
    val id: String?,
    val testId: String?,
    val ref: Int?,
    val formAction: String? = null,
    val formMethod: String? = null,
    val place: DomPlace? = null,
    /** Chooses what the page shows (a tab, a switch, a button that stays pressed or opens a menu) instead of sending something. */
    val chooses: Boolean = false,
    /** The id of the form the button sends, when it says one (`form="..."`). */
    val form: String? = null,
    /** The page itself marks it as the main button of its form, by a class or a variant called primary. */
    val primary: Boolean = false,
)

/**
 * A small, dependency-free reader of serialized DOM (the browser's `domSnapshot`): it finds links, forms with their
 * fields, labels and buttons, test ids and images without alternative text. It is not a full HTML parser; it relies
 * on the well-formed markup a browser serializes (quoted attributes, closed elements) and skips the content of
 * `script`, `style`, `template` and `noscript`. Character references in text and attributes are decoded.
 */
object HtmlScanner {
    const val REF_ATTRIBUTE = "data-petek-ref"
    private const val METHOD_OVERRIDE = "_method"
    private val WHITE = Regex("\\s+")

    /** `btn-primary`, `primary`, `bg-primary`; not `btn-outline-primary`, `text-primary` or `hover:bg-primary`. */
    private val PRIMARY = Regex("(?!.*(?:outline|text|border|ring|non|not|link|secondary|ghost))[a-z0-9_-]*primary")
    private const val MIN_HEADINGS = 2
    private const val MIN_ROWS = 3
    private const val MIN_ENTRIES = 2
    private val ENTRY_TAGS = setOf("li", "article")
    private val ROW_TAGS = setOf("li", "article", "div", "section")
    private val HEADING_TAGS = setOf("h2", "h3", "h4", "h5", "h6")
    private val NO_ROWS_IN = setOf("nav", "header", "footer", "dialog", "select", "table")
    private val CHOOSING_ROLES = setOf("tab", "switch", "menuitem", "option", "radio", "checkbox")
    private val SENDING = setOf("submit", "image")
    private val DIALOG_ROLES = setOf("dialog", "alertdialog")
    private val DIALOG_CLASSES = setOf("modal", "dialog", "popup")
    private val CHOOSING_STATES = setOf("aria-pressed", "aria-selected", "aria-haspopup")

    private val TAG =
        Regex("""<!--[\s\S]*?-->|<![^>]*>|<(/?)([A-Za-z][A-Za-z0-9:_-]*)((?:[^>"']++|"[^"]*"|'[^']*')*+)>""")
    private val ATTRIBUTE = Regex("""([^\s"'<>/=]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+)))?""")
    private val RAW_TEXT = setOf("script", "style", "template", "noscript")
    private val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr")
    private val SECTION_STARTS = setOf("h1", "h2", "h3", "h4", "h5", "h6", "hr", "legend")
    private val BUTTON_INPUTS = setOf("submit", "button", "reset", "image")
    private val ENTITY = Regex("&(#[0-9]+|#[xX][0-9a-fA-F]+|[A-Za-z]+);")
    private val NAMED_ENTITIES = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ")
    private val PLAIN_ID = Regex("[A-Za-z][A-Za-z0-9_-]*")
    private val WHITESPACE = Regex("\\s+")
    private val PASSWORD =
        Regex("password|passwd|passphrase|pwd|parol|şifr|sifre|парол|contrase|passwort|(^|[^a-z])pass($|[^a-z])", RegexOption.IGNORE_CASE)

    fun scan(html: String): ScannedDocument {
        val state = ScanState()
        var index = 0
        while (index < html.length) {
            val match = TAG.find(html, index) ?: break
            state.text(html.substring(index, match.range.first))
            index = match.range.last + 1
            val name = match.groupValues[2].lowercase()
            if (name.isEmpty()) continue
            if (match.groupValues[1] == "/") {
                state.close(name)
                continue
            }
            state.open(name, attributes(match.groupValues[3]))
            if (name in RAW_TEXT) {
                val end = html.indexOf("</$name", index, ignoreCase = true)
                index = if (end < 0) html.length else end
            }
        }
        if (index < html.length) state.text(html.substring(index))
        return state.result()
    }

    /** Decodes character references (`&amp;`, `&#39;`, `&#x4B;`); unknown named references stay as written. */
    fun decode(text: String): String {
        if ('&' !in text) return text
        return ENTITY.replace(text) { match ->
            val body = match.groupValues[1]
            when {
                body.startsWith("#x") || body.startsWith("#X") -> codePoint(body.drop(2).toIntOrNull(16)) ?: match.value
                body.startsWith("#") -> codePoint(body.drop(1).toIntOrNull()) ?: match.value
                else -> NAMED_ENTITIES[body] ?: match.value
            }
        }
    }

    private fun codePoint(value: Int?): String? =
        value
            ?.takeIf {
                Character.isValidCodePoint(it) && it != 0
            }?.let { String(Character.toChars(it)) }

    private fun collapse(text: String): String = WHITESPACE.replace(text, " ").trim()

    private fun attributes(raw: String): Map<String, String> =
        ATTRIBUTE
            .findAll(raw)
            .associate { match ->
                val value = match.groups[2]?.value ?: match.groups[3]?.value ?: match.groups[4]?.value ?: ""
                match.groupValues[1].lowercase() to decode(value)
            }

    private class FieldBuilder(
        val tag: String,
        val type: String,
        val attributes: Map<String, String>,
    ) {
        var label: String? = null
        var place: DomPlace? = null
        val options = mutableListOf<String>()

        /** Some pages ask for a password in a plain text field; form-fields.js of the browser says the same. */
        private fun asksPassword(label: String?): Boolean =
            listOf("name", "id", "placeholder", "aria-label").any { PASSWORD.containsMatchIn(attributes[it].orEmpty()) } ||
                PASSWORD.containsMatchIn(label.orEmpty())

        fun build(labelsFor: Map<String, String>): ScannedField {
            val id = attributes["id"]?.takeIf { it.isNotBlank() }
            val named = label?.takeIf { it.isNotBlank() } ?: id?.let(labelsFor::get)
            return ScannedField(
                tag = tag,
                type = if (type == "text" && asksPassword(named)) "password" else type,
                name = attributes["name"]?.takeIf { it.isNotBlank() },
                id = id,
                testId = attributes["data-testid"]?.takeIf { it.isNotBlank() },
                label = named,
                ariaLabel = attributes["aria-label"]?.let(::collapse)?.takeIf { it.isNotBlank() },
                placeholder = attributes["placeholder"]?.let(::collapse)?.takeIf { it.isNotBlank() },
                required = "required" in attributes || attributes["aria-required"] == "true",
                ref = attributes[REF_ATTRIBUTE]?.toIntOrNull(),
                options = options.toList(),
                autocomplete = attributes["autocomplete"]?.takeIf { it.isNotBlank() },
                place = place,
            )
        }
    }

    /** An element that is still open, with what was met in it so far. */
    private class OpenElement(
        val name: String,
        val number: Int,
        val kind: String,
        val scope: String?,
    ) {
        var pressed = 0
        var headed = false

        /** How many entries of each kind stand directly in it. */
        val entries = HashMap<String, Int>()
    }

    private class FormBuilder(
        val attributes: Map<String, String>,
        val place: DomPlace,
    ) {
        val fields = mutableListOf<FieldBuilder>()
        val buttons = mutableListOf<ScannedButton>()
        var methodOverride: String? = null
    }

    private class ScanState {
        private val links = mutableListOf<ScannedLink>()
        private val forms = mutableListOf<FormBuilder>()
        private val looseFields = mutableListOf<FieldBuilder>()
        private val looseButtons = mutableListOf<ScannedButton>()
        private val testIds = LinkedHashSet<String>()
        private val labelsFor = mutableMapOf<String, String>()
        private var imagesWithoutAlt = 0
        private var hasRefs = false

        /** The headings and the rows of the table that is open, and whether the last row has cells. */
        private var headings = 0
        private var rows = 0
        private var newRow = false
        private var hasTable = false

        /** The open elements, outermost first, each with the number it got when it was opened. */
        private val around = ArrayDeque<OpenElement>()
        private var hasRows = false
        private var elements = 0
        private var sections = 0

        /** The numbers of the elements that are dialogs. */
        private val dialogs = HashSet<Int>()

        private var form: FormBuilder? = null
        private var anchor: Pair<Map<String, String>, StringBuilder>? = null
        private var label: Triple<String?, StringBuilder, MutableList<FieldBuilder>>? = null
        private var button: Pair<Map<String, String>, StringBuilder>? = null
        private var select: FieldBuilder? = null
        private var option: Pair<Map<String, String>, StringBuilder>? = null

        fun text(raw: String) {
            if (raw.isEmpty()) return
            val text = decode(raw)
            anchor?.second?.append(text)
            // A label wrapping a select is named by its own text, not by the option texts inside it.
            if (select == null) label?.second?.append(text)
            button?.second?.append(text)
            option?.second?.append(text)
        }

        fun open(
            name: String,
            attributes: Map<String, String>,
        ) {
            attributes["data-testid"]?.takeIf { it.isNotBlank() }?.let(testIds::add)
            if (REF_ATTRIBUTE in attributes) hasRefs = true
            elements++
            if (name == "a" || name == "button") around.lastOrNull()?.let { it.pressed++ }
            if (name in HEADING_TAGS) around.lastOrNull()?.headed = true
            if (name !in VOID) {
                val kind = "$name.${attributes["class"].orEmpty().trim().substringBefore(' ')}"
                around.addLast(OpenElement(name, elements, kind, scopeOf(attributes)))
            }
            if (isDialog(name, attributes)) dialogs += elements
            if (name in SECTION_STARTS) sections++
            table(name, attributes["role"])
            when (name) {
                "form" -> {
                    closeForm()
                    form = FormBuilder(attributes, place())
                }

                "a" -> {
                    closeAnchor()
                    if (attributes["href"] != null) anchor = attributes to StringBuilder()
                }

                "label" -> {
                    closeLabel()
                    label = Triple(attributes["for"], StringBuilder(), mutableListOf())
                }

                "input" -> {
                    input(attributes)
                }

                "select" -> {
                    closeSelect()
                    select = FieldBuilder("select", "select", attributes).also(::addField)
                }

                "option" -> {
                    closeOption()
                    if (select != null) option = attributes to StringBuilder()
                }

                "textarea" -> {
                    addField(FieldBuilder("textarea", "textarea", attributes))
                }

                "button" -> {
                    closeButton()
                    button = attributes to StringBuilder()
                }

                "img" -> {
                    if ("alt" !in attributes) imagesWithoutAlt++
                }
            }
        }

        fun close(name: String) {
            when (name) {
                "form" -> closeForm()
                "a" -> closeAnchor()
                "label" -> closeLabel()
                "select" -> closeSelect()
                "option" -> closeOption()
                "button" -> closeButton()
            }
            val at = around.indexOfLast { it.name == name }
            if (at >= 0) while (around.size > at) left(around.removeLast())
        }

        /** [element] is over: what it held counts for the one around it, and it may be an entry of a list there. */
        private fun left(element: OpenElement) {
            val parent = around.lastOrNull() ?: return
            parent.pressed += element.pressed
            parent.headed = parent.headed || element.headed
            val entry = element.name in ROW_TAGS && (element.pressed > 1 || (element.headed && element.pressed > 0))
            if (!entry || around.any { it.name in NO_ROWS_IN }) return
            // Two are enough where the page says itself that they are entries and each has its own things to press.
            val enough = if (element.name in ENTRY_TAGS && element.pressed > 1) MIN_ENTRIES else MIN_ROWS
            if (parent.entries.merge(element.kind, 1, Int::plus)!! >= enough) hasRows = true
        }

        private fun table(
            name: String,
            role: String?,
        ) {
            when {
                name == "table" || role == "table" || role == "grid" -> {
                    headings = 0
                    rows = 0
                }

                name == "tr" || role == "row" -> {
                    newRow = true
                }

                name == "th" || role == "columnheader" -> {
                    headings++
                }

                newRow && (name == "td" || role == "cell" || role == "gridcell") -> {
                    newRow = false
                    rows++
                    if (headings >= MIN_HEADINGS && rows >= MIN_ROWS) hasTable = true
                }
            }
        }

        private fun input(attributes: Map<String, String>) {
            val type =
                attributes["type"]
                    ?.trim()
                    ?.lowercase()
                    .orEmpty()
                    .ifEmpty { "text" }
            when (type) {
                "hidden" -> {
                    // Not a field anyone fills in, but `_method` decides what submitting the form does.
                    val override = attributes["value"]?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
                    if (attributes["name"].equals(METHOD_OVERRIDE, ignoreCase = true) && override != null) {
                        form?.methodOverride = override
                    }
                }

                in BUTTON_INPUTS -> {
                    addButton(button("input", type, attributes, attributes["value"] ?: attributes["alt"] ?: ""))
                }

                else -> {
                    addField(FieldBuilder("input", type, attributes))
                }
            }
        }

        private fun addField(field: FieldBuilder) {
            label?.third?.add(field)
            field.place = place()
            (form?.fields ?: looseFields).add(field)
        }

        private fun addButton(scanned: ScannedButton) {
            (form?.buttons ?: looseButtons).add(scanned.copy(place = place()))
        }

        private fun place() = DomPlace(elements, around.map { it.number }, sections, around.mapNotNull { it.scope }.asReversed().toList())

        /** An id is written as `#id` here: before another selector `[id="…"]` would read as the element itself. */
        private fun scopeOf(attributes: Map<String, String>): String? =
            attributes["data-testid"]?.takeIf { it.isNotBlank() }?.let(Selectors::testId)
                ?: attributes["id"]?.takeIf(PLAIN_ID::matches)?.let { "#$it" }

        private fun button(
            tag: String,
            type: String,
            attributes: Map<String, String>,
            text: String,
        ) = ScannedButton(
            tag = tag,
            type = type,
            text = collapse(attributes["aria-label"]?.takeIf { it.isNotBlank() } ?: text),
            name = attributes["name"]?.takeIf { it.isNotBlank() },
            id = attributes["id"]?.takeIf { it.isNotBlank() },
            testId = attributes["data-testid"]?.takeIf { it.isNotBlank() },
            ref = attributes[REF_ATTRIBUTE]?.toIntOrNull(),
            form = attributes["form"]?.trim()?.takeIf { it.isNotEmpty() },
            formAction = attributes["formaction"]?.trim()?.takeIf { it.isNotEmpty() },
            formMethod = attributes["formmethod"]?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
            chooses = attributes["role"]?.trim()?.lowercase() in CHOOSING_ROLES || CHOOSING_STATES.any { it in attributes },
            primary =
                listOfNotNull(attributes["class"], attributes["data-variant"], attributes["data-type"], attributes["variant"])
                    .any { words -> words.lowercase().split(WHITE).any { PRIMARY.matches(it) } },
        )

        private fun closeForm() {
            val current = form ?: return
            closeSelect()
            forms += current
            form = null
        }

        private fun closeAnchor() {
            val (attributes, text) = anchor ?: return
            val href = attributes["href"].orEmpty()
            val shown = attributes["aria-label"]?.takeIf { it.isNotBlank() } ?: text.toString()
            links += ScannedLink(href, collapse(shown), attributes[REF_ATTRIBUTE]?.toIntOrNull())
            anchor = null
        }

        private fun closeLabel() {
            val (forId, text, wrapped) = label ?: return
            val shown = collapse(text.toString())
            if (shown.isNotEmpty()) {
                forId?.takeIf { it.isNotBlank() }?.let { labelsFor.putIfAbsent(it, shown) }
                wrapped.forEach { if (it.label == null) it.label = shown }
            }
            label = null
        }

        private fun closeSelect() {
            closeOption()
            select = null
        }

        private fun closeOption() {
            val (attributes, text) = option ?: return
            val shown = collapse(attributes["label"] ?: text.toString())
            val value = attributes["value"] ?: shown
            if (shown.isNotEmpty() && value.isNotBlank()) select?.options?.add(shown)
            option = null
        }

        private fun closeButton() {
            val (attributes, text) = button ?: return
            val type =
                attributes["type"]
                    ?.trim()
                    ?.lowercase()
                    .orEmpty()
                    .ifEmpty { "submit" }
            addButton(button("button", type, attributes, text.toString()))
            button = null
        }

        private fun isDialog(
            name: String,
            attributes: Map<String, String>,
        ): Boolean =
            name == "dialog" || attributes["role"]?.trim()?.lowercase() in DIALOG_ROLES ||
                attributes["class"].orEmpty().split(' ').any { it.lowercase() in DIALOG_CLASSES }

        /**
         * A button may send a form it does not stand in: it names the form (`form="new-item"`), or both stand in one dialog,
         * the button in its footer. A dialog with several forms says nothing about which of them its button sends.
         */
        private fun takeOutsideButton(form: FormBuilder) {
            if (form.fields.isEmpty() || form.buttons.any { it.type in SENDING }) return
            val named = form.attributes["id"]?.let { id -> looseButtons.firstOrNull { it.form == id && it.type in SENDING } }
            val dialog = form.place.around.lastOrNull { it in dialogs }
            val alone = dialog != null && forms.count { dialog in it.place.around && it.fields.isNotEmpty() } == 1
            val beside =
                looseButtons.firstOrNull {
                    alone && it.form == null && dialog in it.place?.around.orEmpty() && it.place!!.order > form.place.order &&
                        LooseForms.maySend(it)
                }
            val button = named ?: beside ?: return
            looseButtons -= button
            form.buttons += button.copy(type = "submit")
        }

        fun result(): ScannedDocument {
            closeAnchor()
            closeLabel()
            closeButton()
            closeForm()
            closeSelect()
            forms.forEach(::takeOutsideButton)
            return ScannedDocument(
                links = links.toList(),
                forms =
                    forms.map { builder ->
                        ScannedForm(
                            action = builder.attributes["action"]?.takeIf { it.isNotBlank() },
                            method =
                                builder.attributes["method"]
                                    ?.trim()
                                    ?.uppercase()
                                    ?.ifEmpty { null } ?: "GET",
                            id = builder.attributes["id"]?.takeIf { it.isNotBlank() },
                            testId = builder.attributes["data-testid"]?.takeIf { it.isNotBlank() },
                            fields = builder.fields.map { it.build(labelsFor) },
                            buttons = builder.buttons.toList(),
                            methodOverride = builder.methodOverride,
                        )
                    },
                looseFields = looseFields.map { it.build(labelsFor) },
                looseButtons = looseButtons.toList(),
                testIds = testIds.toList(),
                imagesWithoutAlt = imagesWithoutAlt,
                hasRefs = hasRefs,
                hasTable = hasTable,
                hasRows = hasRows,
            )
        }
    }
}
