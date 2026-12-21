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
 * How much a `do` step keeps on disk (`PETEK_EVIDENCE`). Every level ends each step with a screenshot, so no result is
 * without evidence (AGENTS.md rule 5), and every turn is recorded in the database; the levels differ in what a passing
 * turn keeps and in how much a failing one keeps around it.
 *
 * | Level | Screenshot | Accessibility tree | Prompt (what the AI saw) |
 * |---|---|---|---|
 * | [MINIMAL] | last turn, failed turns | failed turns | the failed decision |
 * | [FAILURES] | last turn, failed turns | last turn, failed turns | the failed decision and the [PROMPT_WINDOW] - 1 before it |
 * | [STANDARD] | every action (0.6.0's default) | first and last turn, failed turns | as [FAILURES] |
 * | [FULL] | every action | every turn | every decision |
 *
 * The prompts of a level below [FULL] are kept in memory for the last [PROMPT_WINDOW] decisions and written only when the
 * step fails, so a passing step costs nothing for them.
 */
enum class EvidenceLevel(
    val key: String,
    /** The screenshot rule this level implies. */
    val screenshots: ScreenshotPolicy,
) {
    MINIMAL("minimal", ScreenshotPolicy.STEP_END),
    FAILURES("failures", ScreenshotPolicy.STEP_END),
    STANDARD("standard", ScreenshotPolicy.EVERY_ACTION),
    FULL("full", ScreenshotPolicy.EVERY_ACTION),
    ;

    /** Whether a turn keeps its accessibility tree: the [first] or [last] of its step, or one that did not [pass]. */
    fun keepsTree(
        first: Boolean,
        last: Boolean,
        passed: Boolean,
    ): Boolean =
        when (this) {
            MINIMAL -> !passed
            FAILURES -> last || !passed
            STANDARD -> first || last || !passed
            FULL -> true
        }

    /** How many of a failed step's last decisions keep their prompt (every decision at [FULL]). */
    val promptWindow: Int get() = if (this == MINIMAL) 1 else PROMPT_WINDOW

    companion object {
        const val PROMPT_WINDOW = 3

        fun fromKey(key: String): EvidenceLevel? = entries.firstOrNull { it.key == key.trim().lowercase() }
    }
}
