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

package az.petek.app.cli

import az.petek.app.runs.EvidenceCleanup.Companion.size
import az.petek.core.error.PetekException
import az.petek.core.ids.RunId
import az.petek.evidence.domain.RetentionDecision
import az.petek.evidence.domain.RetentionPolicy
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.double
import com.github.ajalt.clikt.parameters.types.int
import com.github.ajalt.clikt.parameters.types.restrictTo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** `petek storage`: how much the evidence takes, its biggest runs, the limits and what they would delete now. */
class StorageCommand : PetekSubcommand("storage") {
    override fun help(context: Context): String =
        "Show how much disk the evidence takes (runs, biggest first), the free space and the evidence limits."

    override suspend fun execute(): Int =
        withContainer { container ->
            val folders = container.evidenceFolders
            val runs = folders.footprints()
            val (total, free) = withContext(Dispatchers.IO) { folders.totalBytes() to folders.freeBytes() }
            val policy = container.config.retention
            val planned = container.evidenceCleanup.plan(policy)
            if (json) {
                emitJson(
                    buildJsonObject {
                        put(
                            "evidenceDir",
                            container.config.evidenceDir
                                .toAbsolutePath()
                                .toString(),
                        )
                        put("totalBytes", total)
                        put("freeBytes", free)
                        put("runs", runs.size)
                        putJsonArray("biggest") {
                            runs.sortedByDescending { it.bytes }.take(BIGGEST).forEach { run ->
                                addJsonObject {
                                    put("runId", run.runId.value)
                                    put("bytes", run.bytes)
                                    put("startedAt", run.startedAt.toString())
                                    put("result", run.result?.name)
                                    put("kept", run.kept)
                                }
                            }
                        }
                        put("limitsSet", !policy.isOff)
                        put("limitsWouldDelete", planned.size)
                    },
                )
                return@withContainer ExitCodes.OK
            }
            echo("Evidence: ${container.config.evidenceDir.toAbsolutePath()}")
            echo("Total: ${size(total)} · free on this disk: ${size(free)} · Runs: ${runs.size}")
            if (runs.isNotEmpty()) {
                echo("")
                echo(
                    TextTable.render(
                        listOf("Run", "Started", "Result", "Size", "Kept"),
                        runs.sortedByDescending { it.bytes }.take(BIGGEST).map { run ->
                            listOf(
                                run.runId.value,
                                run.startedAt.toString().take(DATE_TIME),
                                run.result?.name ?: "-",
                                size(run.bytes),
                                if (run.kept) "yes" else "",
                            )
                        },
                    ),
                )
            }
            echo("")
            echo(limits(policy))
            if (planned.isNotEmpty()) {
                val bytes = size(planned.sumOf { it.run.bytes })
                echo("The limits would delete ${planned.size} run folder(s) now ($bytes); petek clean --yes does it.")
            }
            ExitCodes.OK
        }

    private fun limits(policy: RetentionPolicy): String =
        if (policy.isOff) {
            "Limits: none set, so nothing is deleted by itself (PETEK_KEEP_DAYS, PETEK_KEEP_RUNS, PETEK_EVIDENCE_MAX_GB; or petek clean)."
        } else {
            "Limits: " +
                listOfNotNull(
                    policy.keepDays?.let { "older than $it days go" },
                    policy.keepRuns?.let { "the newest $it runs stay" },
                    policy.maxBytes?.let { "at most ${size(it)}" },
                    policy.keepFailedDays?.let { "failed runs stay $it days" },
                ).joinToString("; ") + "."
        }

    private companion object {
        const val BIGGEST = 10
        const val DATE_TIME = 16
    }
}

/**
 * `petek clean`: deletes run folders past the given limits, or past the configured ones when none is given. Without
 * `--yes` it only says what it would delete. A run still going, a kept run and the newest finished run of each scenario
 * always stay; the runs' records stay in the database.
 */
