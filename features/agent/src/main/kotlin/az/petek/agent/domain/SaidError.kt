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

import az.petek.campaign.domain.FlowStep
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Decides, for a wait whose `fail.error` names where the site shows its errors, that the site has said no, so that
 * waiting on for the success sign is pointless. Only a text that is new since [before] (what stood there before the
 * click) and stays the same for [SETTLE] counts: "Signing in…" that comes and goes, a banner that was there all along
 * and a countdown do not. When in doubt the wait goes on to its timeout. The caller also asks whether the page still
 * waits for an answer (`NetworkObservation.pendingCalls`): then a settled text is only progress.
 */
class SaidError(
    private val before: String?,
) {
    private var text: String? = null
    private var since: Duration = Duration.ZERO

    /** [shown] is what the error's place shows [elapsed] into the wait (null: nothing); true once the site has said it. */
    fun settled(
        shown: String?,
        elapsed: Duration,
    ): Boolean {
        if (shown != text) {
            text = shown
            since = elapsed
        }
        return shown != null && shown != before && elapsed - since >= SETTLE
    }

    companion object {
        /** How long an error must stand unchanged. */
        val SETTLE: Duration = 2.seconds

        /**
         * The `fail.error` selectors to read before step [index] of [steps] acts on the page: those of the waits that
         * follow it, up to the next step that acts itself. Empty for a step that does not act.
         */
        fun awaitedAfter(
            steps: List<FlowStep>,
            index: Int,
        ): Set<String> {
            if (!acts(steps[index])) return emptySet()
            return steps
                .drop(index + 1)
                .takeWhile { !acts(it) }
                .flatMap(::errorsOf)
                .toSet()
        }

        private fun acts(step: FlowStep): Boolean = step is FlowStep.Click || step is FlowStep.Press || step is FlowStep.ClickIfVisible

        private fun errorsOf(step: FlowStep): List<String> =
            when (step) {
                is FlowStep.WaitFor -> listOfNotNull(step.failure?.error)
                is FlowStep.ExpectUrl -> listOfNotNull(step.failure?.error)
                else -> emptyList()
            }
    }
}
