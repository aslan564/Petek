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

package az.petek.reporting.application

import az.petek.core.error.PetekException
import az.petek.core.ids.RunId
import az.petek.evidence.domain.ArtifactStore
import az.petek.evidence.domain.EvidenceQuery
import az.petek.evidence.domain.RunRecord
import az.petek.evidence.domain.RunRepository
import az.petek.evidence.domain.RunResult
import az.petek.reporting.domain.JoinedReport
import az.petek.reporting.domain.JoinedReportWriter
import az.petek.reporting.domain.JoinedRun
import az.petek.reporting.domain.ReportStore
import az.petek.reporting.domain.StepOutcomes
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/**
 * One report of finished runs that are kept in different evidence stores (`petek report <run> --with <folder>`). It only
 * reads the stores; the page goes into the directory it is given, with links to each run's own report.
 */
class JoinReportsUseCase(
    private val writers: List<JoinedReportWriter>,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** An evidence store and the run of it to take; null: its latest finished one. */
    class Source(
        val folder: Path,
        val runs: RunRepository,
        val query: EvidenceQuery,
        val artifacts: ArtifactStore,
        val runId: RunId?,
    )

    class Result(
        val report: JoinedReport,
        val files: List<Path>,
    )

    /** @throws JoinRefusedException when a store has no finished run to take, or two sources name the same run. */
    suspend fun join(
        sources: List<Source>,
        directory: Path,
    ): Result {
        val chosen = sources.map { it to runOf(it) }
        chosen.groupBy { it.second.runId }.values.firstOrNull { it.size > 1 }?.let { same ->
            throw JoinRefusedException("Run ${same.first().second.runId} is named twice; join runs of different evidence folders.")
        }
        val runs =
            chosen.mapIndexed { index, (source, run) ->
                JoinedRun(
                    number = index + 1,
                    folder = source.folder,
                    model = BuildReportUseCase(source.runs, source.query, source.artifacts).build(run.runId),
                    outcome = StepOutcomes.of(source.query.steps(run.runId), source.query.assertions(run.runId)),
                    reportLink = withContext(io) { linkTo(source, run.runId, directory) },
                )
            }
        val report = JoinedReport(runs)
        val files =
            withContext(io) {
                Files.createDirectories(directory)
                writers.map { it.write(report, directory) }
            }
        return Result(report, files)
    }

    private suspend fun runOf(source: Source): RunRecord {
        val run =
            if (source.runId != null) {
                source.runs.find(source.runId) ?: throw JoinRefusedException("Run '${source.runId}' is not in ${source.folder}.")
            } else {
                source.runs.list(NEWEST).firstOrNull { it.result != RunResult.RUNNING }
                    ?: throw JoinRefusedException("No finished run is recorded in ${source.folder}.")
            }
        if (run.result == RunResult.RUNNING) throw JoinRefusedException("Run ${run.runId} has not finished yet; join it once it has.")
        return run
    }

    /** Relative and percent-encoded; null when the page is not there or no relative way leads to it (another drive). */
    private fun linkTo(
        source: Source,
        runId: RunId,
        directory: Path,
    ): String? {
        val page = ReportLayout.directory(source.artifacts, runId).resolve(ReportStore.LOCAL_ENTRY)
        if (!Files.isRegularFile(page)) return null
        return try {
            directory
                .toAbsolutePath()
                .normalize()
                .relativize(page.toAbsolutePath().normalize())
                .joinToString("/") { URI(null, null, "/$it", null).rawPath.drop(1) }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private companion object {
        /** How many of a store's newest runs are looked through for a finished one. */
        const val NEWEST = 100
    }
}

/** The runs cannot be joined; the message says why. */
class JoinRefusedException(
    message: String,
) : PetekException(message)
