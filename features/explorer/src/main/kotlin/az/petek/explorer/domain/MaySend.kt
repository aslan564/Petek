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

/**
 * The one answer to "may this form be sent" that everybody asks: whoever writes trials for it, tries it while exploring or
 * writes a step of a draft that sends it.
 */
object MaySend {
    /**
     * Why [form] of the page [urlPattern], seen by [reachableBy], is sent by nobody, or null when it may be. [says] are more
     * words about it, such as the name of the action it stands for.
     */
    fun refusal(
        form: FormModel,
        urlPattern: String,
        reachableBy: Set<String>,
        vararg says: String,
    ): String? {
        val texts = arrayOf(form.purpose, form.submitSelector.orEmpty(), form.actionPath.orEmpty(), form.opener.orEmpty(), *says)
        return when {
            isOpenAdminPage(urlPattern, reachableBy) -> {
                "it is on an administration page open to everybody"
            }

            LinkPolicy.looksIrreversible(*texts) -> {
                "it deletes or closes something for good"
            }

            cancels(*texts) -> {
                CANCELS
            }

            else -> {
                NotOurs.reason(form, urlPattern)
            }
        }
    }

    const val CANCELS = "it cancels an order or a subscription, or ends a session"

    /** Whether one of [texts] (a button, its form, the address it sends to) cancels what somebody has ordered or subscribed to. */
    fun cancels(vararg texts: String): Boolean = texts.any(EndingWords::cancels)

    private val DECIDES = setOf(ActionKind.ASSIGN, ActionKind.APPROVE, ActionKind.REJECT)

    /** Whether something of the [kind], which says [texts], decides about a thing: approves, rejects, hands on or closes it. */
    fun decides(
        kind: ActionKind,
        vararg texts: String,
    ): Boolean = kind in DECIDES || (kind == ActionKind.UPDATE && texts.any { Keywords.containsStem(it, EndingWords.CLOSES) })

    /** A page where the site is run, though anybody may open it: its forms change the site for everyone. */
    fun isOpenAdminPage(
        urlPattern: String,
        reachableBy: Set<String>,
    ): Boolean = SiteModelAccumulator.ANONYMOUS in reachableBy && LinkPolicy.isAdminPage(urlPattern)

    /** Why the fields of [form] cannot be filled in by their selectors, or null when they can. */
    fun mixUp(
        form: FormModel,
        page: PageModel,
    ): String? = "its fields cannot be told apart on the page".takeIf { !isAddressable(form) || isMistakable(form, page) }

    /** Whether every field of [form] has a selector of its own; the choices of one question share a name. */
    fun isAddressable(form: FormModel): Boolean =
        form.fields.filter { it.type != "radio" }.let { fields -> fields.distinctBy { it.selector }.size == fields.size }

    /** Whether a field of [form] has only its type to go by while another form of the [page] has one like it. */
    fun isMistakable(
        form: FormModel,
        page: PageModel,
    ): Boolean {
        val others =
            page.forms
                .filter { it.key != form.key && it.opener == form.opener }
                .flatMap { it.fields }
                .map { it.selector }
        return form.fields.any { BY_TYPE.matches(it.selector) && it.selector in others }
    }

    private val BY_TYPE = Regex("[a-z]+\\[type=\"[^\"]*\"]")
}
