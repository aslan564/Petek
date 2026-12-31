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

import az.petek.browser.domain.FieldExample
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.PageSnapshot
import java.net.URI

/** An action found on a page, before it is merged into the model under its [ActionIds] id. */
data class ActionCandidate(
    val name: String,
    val kind: ActionKind,
    val selector: String,
    val httpMethod: String?,
    val httpPath: String?,
    val provenance: Provenance,
)

/** What code alone learned about one page (no LLM involved). Forms carry no evidence yet; the caller adds it. */
data class PageFacts(
    val forms: List<FormModel>,
    val actions: List<ActionCandidate>,
    val links: List<ScannedLink>,
    val testIds: List<String>,
    val accessibilityIssues: List<String>,
    val anomalies: List<String>,
    /** Forms with a field or a button that no selector tells apart from another form's, by what they are for. */
    val leftOut: List<String> = emptyList(),
)

/**
 * Extracts forms, fields, buttons, accessibility problems and leaked-error text from a page by code: the DOM scan
 * gives structure (which field belongs to which form, types, names, `required`), the snapshot's numbered element list
 * gives visibility and accessible names (the snapshot writes `data-petek-ref` into the DOM, so both are joined by ref).
 * Fields outside any `<form>` are put together with the button that sends them by where they stand ([LooseForms]), which
 * is how many single-page apps are built. When neither gives a form, the fields and the button after them in the element
 * list are taken as one.
 */
object PageHeuristics {
    private val WRITTEN_IN = setOf("textbox", "searchbox")
    private val FIELD_ROLES = setOf("textbox", "searchbox", "combobox", "listbox", "spinbutton", "slider", "checkbox", "radio", "switch")
    private val NAMED_ROLES = setOf("button", "link", "menuitem", "tab")
    private val FORM_SCOPE = Regex("""^form\[action="(?:[^"\\]|\\.)*"] """)
    private const val MAX_ANOMALIES = 5
    private const val MAX_SNIPPET = 120

    private val XML = Regex("^\\s*(This XML file does not appear to have any style information|<\\?xml |<[a-z]+:[a-zA-Z]+ )")
    private val ANOMALY_PATTERNS =
        listOf(
            Regex("\\[object Object]"),
            Regex("(?<![\\p{L}\\p{N}])(undefined|NaN)(?![\\p{L}\\p{N}])"),
            Regex("\\{\\{[^{}]{0,60}}}"),
            Regex("Traceback \\(most recent call last\\)"),
            // A name alone is what documentation writes about; a leaked one says its package or goes on with its message.
            Regex("\\b(?:[A-Za-z0-9_]{1,80}\\.){1,20}[A-Za-z0-9_]{0,80}(Exception|Error)\\b(?![.(\"'=])"),
            Regex("\\b[A-Za-z0-9_]*(Exception|TypeError|ReferenceError|SyntaxError)\\s*:\\s"),
            Regex("(?i)\\b(unhandled|uncaught|fatal)\\s+[a-z0-9_.]*(exception|error)\\b"),
            Regex("\\bat [\\w.$<>]+\\([\\w.]+\\.(java|kt|js|ts|py):\\d+\\)"),
            Regex("(?i)internal server error"),
        )

    fun inspect(
        snapshot: PageSnapshot,
        document: ScannedDocument,
        pageUrl: URI,
    ): PageFacts {
        val elements = snapshot.elements.associateBy { it.ref }
        val page = Page(pageUrl, document, elements)
        val loose =
            LooseForms.of(document.looseFields.filter { page.isShown(it.ref) }, document.looseButtons.filter { page.isShown(it.ref) })
        val forms =
            (document.forms.filter(page::isShown) + loose)
                .map { page.form(it) }
                .ifEmpty {
                    listOfNotNull(page.elementListForm(snapshot.elements, sends = document.looseFields.isEmpty()))
                }.distinctBy { (form) ->
                    // The same form in every row or card is learned once, from the first one.
                    form.submitSelector?.let { submit -> listOf(submit, form.actionPath) + form.fields.map { it.selector } } ?: form
                }.map { it to page.bound(it) }
        val bound = forms.mapNotNull { it.second }
        val formActions = bound.mapNotNull(::actionOf)
        val buttonActions = document.looseButtons.filter { page.isShown(it.ref) }.mapNotNull(page::buttonAction)
        return PageFacts(
            forms = bound.map { it.model },
            actions = (formActions + buttonActions).distinctBy { it.selector },
            links = document.links,
            testIds = document.testIds,
            accessibilityIssues = accessibilityIssues(snapshot.elements, document),
            anomalies = anomalies(snapshot.visibleText),
            leftOut = forms.filter { it.second == null }.map { it.first.model.purpose },
        )
    }

