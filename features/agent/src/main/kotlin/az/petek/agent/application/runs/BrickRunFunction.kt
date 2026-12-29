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

import az.petek.agent.application.BrickRunner
import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.StepContext
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserContextLostException

/**
 * `run: <brick>`: one of the target profile's own flows, by name, with the step's `args` as `{args.<param>}`. The
 * harness plays it step by step on the tester's browser, without the AI, so routine work a site needs often (open a
 * form, fill it, save) costs no AI decisions. A failing step without a `fail.reason` of its own is `flow_failed`.
 */
internal class BrickRunFunction(
    private val engine: RunEngine,
    private val flows: FlowRunner,
) : BrickRunner {
    override suspend fun run(
        brick: String,
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(brick, runtime, step) {
            val progress = FlowProgress(pageErrors = linkedSetOf())
            try {
                flows.run(this, brick, progress, FailureReason.FLOW_FAILED, args = args)
            } catch (e: RunFailure) {
                val refused = progress.refusedPage ?: throw e
                throw RunFailure(e.reason, "The page $refused. ${e.message}", e.status, e.siteSaid)
            } catch (e: BrowserActionException) {
                val refused = progress.refusedPage
                // The element is not there because the page is not: the site's answer is the reason, not the browser.
                if (refused == null || e is BrowserContextLostException) throw e
                throw RunFailure(FailureReason.FLOW_FAILED, "The page $refused. ${e.message}")
            }
            succeeded("Ran $brick.").copy(pageErrors = progress.pageErrors.orEmpty().toList())
        }
}