class CleanCommand : PetekSubcommand("clean") {
    private val olderThan by option("--older-than", help = "delete runs older than N days", metavar = "DAYS").int().restrictTo(min = 0)
    private val keepRuns by option("--keep-runs", help = "keep only the newest N runs", metavar = "N").int().restrictTo(min = 1)
    private val maxSize by option("--max-size", help = "delete the oldest runs until the evidence fits in N gigabytes", metavar = "GB")
        .double()
        .restrictTo(min = 0.0)
    private val keepFailed by option("--keep-failed-days", help = "failed and aborted runs younger than N days stay", metavar = "DAYS")
        .int()
        .restrictTo(min = 1)
    private val yes by option("--yes", help = "really delete (without it the command only lists what it would delete)").flag()

    override fun help(context: Context): String =
        "Delete old run folders from the evidence directory (only lists them without --yes; kept runs and baselines stay)."

    override suspend fun execute(): Int =
        withContainer { container ->
            val given = RetentionPolicy(olderThan, keepRuns, maxSize?.let { (it * BYTES_PER_GB).toLong() }, keepFailed)
            val configured = container.config.retention
            val policy = if (given.isOff) configured.copy(keepFailedDays = keepFailed ?: configured.keepFailedDays) else given
            if (policy.isOff) {
                echo("No limit given and none set in the configuration: use --older-than, --keep-runs or --max-size (see petek storage).")
                return@withContainer ExitCodes.OK
            }
            val cleanup = container.evidenceCleanup
            val plan = cleanup.plan(policy)
            if (plan.isEmpty()) {
                if (json) emitJson(buildJsonObject { put("deleted", 0) }) else echo("Nothing to delete.")
                return@withContainer ExitCodes.OK
            }
            val done = if (yes) cleanup.apply(plan) else emptyList()
            if (json) {
                emitJson(
                    buildJsonObject {
                        put("dryRun", !yes)
                        put(if (yes) "deleted" else "wouldDelete", (if (yes) done else plan).size)
                        put("bytes", (if (yes) done else plan).sumOf { it.run.bytes })
                        putJsonArray("runs") {
                            (if (yes) done else plan).forEach { decision ->
                                addJsonObject {
                                    put("runId", decision.run.runId.value)
                                    put("reason", decision.reason)
                                }
                            }
                        }
                    },
                )
                return@withContainer ExitCodes.OK
            }
            val shown = if (yes) done else plan
            echo(
                (if (yes) "Deleted" else "Would delete") + " ${shown.size} run folder(s), ${size(shown.sumOf { it.run.bytes })}" +
                    (if (yes) "." else "; add --yes to delete them."),
            )
            shown.forEach { echo("  " + line(it)) }
            if (yes && done.size < plan.size) {
                echo("${plan.size - done.size} folder(s) could not be deleted; the reason is in the log.", err = true)
            }
            ExitCodes.OK
        }

    private fun line(decision: RetentionDecision): String =
        listOf(
            decision.run.runId.value,
            decision.run.startedAt
                .toString()
                .take(DATE_TIME),
            size(decision.run.bytes),
            "(${decision.reason})",
        ).joinToString("  ")

    private companion object {
        const val BYTES_PER_GB = 1024.0 * 1024 * 1024
        const val DATE_TIME = 16
    }
}

/** `petek keep <run>`: a kept run is never deleted by `petek clean` or the evidence limits; `--undo` lets it go again. */
class KeepCommand : PetekSubcommand("keep") {
    private val run by argument("run_id", help = "a run id such as run_0192…")
    private val undo by option("--undo", help = "no longer keep the run").flag()

    override fun help(context: Context): String =
        "Keep a run's evidence whatever the limits (petek clean, PETEK_KEEP_*); --undo lets it go."

    override suspend fun execute(): Int =
        withContainer { container ->
            val runId = RunId(run.trim())
            try {
                withContext(Dispatchers.IO) { container.evidenceFolders.keep(runId, kept = !undo) }
            } catch (e: IllegalArgumentException) {
                throw PetekException(e.message ?: "No evidence folder for ${runId.value}")
            }
            val id = runId.value
            echo(if (undo) "$id is no longer kept." else "$id is kept: no limit deletes it (petek keep $id --undo).")
            ExitCodes.OK
        }
}
