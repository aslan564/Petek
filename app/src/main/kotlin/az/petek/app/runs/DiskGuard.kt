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

package az.petek.app.runs

import az.petek.agent.domain.EvidenceLevel

/**
 * Whether this disk can take a run's evidence, said before the run starts (like the memory check of `petek capacity`).
 * The need is a rough upper estimate: testers × scenario steps × what a step keeps at the [EvidenceLevel] (at `full`, a
 * picture per decision), times the repeats.
 */
object DiskGuard {
    /** What one tester's scenario step keeps at most, by level (a JPEG screenshot is ~60–150 KB, a page tree ~5–50 KB). */
    private fun perStep(
        level: EvidenceLevel,
        maxDecisions: Int,
    ): Long =
        when (level) {
            EvidenceLevel.MINIMAL -> 200 * KB
            EvidenceLevel.FAILURES -> 300 * KB
            EvidenceLevel.STANDARD -> maxDecisions.coerceAtLeast(1) * 100 * KB
            EvidenceLevel.FULL -> maxDecisions.coerceAtLeast(1) * 250 * KB
        }

    fun estimate(
        testers: Int,
        scenarioSteps: Int,
        maxDecisions: Int,
        level: EvidenceLevel,
        repeat: Int = 1,
    ): Long = testers.toLong() * scenarioSteps.coerceAtLeast(1) * perStep(level, maxDecisions) * repeat.coerceAtLeast(1)

    /** [stop] when the run would not fit and is not [allowed] (`--over-capacity`); [message] says why, or null when it fits. */
    data class Advice(
        val stop: Boolean,
        val message: String?,
    )

    fun advise(
        free: Long,
        need: Long,
        allowed: Boolean,
    ): Advice {
        val sizes = "about ${EvidenceCleanup.size(need)} of evidence, ${EvidenceCleanup.size(free)} free on this disk"
        return when {
            free < need && !allowed -> {
                Advice(
                    stop = true,
                    message =
                        "This run may write $sizes, so it stops before a browser opens. Free space (petek storage, petek clean), " +
                            "keep less (PETEK_EVIDENCE=minimal) or allow it with --over-capacity.",
                )
            }

            free < need -> {
                Advice(false, "This run may write $sizes; it goes on as allowed, and keeps only the minimum once the disk is nearly full.")
            }

            free < need * 2 || free < LOW_FREE -> {
                Advice(false, "This run may write $sizes; petek clean frees space.")
            }

            else -> {
                Advice(false, null)
            }
        }
    }

    /** Below this much free space a running test keeps only the minimum ([EvidenceLevel.MINIMAL]) and says so. */
    const val NEARLY_FULL: Long = 1024L * 1024 * 1024
    private const val LOW_FREE: Long = 2L * 1024 * 1024 * 1024
    private const val KB = 1024L
}
