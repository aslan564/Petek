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

/** The drafted steps that take a tester several minutes, and which of them a run has time for. */
internal class LongChecks(
    private val functions: SetupFunctions,
) {
    /** 0 for a step that takes a minute or two. */
    fun minutesOf(step: ScenarioStep): Int =
        when ((step.action as? StepAction.Run)?.function) {
            functions.listChecks -> ScenarioSettings.LIST_MINUTES
            functions.recordChecks -> ScenarioSettings.RECORD_MINUTES
            functions.suspicions -> ScenarioSettings.SUSPICION_MINUTES
            else -> 0
        }

    /**
     * What of [records] and [lists] a run has no time for beside [shortSteps] others: they are taken by turns, the most telling
     * first, and the others keep their time whatever a site lists.
     */
    fun without(
        records: List<ScenarioStep>,
        lists: List<ScenarioStep>,
        shortSteps: Int,
    ): List<ScenarioStep> {
        val byTurns = (0 until maxOf(records.size, lists.size)).flatMap { listOfNotNull(records.getOrNull(it), lists.getOrNull(it)) }
        var left = ScenarioSettings.longMinutesBeside(shortSteps)
        return byTurns.filter { step ->
            val fits = minutesOf(step) <= left
            if (fits) left -= minutesOf(step)
            !fits
        }
    }
}