    /** A form with the name of its submit button and the elements it was read from, its fields in the model's order. */
    private data class FoundForm(
        val model: FormModel,
        val submitName: String?,
        val fields: List<ScannedField> = emptyList(),
        val submit: ScannedButton? = null,
    )

    private fun actionOf(form: FoundForm): ActionCandidate? {
        val (model, submitName) = form
        val selector = model.submitSelector ?: return null
        return ActionCandidate(
            name = submitName?.takeIf { it.isNotBlank() } ?: model.purpose,
            kind = model.kind,
            selector = selector,
            httpMethod = model.method.takeIf { it.isNotBlank() },
            httpPath = model.actionPath,
            provenance = Provenance.OBSERVED,
        )
    }

    /** Page context shared by the extraction steps. */
    private class Page(
        private val url: URI,
        document: ScannedDocument,
        private val elements: Map<Int, PageElement>,
    ) {
        private val hasRefs = document.hasRefs
        private val origin = runCatching { SiteOrigin.of(url) }.getOrNull()

        /** Every selector each shown field and button of the page answers to, in the page's order. */
        private val fieldsBySelectors =
            (document.forms.flatMap { form -> form.fields.map { it to scopeOf(form) } } + document.looseFields.map { it to null })
                .filter { (field, _) -> isShown(field.ref) }
                .map { (field, scope) -> field.place to selectorsOf(field, scope) }
                .sortedBy { it.first?.order ?: 0 }
        private val buttonsBySelectors =
            (document.forms.flatMap { it.buttons } + document.looseButtons)
                .filter { isShown(it.ref) }
                .map { it.place to setOf(buttonSelector(it)) }
                .sortedBy { it.first?.order ?: 0 }

        fun isShown(ref: Int?): Boolean = !hasRefs || (ref != null && ref in elements)

        fun isShown(form: ScannedForm): Boolean = form.fields.any { isShown(it.ref) } || form.buttons.any { isShown(it.ref) }

        /**
         * The form as a model plus the accessible name of its submit button. What the submit button really sends
         * decides: its `formaction`/`formmethod` replace the form's, and a hidden `_method` replaces POST.
         */
        fun form(form: ScannedForm): FoundForm {
            val buttons = form.buttons.filter { isShown(it.ref) && (it.type == "submit" || it.type == "image") }
            val submit = FormClassifier.mainButton(buttons)
            val action = submit?.formAction ?: form.action
            val sent = form.copy(action = action, method = sentMethod(form, submit), buttons = submit?.let(::listOf) ?: form.buttons)
            val destination = destination(action)
            val actionPattern = (destination as? Destination.SameSite)?.pattern
            val classification = FormClassifier.classify(sent, actionPattern, offSite = destination == Destination.OtherSite)
            val scopedByAction = actionPattern?.takeIf { !UrlPatterns.hasId(it) && form.action == action }?.let { form.action }
            val shown = form.fields.filter { isShown(it.ref) }
            val fields = toldApart(shown.map { field(it, scopedByAction) to it })
            val model =
                FormModel(
                    purpose = classification.purpose,
                    kind = classification.kind,
                    fields = fields,
                    submitSelector = submit?.let(::buttonSelector),
                    method = sent.method,
                    actionPath = actionPattern,
                    provenance = Provenance.OBSERVED,
                    evidence = emptyList(),
                )
            val name = submit?.let { elementName(it.ref) ?: it.text }
            return FoundForm(model.copy(leadsOn = name != null && FormSteps.leadsOn(name)), name, shown, submit)
        }

        /** The action [fieldSelector] names a field's form by. */
        private fun scopeOf(form: ScannedForm): String? =
            form.action?.takeIf { action -> (destination(action) as? Destination.SameSite)?.let { !UrlPatterns.hasId(it.pattern) } == true }

        /**
         * [form] with selectors that find its own fields and button: a name that stands in a card or row before it too is
         * told by the test id or id of the part of the page around its own. Null when nothing tells them apart.
         */
        fun bound(form: FoundForm): FoundForm? {
            val own = form.fields.mapNotNull { it.place }.toSet()
            val fields =
                form.model.fields.mapIndexed { index, field ->
                    val place = form.fields.getOrNull(index)?.place ?: return@mapIndexed field
                    field.copy(selector = own(field.selector, place, own, fieldsBySelectors) ?: return null)
                }
            val button = form.submit?.place
            val submit =
                form.model.submitSelector?.let {
                    if (button ==
                        null
                    ) {
                        it
                    } else {
                        own(it, button, setOf(button), buttonsBySelectors) ?: return null
                    }
                }
            return form.copy(model = form.model.copy(fields = fields, submitSelector = submit))
        }

        private fun own(
            selector: String,
            place: DomPlace,
            own: Set<DomPlace>,
            page: List<Pair<DomPlace?, Set<String>>>,
        ): String? {
            fun matches(one: String) = page.filter { one in it.second }.mapNotNull { it.first }
            if (matches(selector).firstOrNull()?.let { it in own } != false) return selector
            // The form's own element may be the part that tells them apart, so its action goes.
            val plain = selector.replace(FORM_SCOPE, "")
            val others = matches(plain).filter { it !in own }
            return place.within.firstOrNull { scope -> others.none { scope in it.within } }?.let { Selectors.within(it, plain) }
        }

        /** Without a field that has nothing but its type: whoever fills it looks for it beside the form's own button. */
        private fun selectorsOf(
            field: ScannedField,
            scope: String?,
        ): Set<String> {
            val element = field.ref?.let(elements::get)
            return setOfNotNull(
                field.testId?.let(Selectors::testId),
                field.id?.takeIf(Selectors::isLasting)?.let(Selectors::id),
                field.name?.let { Selectors.name(field.tag, it) },
                fieldSelector(field, scope, null).takeIf { field.name != null },
                elementName(field.ref)?.let { name -> element?.let { Selectors.role(it.role, name) } },
            )
        }

        private fun sentMethod(
            form: ScannedForm,
            submit: ScannedButton?,
        ): String {
            val method = submit?.formMethod ?: form.method
            return if (method == "POST") form.methodOverride ?: method else method
        }

        /**
         * A form assembled from the element list: the fields in order, then the first button after the last field. Unless it
         * [sends], the button stays unknown: where the fields stand in the page was read, and no button there sends them.
         */
        fun elementListForm(
            list: List<PageElement>,
            sends: Boolean,
        ): FoundForm? {
            val fields = list.filter { it.role in FIELD_ROLES && it.enabled }
            if (fields.isEmpty()) return null
            val lastField = fields.maxOf { it.ref }
            val behind =
                list
                    .filter { sends && it.role == "button" && it.ref > lastField && !FormSteps.turnsPages(it.name) }
                    .sortedBy { it.ref }
            // Of "Back" and "Next" under a part of a form, the second sends it.
            val submit = behind.firstOrNull { !FormSteps.leadsBack(it.name) } ?: behind.firstOrNull()
            val scanned =
                ScannedForm(
                    action = null,
                    method = "",
                    id = null,
                    testId = null,
                    fields = fields.map(::scannedFieldOf),
                    buttons = listOfNotNull(submit?.let { ScannedButton(it.tag, "submit", it.name, null, null, it.testId, it.ref) }),
                )
            val classification = FormClassifier.classify(scanned, null)
            val model =
                FormModel(
                    purpose = classification.purpose,
                    kind = classification.kind,
                    fields = fields.map(::elementField),
                    // Without a name or a test id it would be any button of the page, so nothing may press it.
                    submitSelector = submit?.takeIf { it.testId != null || it.name.isNotBlank() }?.let(::elementSelector),
                    method = "",
                    actionPath = null,
                    provenance = Provenance.OBSERVED,
                    evidence = emptyList(),
                )
            return FoundForm(model.copy(leadsOn = submit != null && FormSteps.leadsOn(submit.name)), submit?.name)
        }

        fun buttonAction(button: ScannedButton): ActionCandidate? {
            val words = listOfNotNull(button.testId, button.id, button.name, button.text).joinToString(" ")
            val kind = FormClassifier.buttonKind(words) ?: return null
            return ActionCandidate(
                name = elementName(button.ref) ?: button.text.ifBlank { button.testId ?: kind.name.lowercase() },
                kind = kind,
                selector = buttonSelector(button),
                httpMethod = null,
                httpPath = null,
                provenance = Provenance.OBSERVED,
            )
        }

        /**
         * Where a form with [action] is sent: this site (the page itself without an action), another site, or
         * nowhere a crawler can tell (`javascript:` actions of forms that scripts submit).
         */
        private fun destination(action: String?): Destination {
            val resolved = (if (action == null) url else UrlPatterns.resolve(url, action)) ?: return Destination.Unknown
            if (origin == null) return Destination.Unknown
            return if (origin.contains(resolved)) Destination.SameSite(UrlPatterns.ofRequest(resolved)) else Destination.OtherSite
        }

        private fun field(
            field: ScannedField,
            scopeAction: String?,
        ): FieldModel {
            val accessibleName = elementName(field.ref)
            return FieldModel(
                label = field.label ?: field.ariaLabel ?: accessibleName ?: field.placeholder ?: field.name.orEmpty(),
                name = field.name ?: field.id ?: field.testId ?: "",
                type = field.type,
                required = field.required,
                testId = field.testId,
                selector = fieldSelector(field, scopeAction, accessibleName),
                options = field.options.take(MAX_OPTIONS),
                prefilled = field.ref?.let(elements::get)?.let(::holdsWords) == true,
                example = FieldExample.toKeep(field.placeholder.orEmpty()),
            )
        }

        /** Boxes of one list share a name; those are told apart by what stands beside them. */
        private fun toldApart(fields: List<Pair<FieldModel, ScannedField>>): List<FieldModel> {
            val shared =
                fields
                    .groupingBy { it.first.selector }
                    .eachCount()
                    .filterValues { it > 1 }
                    .keys
            return fields.map { (field, scanned) ->
                val element = scanned.ref?.let(elements::get)
                val name = elementName(scanned.ref)
                if (field.selector !in shared || element == null || name == null) return@map field
                field.copy(selector = Selectors.role(element.role, name))
            }
        }

        private fun fieldSelector(
            field: ScannedField,
            scopeAction: String?,
            accessibleName: String?,
        ): String {
            field.testId?.let { return Selectors.testId(it) }
            field.id?.takeIf(Selectors::isLasting)?.let { return Selectors.id(it) }
            field.name?.let { name ->
                val plain = Selectors.name(field.tag, name)
                return if (scopeAction != null) "form[action=\"${Selectors.escape(scopeAction)}\"] $plain" else plain
            }
            val role = elements[field.ref]?.role
            if (role != null && accessibleName != null) return Selectors.role(role, accessibleName)
            return "${field.tag}[type=\"${Selectors.escape(field.type)}\"]"
        }

        private fun buttonSelector(button: ScannedButton): String {
            button.testId?.let { return Selectors.testId(it) }
            button.id?.takeIf(Selectors::isLasting)?.let { return Selectors.id(it) }
            val name = elementName(button.ref) ?: button.text
            return if (name.isNotBlank()) Selectors.role("button", name) else "${button.tag}[type=\"${Selectors.escape(button.type)}\"]"
        }

        private fun elementName(ref: Int?): String? = ref?.let(elements::get)?.name?.takeIf { it.isNotBlank() }
    }

