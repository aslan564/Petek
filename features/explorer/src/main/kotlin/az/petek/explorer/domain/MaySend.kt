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
    ): String? =
        when {
            isOpenAdminPage(urlPattern, reachableBy) -> {
                "it is on an administration page open to everybody"
            }

            LinkPolicy.looksIrreversible(
                form.purpose,
                form.submitSelector.orEmpty(),
                form.actionPath.orEmpty(),
                form.opener.orEmpty(),
                *says,
            ) -> {
                "it deletes or closes something for good"
            }

            else -> {
                NotOurs.reason(form, urlPattern)
            }
        }

    /** A page where the site is run, though anybody may open it: its forms change the site for everyone. */
    fun isOpenAdminPage(
        urlPattern: String,
        reachableBy: Set<String>,
    ): Boolean = SiteModelAccumulator.ANONYMOUS in reachableBy && LinkPolicy.isAdminPage(urlPattern)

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
