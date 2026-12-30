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

package az.petek.evidence.domain

import az.petek.core.ids.RunId
import java.time.Duration
import java.time.Instant

/**
 * One run's folder in the evidence directory: when it started (the folder's age when the database does not know it),
 * how it ended ([result] null: no record), its scenario, its size on disk and whether the owner kept it (`petek keep`).
 */
data class RunFootprint(
    val runId: RunId,
    val startedAt: Instant,
    val result: RunResult?,
    val campaignName: String?,
    val bytes: Long,
    val kept: Boolean,
)

/**
 * How long evidence stays (`PETEK_KEEP_DAYS`, `PETEK_KEEP_RUNS`, `PETEK_EVIDENCE_MAX_GB`, `PETEK_KEEP_FAILED_DAYS`).
 * Null is no limit; with none set, nothing is ever deleted by itself.
 */
data class RetentionPolicy(
    val keepDays: Int? = null,
    val keepRuns: Int? = null,
    val maxBytes: Long? = null,
    /** A failed or aborted run younger than this stays even past [keepDays]. */
    val keepFailedDays: Int? = null,
) {
    val isOff: Boolean get() = keepDays == null && keepRuns == null && maxBytes == null
}

/** A run folder to delete and why. */
data class RetentionDecision(
    val run: RunFootprint,
    val reason: String,
)

/**
 * Which run folders a [RetentionPolicy] lets go, oldest first. Never: a run still going ([RunResult.RUNNING]), a run the
 * owner kept, and the newest finished run of each scenario, which `petek compare` and the visual check use as the
 * baseline. Only folders go; the run's records stay in the database, so its history and `petek report` still know it.
 */
object Retention {
    fun plan(
        runs: List<RunFootprint>,
        policy: RetentionPolicy,
        now: Instant,
    ): List<RetentionDecision> {
        if (policy.isOff) return emptyList()
        val newestFirst = runs.sortedByDescending { it.startedAt }
        val baselines =
            newestFirst
                .filter { it.result != null && it.result != RunResult.RUNNING && it.campaignName != null }
                .distinctBy { it.campaignName }
                .map { it.runId }
                .toSet()
        val protected = newestFirst.filter { it.result == RunResult.RUNNING || it.kept || it.runId in baselines }.map { it.runId }.toSet()
        val chosen = LinkedHashMap<RunId, RetentionDecision>()

        policy.keepDays?.let { days ->
            newestFirst.filter { it.runId !in protected && isOlder(it, days, now) && !keptAsFailure(it, policy, now) }.forEach {
                chosen[it.runId] = RetentionDecision(it, "older than $days days")
            }
        }
        policy.keepRuns?.let { count ->
            newestFirst.drop(count).filter { it.runId !in protected && it.runId !in chosen }.forEach {
                chosen[it.runId] = RetentionDecision(it, "more than the newest $count runs")
            }
        }
        policy.maxBytes?.let { max ->
            var total = runs.sumOf { it.bytes } - chosen.values.sumOf { it.run.bytes }
            newestFirst.asReversed().filter { it.runId !in protected && it.runId !in chosen }.forEach { run ->
                if (total <= max) return@forEach
                chosen[run.runId] = RetentionDecision(run, SIZE_REASON)
                total -= run.bytes
            }
        }
        return chosen.values.sortedBy { it.run.startedAt }
    }

    private fun isOlder(
        run: RunFootprint,
        days: Int,
        now: Instant,
    ): Boolean = run.startedAt.isBefore(now.minus(Duration.ofDays(days.toLong())))

    private fun keptAsFailure(
        run: RunFootprint,
        policy: RetentionPolicy,
        now: Instant,
    ): Boolean {
        val days = policy.keepFailedDays ?: return false
        val failed = run.result == RunResult.FAILED || run.result == RunResult.ABORTED
        return failed && !isOlder(run, days, now)
    }

    const val SIZE_REASON = "the evidence is above its size limit"
}

/** The evidence directory's run folders, as `petek storage`, `petek clean` and `petek keep` see them. */
interface EvidenceFolders {
    /** Every run folder with its size and what the database knows of it, newest first. */
    suspend fun footprints(): List<RunFootprint>

    /** Bytes under the evidence directory in all (run folders, logs, the database when it lives there). */
    fun totalBytes(): Long

    /** Free bytes on the disk the evidence directory is on. */
    fun freeBytes(): Long

    /** Deletes [runId]'s folder (and the name link beside it) and the joined report made for it ([JOINED]); its records stay in the database. */
    fun delete(runId: RunId)

    /** Marks [runId] as kept, or no longer kept: a kept run is never deleted by a limit. */
    fun keep(
        runId: RunId,
        kept: Boolean,
    )

    companion object {
        /** `<evidence>/joined/<run>/`: the reports of runs of several evidence folders, by the run they were asked for. */
        const val JOINED = "joined"
    }
}
