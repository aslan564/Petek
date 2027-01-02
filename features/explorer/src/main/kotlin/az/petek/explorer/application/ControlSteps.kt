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

import az.petek.campaign.domain.ScenarioStep
import az.petek.campaign.domain.StepAction
import az.petek.campaign.domain.StepPhase
import az.petek.core.model.Role
import az.petek.explorer.domain.ActionKind
import az.petek.explorer.domain.LinkPolicy
import az.petek.explorer.domain.NewRecordForms
import az.petek.explorer.domain.PageModel
import az.petek.explorer.domain.Slugs
import az.petek.explorer.domain.UrlPatterns

private const val MAX_MARKED = 5
private const val MAX_PRESSED = 10
private val FREE_TEXT = setOf("text", "textarea", "search")
private val GATES = setOf(ActionKind.LOGIN, ActionKind.REGISTER)

/** How the explorer names a form that searches ([az.petek.explorer.domain.FormClassifier]). */
internal const val SEARCH_FORM = "search form"

/**
 * `markup_form` for the forms that make something new or search, and take a free text. It sends a form once more like the steps
 * with empty and wrong values do, so the same rule says which may be sent ([ScenarioComposer.maySend]).
 */
internal fun ScenarioComposer.markupSteps(): List<ScenarioStep> {
    val listOf = NewRecordForms.of(model, area).associate { (it.page.id to it.submit) to it.list }
    val forms =
        model.pages
            .flatMap { page -> page.forms.map { page to it } }
            .filter { (page, form) ->
                val makes = form.kind == ActionKind.CREATE || form.kind == ActionKind.SUBMIT
                form.fields.any { it.type in FREE_TEXT } && !form.behindForm && !LinkPolicy.isAdminPage(page.urlPattern) &&
                    (form.purpose.startsWith(SEARCH_FORM) || (makes && (UrlPatterns.ID !in page.urlPattern || isOwnObject(page))))
            }.filter { (page, form) -> maySend(form, page) && (!form.leadsOn || mayPass(form, page)) }
            .sortedByDescending { (page, form) -> area.of(form, page) }
    forms.drop(MAX_MARKED).forEach { (page, form) ->
        leaveOut("a draft types a tag into $MAX_MARKED forms at most", named(form, page))
    }
    return forms.take(MAX_MARKED).mapNotNull { (page, form) ->
        val submit = form.submitSelector?.takeIf(::literal) ?: return@mapNotNull null
        if (!literal(form.opener.orEmpty())) return@mapNotNull null
        val action = actionOf(form, page)
        val role = roleOf(form, action, page) ?: return@mapNotNull null
        val (address, _) = objectPage(page) ?: return@mapNotNull null
        val id = freeId("${Slugs.of(action?.id ?: form.purpose).ifEmpty { "form" }}-markup")
        val list = listOf[page.id to submit]?.let { mapOf("list" to it) }.orEmpty()
        val args = mapOf("page" to form.openedFrom(address), "submit" to submit) + list
        step(id, StepPhase.MAIN, single(role), StepAction.Run(settings.setup.markupForm, args))
    }
}

/**
 * `control_checks` for the buttons of the pages, one step for each role, a page several roles are shown with the first of them (what
 * the others see there besides is named as left out). The pages
 * where people sign in or up, and those only a visitor was shown, are looked at before anybody signs in (a step of the setup).
 */
internal fun ScenarioComposer.controlSteps(): List<ScenarioStep> {
    val pages =
        model.pages.filter { page ->
            !LinkPolicy.isAdminPage(page.urlPattern) && ',' !in page.address && literal(page.address)
        }

    fun rolesOn(page: PageModel) = campaignRoles(page.reachableBy).filter { settings.team.count(it) > 0 }

    fun roleOn(page: PageModel) = rolesOn(page).firstOrNull()
    val (gates, inside) = pages.partition { page -> roleOn(page) == null || page.forms.any { it.kind in GATES } }
    inside.filter { rolesOn(it).size > 1 }.forEach {
        leaveOut("the buttons of a page several roles share are pressed as ${roleOn(it)?.key} only", it.urlPattern)
    }
    return listOfNotNull(pressing("gate-controls", gates, settings.team.roles.first(), StepPhase.SETUP)) +
        inside.groupBy(::roleOn).mapNotNull { (role, own) -> role?.let { pressing("${it.key}-controls", own, it, StepPhase.MAIN) } }
}

private fun ScenarioComposer.pressing(
    name: String,
    pages: List<PageModel>,
    role: Role,
    phase: StepPhase,
): ScenarioStep? {
    val open =
        pages.sortedByDescending { area.of(it) }.mapNotNull { page ->
            // One step makes no object of its own, so the page of an object is looked at where the site lists one.
            val address = formPage(page)?.takeIf { (_, before) -> before.isEmpty() }?.first
            if (address == null) leaveOut("the buttons of an object's page are pressed where the site lists such objects", page.urlPattern)
            address?.let { page to it }
        }
    open.drop(MAX_PRESSED).forEach { (page, _) ->
        leaveOut("a draft presses the buttons of $MAX_PRESSED pages of a role", page.urlPattern)
    }
    val addresses = open.take(MAX_PRESSED).map { it.second }.ifEmpty { return null }
    val run = StepAction.Run(settings.setup.controlChecks, mapOf("pages" to addresses.joinToString(",")))
    return step(freeId(name), phase, single(role), run)
}
