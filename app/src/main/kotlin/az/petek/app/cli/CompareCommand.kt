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

import az.petek.core.error.PetekException
import az.petek.core.ids.RunId
import az.petek.evidence.domain.ReleaseNames
import az.petek.reporting.application.CompareRunsUseCase
import az.petek.reporting.application.CompareRunsUseCase.Baseline
import az.petek.reporting.domain.ComparisonRefusedException
import az.petek.reporting.domain.RunNotFoundException
import az.petek.reporting.domain.visual.VisualGate
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.choice

/**
 * `petek compare <run_id|latest> [--baseline previous|<run_id>|<release>] [--visual report|fail]`: a finished run against
 * a baseline run of the same scenario (the regression baseline, docs/PLAN.md Faza 14): what broke, what got fixed, what
 * the site made slower, and which pages look different (docs/adr/0014; `--visual fail` counts those as worse).
 * The baseline is the latest earlier run of the scenario, a named run, or the latest run of a release named with
 * `petek run --release`. Writes `report/compare-<baseline run>.html` and `.md` beside the run's report. Exit code 0 when
 * nothing got worse, 1 when something did, 2 when nothing was compared (the runs cannot be compared, or a run is not
 * recorded), so a CI job never reads a typo as a regression. Nothing touches the target.
 */
class CompareCommand : PetekSubcommand("compare") {
    private val run by argument("run_id", help = "the run to compare, e.g. run_0192…, or 'latest'")
    private val baseline by option(
        "--baseline",
        help = "what to compare with: 'previous' (default), a run id, or a release named with petek run --release",
    ).default(ReleaseNames.PREVIOUS)
    private val visual by option(
        "--visual",
        help = "a page that looks different: 'report' (default) shows it, 'fail' also counts it as worse (exit code 1)",
    ).choice("report", "fail").default("report")

    override fun help(context: Context): String =
        "Compare a run with an earlier run of the same scenario (another release): new failures, fixes, slower steps."

    override fun exitCodeFor(error: Exception): Int =
        when (error) {
            is ComparisonRefusedException, is RunNotFoundException, is NoRunRecordedException -> ExitCodes.CONFIG_OR_ABORTED
            else -> super.exitCodeFor(error)
        }

    override suspend fun execute(): Int =
        withContainer { container ->
            val runId =
                if (run.equals(ReportCommand.LATEST, ignoreCase = true)) {
                    container.runs.latest()?.runId ?: throw NoRunRecordedException("No run is recorded in ${container.config.dbPath} yet")
                } else {
                    RunId(run.trim())
                }
            val gate = if (visual == "fail") VisualGate.FAIL else VisualGate.REPORT
            val result = container.compareRuns.compare(runId, choice(baseline), gate)
            if (json) {
                val evidenceRoot =
                    container.artifacts
                        .runDirectory(runId)
                        .toAbsolutePath()
                        .parent
                emitJson(CompareOutput.document(result, evidenceRoot))
            } else {
                CompareOutput.text(result).forEach(::echo)
            }
            if (result.comparison.regressed) ExitCodes.FAILURE else ExitCodes.OK
        }

    private fun choice(text: String): Baseline {
        val value = text.trim()
        return when {
            value.equals(ReleaseNames.PREVIOUS, ignoreCase = true) -> Baseline.Previous
            ReleaseNames.RUN_ID.matches(value) -> Baseline.Run(RunId(value))
            else -> Baseline.Release(value)
        }
    }

    private class NoRunRecordedException(
        message: String,
    ) : PetekException(message)
}
