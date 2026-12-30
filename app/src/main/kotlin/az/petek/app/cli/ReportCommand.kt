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

import az.petek.app.di.AppContainer
import az.petek.app.runs.EvidenceFolder
import az.petek.core.error.PetekException
import az.petek.core.ids.RunId
import az.petek.evidence.domain.EvidenceFolders
import az.petek.reporting.application.JoinReportsUseCase
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.multiple
import com.github.ajalt.clikt.parameters.options.option
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.file.Path

/**
 * `petek report <run_id|latest>`: rebuilds the Markdown and HTML report of a stored run from its evidence. A finished
 * run is judged only once (at its end); a run that is still RUNNING (or crashed) gets provisional findings in the
 * report and none in the store. With `--pdf` the report is also printed as `report.pdf` by Chromium (Faza 12). Nothing
 * touches the target.
 *
 * `--with <folder>[@<run_id>]` puts runs of other evidence folders beside it in one page (the testers' P21).
 */
class ReportCommand : PetekSubcommand("report") {
    private val run by argument("run_id", help = "a run id such as run_0192…, or 'latest'")
    private val pdf by option("--pdf", help = "also print the report as report.pdf (Chromium's own print)").flag()
    private val shareFull by option(
        "--share-full",
        help = "write share.html with every screenshot of the run inside it (by default only those of what went wrong)",
    ).flag()
    private val with by option(
        "--with",
        metavar = "folder[@run_id]",
        help =
            "another run's evidence folder (its PETEK_EVIDENCE_DIR, or its PETEK_DB file): writes one report of both runs; " +
                "its latest finished run unless a run id follows; can be given several times",
    ).multiple()

    override fun help(context: Context): String = "Regenerate the report of a stored run and print its path."

    override suspend fun execute(): Int =
        withContainer { container ->
            val runId =
                if (run.equals(LATEST, ignoreCase = true)) {
                    container.runs.latest()?.runId ?: throw PetekException("No run is recorded in ${container.config.dbPath} yet")
                } else {
                    RunId(run.trim())
                }
            val others = with.map { EvidenceFolder.of(it, session::resolve) }
            val directory = container.finalizeRun.finalize(runId)
            val share = if (shareFull) container.writeFullShare(runId) else null
            val printed = if (pdf) container.reportPdf.export(runId) else null
            val joined = if (others.isEmpty()) null else join(container, runId, others)
            if (json) {
                emitJson(
                    buildJsonObject {
                        put("runId", runId.value)
                        put("html", directory.resolve(RunCommand.HTML_REPORT).toAbsolutePath().toString())
                        put("markdown", directory.resolve(MARKDOWN_REPORT).toAbsolutePath().toString())
                        share?.let { put("share", it.toAbsolutePath().toString()) }
                        printed?.let { put("pdf", it.toAbsolutePath().toString()) }
                        joined?.let { put("joined", it.toAbsolutePath().toString()) }
                    },
                )
                return@withContainer ExitCodes.OK
            }
            echo("Report of $runId: ${directory.resolve(RunCommand.HTML_REPORT)}")
            echo("Markdown: ${directory.resolve(MARKDOWN_REPORT)}")
            share?.let { echo("Shareable page with every screenshot: $it") }
            printed?.let { echo("PDF: $it") }
            joined?.let { echo("Report of all ${others.size + 1} runs: $it") }
            ExitCodes.OK
        }

    /** One page of [runId] and the [others]' runs, in `<evidence>/joined/<run>/`; the others' folders are only read. */
    private suspend fun join(
        container: AppContainer,
        runId: RunId,
        others: List<EvidenceFolder>,
    ): Path {
        val own =
            JoinReportsUseCase.Source(
                container.config.evidenceDir,
                container.runs,
                container.evidenceQuery,
                container.artifacts,
                runId,
            )
        val opened = mutableListOf<EvidenceFolder.Opened>()
        try {
            val sources = others.map { other -> other.open().also { opened += it }.source }
            val directory =
                container.config.evidenceDir
                    .resolve(EvidenceFolders.JOINED)
                    .resolve(runId.value)
            return container.joinReports
                .join(listOf(own) + sources, directory)
                .files
                .first()
        } finally {
            opened.forEach { it.close() }
        }
    }

    companion object {
        const val LATEST = "latest"
        const val MARKDOWN_REPORT = "report.md"
    }
}
