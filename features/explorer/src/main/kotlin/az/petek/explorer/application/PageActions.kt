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

package az.petek.explorer.application

import az.petek.browser.domain.PageSnapshot
import az.petek.explorer.domain.ActionCandidate
import az.petek.explorer.domain.ActionKind
import az.petek.explorer.domain.Provenance
import az.petek.explorer.domain.ScannedDocument
import az.petek.explorer.domain.Selectors

/** Makes the actions of a page out of what code found on it and what the model proposed for it. */
internal object PageActions {
    /** The kinds a field one fills in may keep when the model proposes it as an action. */
    private val FIELD_KINDS = setOf(ActionKind.NAVIGATE, ActionKind.SUBMIT, ActionKind.OTHER)

    /** Kinds that do not say what an action does to the site's data. */
    private val GENERAL_KINDS = setOf(ActionKind.SUBMIT, ActionKind.NAVIGATE, ActionKind.OTHER)

    /**
     * The page's actions, each control once: what code found and what the model proposed for the same button is one
     * action, whatever selector each names it by. Code's stays, as it was observed; where code only knows that a form
     * is sent, the model says what sending it does (creates an order, approves a request).
     */
    fun actionsOf(
        found: List<ActionCandidate>,
        proposed: List<Pair<ActionCandidate, Set<String>>>,
    ): List<ActionCandidate> {
        val same = found.associateWith { action -> proposed.firstOrNull { (_, selectors) -> action.selector in selectors }?.first }
        val merged =
            found.map { action ->
                val said = same[action]?.kind
                if (action.kind == ActionKind.SUBMIT && said != null && said !in GENERAL_KINDS) action.copy(kind = said) else action
            }
        val known = found.map { it.selector }.toSet()
        return merged + proposed.filter { (_, selectors) -> selectors.none { it in known } }.map { it.first }
    }

    /** Every selector the element with snapshot [ref] may be named by. */
    fun selectorsOf(
        ref: Int,
        snapshot: PageSnapshot,
        document: ScannedDocument,
    ): Set<String> {
        val element = snapshot.elements.firstOrNull { it.ref == ref } ?: return emptySet()
        return setOfNotNull(
            element.testId?.let(Selectors::testId),
            domIdOf(document, ref)?.let(Selectors::id),
            element.name.takeIf { it.isNotBlank() }?.let { Selectors.role(element.role, it) },
        )
    }

    /**
     * An LLM-proposed action as a candidate; plain navigation links are left to the page list. A proposal that points
     * at a field one fills in (an input, select or textarea, not a button) cannot be what creates, changes or approves
     * anything, whatever kind the model gave it: what sends the form does. It is kept as [ActionKind.OTHER], so no test
     * idea and no trial touch is built on "create with the title field".
     */
    fun candidateOf(
        ref: Int,
        name: String,
        kind: ActionKind,
        snapshot: PageSnapshot,
        document: ScannedDocument,
    ): ActionCandidate? {
        val element = snapshot.elements.firstOrNull { it.ref == ref } ?: return null
        if (kind == ActionKind.NAVIGATE && element.role == "link") return null
        val selector =
            element.testId?.let(Selectors::testId)
                ?: domIdOf(document, ref)?.let(Selectors::id)
                ?: element.name.takeIf { it.isNotBlank() && element.role !in PageSnapshot.OWN_ROLES }?.let {
                    Selectors.role(
                        element.role,
                        it,
                    )
                }
                ?: return null
        val field = (document.forms.flatMap { it.fields } + document.looseFields).any { it.ref == ref }
        val settled = if (field && kind !in FIELD_KINDS) ActionKind.OTHER else kind
        return ActionCandidate(name, settled, selector, null, null, Provenance.INFERRED)
    }

    /** The DOM `id` of the field or button with snapshot [ref], if it has one. */
    private fun domIdOf(
        document: ScannedDocument,
        ref: Int,
    ): String? {
        val fields = document.forms.flatMap { it.fields } + document.looseFields
        val buttons = document.forms.flatMap { it.buttons } + document.looseButtons
        return fields.firstOrNull { it.ref == ref }?.id ?: buttons.firstOrNull { it.ref == ref }?.id
    }
}
