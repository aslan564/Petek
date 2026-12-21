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

import az.petek.evidence.domain.EvidenceFolders
import az.petek.evidence.domain.Retention
import az.petek.evidence.domain.RetentionDecision
import az.petek.evidence.domain.RetentionPolicy
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.Locale

private val logger = KotlinLogging.logger {}

/** Plans and applies the evidence limits over the run folders ([Retention]); shared by `petek clean` and the runs. */
class EvidenceCleanup(
    private val folders: EvidenceFolders,
    private val now: () -> Instant,
) {
    suspend fun plan(policy: RetentionPolicy): List<RetentionDecision> = Retention.plan(folders.footprints(), policy, now())

    /** Deletes the planned folders; a folder that cannot be deleted is logged and skipped. Returns those deleted. */
    suspend fun apply(plan: List<RetentionDecision>): List<RetentionDecision> =
        withContext(Dispatchers.IO) {
            plan.filter { decision ->
                runCatching { folders.delete(decision.run.runId) }
                    .onFailure { logger.warn { "could not delete the evidence of ${decision.run.runId}: ${it.message}" } }
                    .isSuccess
            }
        }

    companion object {
        /** `1.4 GB`, `820 MB`, `12 KB`. */
        fun size(bytes: Long): String {
            val units = listOf("B", "KB", "MB", "GB", "TB")
            var value = bytes.toDouble()
            var unit = 0
            while (value >= KILO && unit < units.lastIndex) {
                value /= KILO
                unit++
            }
            return if (unit <= 1) "${value.toLong()} ${units[unit]}" else String.format(Locale.ROOT, "%.1f %s", value, units[unit])
        }

        private const val KILO = 1024.0
    }
}
