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

import az.petek.campaign.domain.TrialValue
import az.petek.explorer.domain.FormTrials

/** The arguments of a `form_trials` step. */
internal object TrialArgs {
    /** `valid` and `trial_1`, … as the run function reads them; one that is not [literal] is left out. */
    fun of(
        trials: FormTrials,
        literal: (String) -> Boolean,
    ): Map<String, String> {
        fun values(values: Map<String, String>) = values.map { (selector, value) -> "$selector = ${TrialValue.write(value)}" }
        val valid = values(trials.valid).joinToString(TRIAL_PARTS)
        if (!literal(valid)) return emptyMap()
        val written =
            trials.trials
                .map { trial ->
                    val said =
                        trial.shows.map { "shows: $it" } + trial.hides.map { "hides: $it" } +
                            trial.changes.map { "changes: ${it.label} by ${it.by}" } + listOfNotNull(trial.rule?.let { "rule: $it" })
                    (listOf(trial.expectation.name.lowercase()) + values(trial.values) + said).joinToString(TRIAL_PARTS)
                }.filter(literal)
        return mapOf("valid" to valid) + written.mapIndexed { index, trial -> "trial_${index + 1}" to trial }
    }

    /** What stands between the parts of a trial, as `form_trials` reads them. */
    private const val TRIAL_PARTS = " | "
}