    private sealed interface Destination {
        data class SameSite(
            val pattern: String,
        ) : Destination

        data object OtherSite : Destination

        data object Unknown : Destination
    }

    private const val MAX_OPTIONS = 20

    private fun scannedFieldOf(element: PageElement): ScannedField =
        ScannedField(
            tag = element.tag,
            type = typeOf(element),
            name = null,
            id = null,
            testId = element.testId,
            label = element.name.takeIf { it.isNotBlank() },
            ariaLabel = null,
            placeholder = null,
            required = false,
            ref = element.ref,
            options = emptyList(),
            autocomplete = null,
        )

    private fun elementField(element: PageElement): FieldModel =
        FieldModel(
            label = element.name,
            name = element.testId ?: Slugs.of(element.name),
            type = typeOf(element),
            required = false,
            testId = element.testId,
            selector = elementSelector(element),
            prefilled = holdsWords(element),
        )

    private fun holdsWords(element: PageElement): Boolean = element.role in WRITTEN_IN && element.value.orEmpty().any(Char::isLetter)

    private fun elementSelector(element: PageElement): String =
        element.testId?.let(Selectors::testId)
            ?: element.name.takeIf { it.isNotBlank() }?.let { Selectors.role(element.role, it) }
            ?: element.tag

    private fun typeOf(element: PageElement): String =
        when (element.role) {
            "combobox", "listbox" -> {
                "select"
            }

            "checkbox", "radio" -> {
                element.role
            }

            "spinbutton" -> {
                "number"
            }

            "searchbox" -> {
                "search"
            }

            else -> {
                if (element.value == "******") {
                    "password"
                } else if (element.tag == "textarea") {
                    "textarea"
                } else {
                    "text"
                }
            }
        }

