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

package az.petek.agent.domain

/**
 * Which turns of a `do` step leave a screenshot (`PETEK_SCREENSHOTS`). Either way every step ends with one and every
 * turn that did not pass has one, so no result is without evidence (AGENTS.md rule 5); every turn is recorded.
 */
enum class ScreenshotPolicy(
    val key: String,
) {
    /** After every executed action. */
    EVERY_ACTION("every_action"),

    /** Of the step's last turn and of turns that did not pass: far less disk in a large pass. */
    STEP_END("step_end"),
    ;

    companion object {
        fun fromKey(key: String): ScreenshotPolicy? = entries.firstOrNull { it.key == key.trim().lowercase() }
    }
}
