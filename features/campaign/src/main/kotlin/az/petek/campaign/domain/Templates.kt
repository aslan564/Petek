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

package az.petek.campaign.domain

import java.time.LocalDate

/**
 * Values available to `{placeholder}` templates in steps and assertions.
 * `{last_id}`, `{pass}`, `{self.email}`, `{self.name}`, `{self.agent_id}`, `{self.department}`, `{self.role}`,
 * `{event.<name>.id}`, `{tester.<role>.<n>.name|email}`, `{date.today}`, `{date.plus_<n>}`, `{date.minus_<n>}`.
 */
data class TemplateContext(
    /** The object of the step's own event (Faza 24.6): the one it waited for or, in its checks, emitted; else null. */
    val lastId: String?,
    val self: Map<String, String>,
    val eventIds: Map<String, String>,
    /** Other testers by `<role>.<n>` (1-based, agent order): only [Placeholder.TESTER_FIELDS]. */
    val testers: Map<String, Map<String, String>> = emptyMap(),
    /** `{pass}`: the mark of the execution the step's own event belongs to (see [Placeholder.Pass]); null outside a run. */
    val pass: String? = null,
    /** `{date.*}`: the day the run started, which the dates count from (see [Placeholder.Date]); null outside a run. */
    val today: LocalDate? = null,
)

/** Pure template rendering. Unknown or unresolvable placeholders fail loudly instead of producing wrong URLs. */
interface TemplateRenderer {
    fun render(
        template: String,
        context: TemplateContext,
    ): String

    /** Placeholder names used in [template], e.g. `last_id`, `self.email`. */
    fun placeholders(template: String): Set<String>
}

class TemplateException(
    message: String,
    /**
     * Every placeholder that failed names an object no event carried (`{last_id}`, `{event.<name>.id}`): the step or
     * event behind it produced no id, so a check using it cannot be made, rather than being written wrong.
     */
    val missingObject: Boolean = false,
) : az.petek.core.error.PetekException(message)
