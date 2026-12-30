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

package az.petek.agent.application.runs

import az.petek.agent.application.RunFunction
import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.StepContext
import kotlin.time.Duration.Companion.minutes

/**
 * `control_checks`: a tester presses the buttons of `pages` (comma-separated addresses) one after the other and tells those that
 * do nothing at all: no part of the page changes, nothing is asked of the site, no dialog, window or other page comes up, no
 * text is copied, nothing is scrolled to. So do parts of the page that only look like buttons (the pointer turns into a hand).
 *
 * - Nothing that could change the site is let out while it presses, so pressing "Pay" pays nothing: that the page tried to is
 *   the answer.
 * - What moves by itself, a clock or a carousel, is watched first and is no answer.
 * - A silent button is pressed again on a page opened anew, with more time, and once more after the button beside it: the choice
 *   that already stands has nothing to do either. Only one silent every time is told.
 * - Not pressed: what is disabled, chosen or without a name, the button of a form, one beside an empty field, one that ends or
 *   gives back something, and words that may rightly do nothing on a page just opened ([ControlWords]).
 */
internal class ControlChecksRunFunction(
    private val engine: RunEngine,
) : RunFunction {
    override val name: String = RunFunctions.CONTROL_CHECKS

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            val pages =
                args["pages"]
                    .orEmpty()
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
            if (pages.isEmpty() || pages.any { !it.startsWith("/") }) {
                throw RunFailure(FailureReason.MISSING_PREREQUISITE, "$name needs a pages argument, addresses starting with '/'")
            }
            ControlCheck(this, pages, minOf(step.timeout * SHARE_OF_STEP, LONGEST)).run()
        }

    private companion object {
        const val SHARE_OF_STEP = 0.6
        val LONGEST = 4.minutes
    }
}