    private fun accessibilityIssues(
        elements: List<PageElement>,
        document: ScannedDocument,
    ): List<String> {
        val unnamedFields = elements.filter { it.role in FIELD_ROLES && it.name.isBlank() }
        val unnamedControls = elements.filter { it.role in NAMED_ROLES && it.name.isBlank() }
        return buildList {
            if (unnamedFields.isNotEmpty()) {
                add(
                    "${unnamedFields.size} form field(s) without an accessible name: ${unnamedFields.joinToString(
                        ", ",
                        transform = ::describe,
                    )}",
                )
            }
            if (unnamedControls.isNotEmpty()) {
                add(
                    "${unnamedControls.size} button(s) or link(s) without an accessible name: ${unnamedControls.joinToString(
                        ", ",
                        transform = ::describe,
                    )}",
                )
            }
            if (document.imagesWithoutAlt > 0) add("${document.imagesWithoutAlt} image(s) without alt text")
        }
    }

    /** True when an accessibility issue list mentions unnamed form fields (the more serious kind). */
    fun hasUnnamedFields(issues: List<String>): Boolean = issues.any { it.contains("form field(s)") }

    private fun describe(element: PageElement): String =
        element.testId?.let { "${element.role} testid=$it" } ?: "${element.role} <${element.tag}>"

    /** A document for programs (a service description, a feed) names errors as part of its own language, so none is looked for there. */
    private fun anomalies(visibleText: String): List<String> =
        visibleText
            .takeUnless { XML.containsMatchIn(it) }
            .orEmpty()
            .lineSequence()
            .flatMap { line -> ANOMALY_PATTERNS.mapNotNull { pattern -> pattern.find(line)?.let { line.trim().take(MAX_SNIPPET) } } }
            .distinct()
            .take(MAX_ANOMALIES)
            .toList()
}
