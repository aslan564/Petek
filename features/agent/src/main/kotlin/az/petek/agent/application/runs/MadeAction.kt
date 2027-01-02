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

import az.petek.agent.application.describe
import az.petek.agent.domain.AgentAction
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.PageSnapshot

/**
 * One action of a tester, kept so that it can be made again on the page opened anew: element numbers are given afresh on
 * every look, so the element is known by what it is called and where it stands.
 */
internal class MadeAction private constructor(
    private val action: AgentAction,
    private val element: PageElement,
    private val place: Int,
    /** What was really typed or chosen; it may be a secret and is never written anywhere. */
    private val text: String?,
    /** As the evidence shows it: placeholders stay placeholders. */
    val said: String,
    /** What stood beside it to choose from. */
    val beside: List<String> = emptyList(),
    /** What was ticked beside it then: the page may put it out of sight once it is applied. */
    val ticked: List<String> = emptyList(),
) {
    /** The words this action chose: what was typed, the option, or the name of what was pressed. */
    val chosen: List<String> =
        when (action) {
            is AgentAction.Type -> listOf(action.text)
            is AgentAction.Select -> listOf(action.option)
            else -> listOf(element.name)
        }.map { it.trim() }.filter { it.isNotEmpty() }

    val typed: String? = (action as? AgentAction.Type)?.text?.trim()
    val selects: Boolean get() = action is AgentAction.Select

    /** What the page calls it, without what stands around it. */
    val field: String = element.name
    val section: String = element.section.orEmpty()

    /** Whether this puts something else into the field [other] used. */
    fun replaces(other: MadeAction): Boolean = (typed != null || selects) && place == other.place && element.isLike(other.element)

    /** Whether this presses what [other] pressed: a box ticked again is not ticked, a button may be out again. */
    fun repeats(other: MadeAction): Boolean =
        action is AgentAction.Click && other.action is AgentAction.Click && place == other.place && element.isLike(other.element)

    /** Whether this may make the page go by what [other] typed or chose: "Apply", or Enter in the same field. */
    fun applies(other: MadeAction): Boolean =
        when (action) {
            is AgentAction.Click -> ClaimWords.applies(element.name)
            is AgentAction.Press -> ClaimWords.applies(element.name) || (place == other.place && element.isLike(other.element))
            else -> false
        }

    /** Whether this takes choices away: "Clear filters", "All". */
    val clears: Boolean
        get() = (action is AgentAction.Click && ClaimWords.clears(element.name)) || (typed == null && chosen.any(Choice::isAll))

    /** Whether this takes away what [other] chose for sure: "All" ends the choices of its own group only. */
    fun clears(other: MadeAction): Boolean =
        (action is AgentAction.Click && ClaimWords.clears(element.name)) ||
            (typed == null && !selects && chosen.any(Choice::isAll) && element.name in other.beside)

    /** The words with which this says how to compare; a button "More" says nothing of the kind. */
    val comparing: List<String>
        get() =
            if (typed != null) {
                emptyList()
            } else {
                chosen.filter { text ->
                    ClaimWords.turnsRound(text) ||
                        (ClaimWords.compares(text) && (selects || element.role != "button" || text.trim().any { !it.isLetter() }))
                }
            }

    /** The same with [other] typed instead. */
    fun typing(other: String): MadeAction =
        MadeAction((action as AgentAction.Type).copy(text = other), element, place, other, said, beside, ticked)

    val asksForEmpty: Boolean get() = typed == null && chosen.any(ClaimWords::saysEmpty)

    /** What the thing that was used says on [page]; null when it is not there or says nothing. */
    fun valueOn(page: PageSnapshot): String? = on(page)?.let { ref -> page.elements.firstOrNull { it.ref == ref }?.value }

    /** Its number on [page] now; null when it is not there. */
    fun on(page: PageSnapshot): Int? =
        page.elements
            .filter { it.isLike(element) }
            .getOrNull(place)
            ?.ref
            // What opens over the page stands under another heading each time.
            ?: page.elements
                .filter { it.isLike(element.copy(section = it.section)) }
                .singleOrNull()
                ?.ref

    suspend fun again(
        session: BrowserSession,
        ref: Int,
    ) {
        when (action) {
            is AgentAction.Click -> session.click(ref)
            is AgentAction.Press -> session.press(ref, action.key)
            is AgentAction.Type -> session.fill(ref, text ?: action.text, action.submit)
            is AgentAction.Select -> session.select(ref, text ?: action.option)
            else -> error("${action.toolName} is not made again")
        }
    }

    companion object {
        private const val CHECKED = "checked"
        private const val RADIO = "radio"

        /** Null for what does nothing to the page, or cannot be made again. */
        fun of(
            action: AgentAction,
            text: String?,
            page: PageSnapshot,
        ): MadeAction? {
            val ref =
                when (action) {
                    is AgentAction.Click -> action.ref
                    is AgentAction.Press -> action.ref
                    is AgentAction.Type -> action.ref
                    is AgentAction.Select -> action.ref
                    else -> return null
                }
            // What stands in a frame is not looked for again: the next frame may be somebody else's.
            val element = page.elements.firstOrNull { it.ref == ref } ?: return null
            val place = page.elements.filter { it.isLike(element) }.indexOfFirst { it.ref == ref }
            val group = page.elements.filter { it.role == element.role && it.section == element.section }
            // Of round buttons only one is ever chosen.
            val ticked = group.filter { it.value == CHECKED && it.role != RADIO && it.ref != ref }.map { it.name }
            return MadeAction(action, element, place, text, action.describe(page), group.map { it.name }, ticked)
        }

        private fun PageElement.isLike(other: PageElement): Boolean =
            role == other.role && tag == other.tag && testId == other.testId && name == other.name && section == other.section
    }
}
