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
 * `record_checks`: a tester makes a record of its own with the form of the button `submit` on `page` and follows it through
 * the site; code compares what the site shows with what was typed.
 *
 * - Its own page, its place in the list (`list`, else the page the form is on or stands beside) and its edit form show the
 *   texts, numbers, choices and dates as they were typed; the link in the list opens it whatever its name holds.
 * - An edit of the record is still there afterwards, in the list too, and changed nothing else; leaving the form without
 *   saving, or closing it with Escape, saves nothing.
 * - Blanks for a needed text, 300 characters, a number below zero, an end before its start and a name taken twice are
 *   typed into new records. Only what the page itself says or marks settles that a site must not take them.
 * - A text taken out again stays out, a fraction is kept or refused, a refusal keeps what was typed and speaks of the field
 *   as the page does, a long word breaks no screen, and a sorted list stays sorted after an edit and a deletion.
 * - An edit is held to the same: the name of another record and blanks for a name are typed into two more records.
 * - Last of all the first record is deleted from the list, by the button of its own row, and must be gone.
 *
 * Every difference is seen a second time on the page opened again before it counts. A record that no page shows, because
 * somebody has to approve it first or because the site keeps it elsewhere, is not judged. `leave_out: below_zero` skips the
 * number below zero, for a scenario whose `empty_form` tries it already. Nothing but the records it made is ever changed
 * or deleted; the others stay on the site with their mark ([OwnTexts]).
 */
internal class RecordChecksRunFunction(
    private val engine: RunEngine,
) : RunFunction {
    override val name: String = RunFunctions.RECORD_CHECKS

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            val page =
                path(args, "page") ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "$name needs a page argument starting with '/'")
            val submit =
                args["submit"]?.trim()?.ifEmpty { null }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "$name needs a submit argument, the button that saves")
            val leftOut = args["leave_out"].orEmpty().split(',').map { it.trim() }
            RecordCheck(
                this,
                page,
                submit,
                path(args, "list"),
                belowZero = BELOW_ZERO !in leftOut,
                minOf(step.timeout * SHARE_OF_STEP, LONGEST),
            ).run()
        }

    private fun path(
        args: Map<String, String>,
        key: String,
    ): String? = args[key]?.trim()?.takeIf { it.startsWith("/") }

    private companion object {
        const val BELOW_ZERO = "below_zero"

        /** No part is begun later than this into the step, so what was found is told before the step runs out of time. */
        const val SHARE_OF_STEP = 0.6
        val LONGEST = 4.minutes
    }
}
