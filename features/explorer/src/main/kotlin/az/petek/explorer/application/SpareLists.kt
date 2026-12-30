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
import az.petek.explorer.domain.AskedArea
import az.petek.explorer.domain.ListPages
import az.petek.explorer.domain.SiteModel

/**
 * Gives the drafted checks of lists ([function]) other lists to go on to (`instead`), for when theirs cannot be judged: those
 * of [model], the most telling first, that no step of the draft works, because there were too many or a run has no time for
 * more. One the draft itself fills ([filled]) is none of them: it may be empty yet. Each is given once, by turns, to a step
 * whose tester can open it.
 */
internal class SpareLists(
    private val function: String,
    private val model: SiteModel,
    private val area: AskedArea,
    private val filled: Set<String>,
) {
    /** Puts the spare lists into the checks among [drafted], each a part of the draft. */
    fun give(vararg drafted: MutableList<ScenarioStep>) {
        val checks = drafted.flatMap { part -> part.filter { pageOf(it) != null } }
        if (checks.isEmpty()) return
        val worked = checks.map(::pageOf).toSet()
        // The run function reads a comma between two pages, and a scenario reads braces as a placeholder.
        val left =
            ListPages
                .of(model, area, most = Int.MAX_VALUE)
                .filter { ListPages.listedAs(it.urlPattern) !in filled && it.open !in worked && it.open.none { sign -> sign in ",{}" } }
                .toMutableList()
        val given = checks.associate { it.id to mutableListOf<String>() }
        repeat(MOST) {
            checks.forEach { step ->
                val spare = left.firstOrNull { roleOf(step) in it.reachableBy } ?: return@forEach
                left -= spare
                given.getValue(step.id) += spare.open
            }
        }
        drafted.forEach { part -> part.replaceAll { step -> given[step.id]?.ifEmpty { null }?.let { with(step, it) } ?: step } }
    }

    private fun with(
        step: ScenarioStep,
        pages: List<String>,
    ): ScenarioStep {
        val run = step.action as StepAction.Run
        return step.copy(action = run.copy(args = run.args + ("instead" to pages.joinToString(","))))
    }

    private fun pageOf(step: ScenarioStep): String? =
        (step.action as? StepAction.Run)?.takeIf { it.function == function }?.args?.get("page")

    private fun roleOf(step: ScenarioStep): String = step.actors.raw.substringBefore('[')

    private companion object {
        /** The most lists one step may go on to: it has the time of one. */
        const val MOST = 2
    }
}
