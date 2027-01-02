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
 * `build_checks`: a tester builds things of its own with the button `button` on `page` ("New", "Create new view"), however many
 * choices that takes, and uses them; code compares what the site shows once each is opened anew.
 *
 * - What the button offers to make is made one after another, the kind `about` names first; each gets a marked name.
 * - Its own page still shows it, another name typed there is kept, and one left with Escape is not.
 * - The parts of its page that turn into a box are filled in: what is typed stays, unless it is left with Escape.
 * - Blanks are no name where the form for a new one takes none.
 * - Last of all it is deleted from its own page, and the page no longer shows it as before.
 *
 * What cannot be built or found again is not judged. Nothing but what the function made is changed or deleted ([OwnWork]).
 */
internal class BuildChecksRunFunction(
    private val engine: RunEngine,
) : RunFunction {
    override val name: String = RunFunctions.BUILD_CHECKS

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            val page =
                args["page"]?.trim()?.takeIf { it.startsWith("/") }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "$name needs a page argument starting with '/'")
            val button =
                args["button"]?.trim()?.ifEmpty { null }
                    ?: throw RunFailure(
                        FailureReason.MISSING_PREREQUISITE,
                        "$name needs a button argument, the one that starts something new",
                    )
            BuildCheck(this, page, button, args["about"], minOf(step.timeout * SHARE_OF_STEP, LONGEST)).run()
        }

    private companion object {
        /** No part is begun later than this into the step, so what was found is told before the step runs out of time. */
        const val SHARE_OF_STEP = 0.6
        val LONGEST = 4.minutes
    }
}
