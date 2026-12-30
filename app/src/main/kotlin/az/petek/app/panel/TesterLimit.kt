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

package az.petek.app.panel

import az.petek.app.di.AppContainer
import az.petek.capacity.domain.CapacityRecommendation
import az.petek.dashboard.domain.FieldProblem
import az.petek.dashboard.domain.PanelInstructions
import az.petek.dashboard.domain.PanelRequestException
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException

private val logger = KotlinLogging.logger {}

/** The owner's own number of testers is more than this machine's memory carries; the site has nothing to do with it. */
internal class TooManyTestersException(
    problem: FieldProblem,
) : PanelRequestException(listOf(problem))

/**
 * The runner's memory guard (2026-12-07) asked before "Test et" explores the site, which takes minutes: a number of
 * testers nobody asked for is brought down to what `petek capacity` advises, one the owner wrote is refused with the reason.
 */
internal class TesterLimit(
    private val container: AppContainer,
) {
    /** [instructions] with as many testers as may run here; fails with [TooManyTestersException] when the owner's own are too many. */
    suspend fun fitting(instructions: PanelInstructions): PanelInstructions {
        if (container.config.overCapacity) return instructions
        val capacity = measured() ?: return instructions
        val memory = capacity.memoryBound.coerceAtLeast(1)
        if (instructions.testers <= memory) return instructions
        if (!instructions.testersChosen) return instructions.copy(testers = capacity.maxTesters)
        val why =
            "Bu maşının yaddaşı eyni anda $memory testerə çatır, ${instructions.testers} yox (petek capacity). Tester sayını azaldın və " +
                "ya icazə verin: --over-capacity (PETEK_OVER_CAPACITY=true). Sayt hələ öyrənilməyib, heç nə işə salınmayıb."
        throw TooManyTestersException(FieldProblem(PanelInstructions.TESTERS, why))
    }

    /** Null when the machine cannot be measured: then nothing is stopped, as in the runner. */
    private suspend fun measured(): CapacityRecommendation? =
        try {
            container.capacity()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn { "This machine's capacity is unknown (${e::class.simpleName}: ${e.message})" }
            null
        }
}
