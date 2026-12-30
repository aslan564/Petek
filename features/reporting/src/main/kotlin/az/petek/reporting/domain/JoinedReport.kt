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

package az.petek.reporting.domain

import az.petek.evidence.domain.FindingClass
import az.petek.evidence.domain.FindingRecord
import az.petek.evidence.domain.RunResult
import java.nio.file.Path

/** One run of a [JoinedReport]: its own report model, how its steps ended, and the evidence folder it came from. */
class JoinedRun(
    /** Its place in the joined report, from 1. */
    val number: Int,
    val folder: Path,
    val model: ReportModel,
    val outcome: StepOutcomes.Outcome,
    /** The run's own report page seen from the joined one; null when that page is not there. */
    val reportLink: String?,
)

/** The same finding, once, with the runs and how many testers in all saw it. */
data class JoinedFinding(
    val findingClass: FindingClass,
    val shelf: Shelf,
    val scenarioStep: String,
    val text: String,
    /** [JoinedRun.number]s, ascending. */
    val runs: List<Int>,
    /** Testers of each run, summed: two runs have testers of their own even under one id. */
    val testers: Int,
)

/**
 * How a scenario step ended in one run ([KNOWN_ISSUE]: it passed, but the site still differs as a `known_issue` note says); null in [JoinedStep.outcomes] when the run says nothing about it.
 */
enum class JoinedOutcome { PASSED, KNOWN_ISSUE, SITE, AGENT, ENVIRONMENT }

data class JoinedStep(
    val scenarioStep: String,
    /** One entry per run, in the runs' order. */
    val outcomes: List<JoinedOutcome?>,
)

/**
 * Runs of different evidence stores in one report (the testers' P21): two passes that went side by side, each in a store
 * of its own. Nothing is judged again; what each run recorded is set next to the others and a finding they share is told once.
 */
class JoinedReport(
    val runs: List<JoinedRun>,
) {
    /**
     * The step as this report names it. Runs of different scenarios or sites may both have a step `login`, which are
     * two steps and not one: then the scenario's name, or the site, stands before it.
     */
    private fun JoinedRun.named(step: String): String {
        val others = runs.map { it.model.run }
        val from =
            listOfNotNull(
                model.run.campaignName.takeIf { others.distinctBy { it.campaignName }.size > 1 },
                model.run.target.takeIf { others.distinctBy { it.target }.size > 1 },
            )
        return (from + step).joinToString(" / ")
    }

    /** The gravest of the runs' results: one failed run fails the whole. */
    val result: RunResult = runs.map { it.model.run.result }.minBy { GRAVITY.indexOf(it) }

    /** The site's first, then what a person should look at, then what Pətək could not do; most often seen first in each. */
    val findings: List<JoinedFinding> =
        runs
            .flatMap { run -> run.model.findings.map { run to it } }
            .groupBy { (run, finding) -> Triple(finding.findingClass, run.named(finding.scenarioStep), textOf(finding)) }
            .map { (key, seen) ->
                JoinedFinding(
                    findingClass = key.first,
                    shelf = Shelf.of(seen.first().second),
                    scenarioStep = key.second,
                    text = key.third,
                    runs = seen.map { it.first.number }.distinct().sorted(),
                    testers = seen.mapNotNull { (run, finding) -> finding.agentId?.let { run.number to it } }.distinct().size,
                )
            }.sortedWith(
                compareBy<JoinedFinding> { SHELVES.indexOf(it.shelf) }.thenByDescending { it.runs.size }.thenByDescending { it.testers },
            )

    /** Every step any run passed or failed, in the order the runs' own reports list them. */
    val steps: List<JoinedStep> =
        runs
            .flatMap { run ->
                val judged = run.outcome.passed + run.outcome.failed.keys
                run.model.steps
                    .map { it.scenarioStep }
                    .filter { it in judged }
                    .plus(judged)
                    .map { run.named(it) }
            }.distinct()
            .map { step -> JoinedStep(step, runs.map { outcomeOf(it, step) }) }

    private fun outcomeOf(
        run: JoinedRun,
        named: String,
    ): JoinedOutcome? {
        val step = (run.outcome.passed + run.outcome.failed.keys).firstOrNull { run.named(it) == named } ?: return null
        return when (run.outcome.failed[step]) {
            FailureCause.SITE -> JoinedOutcome.SITE
            FailureCause.AGENT -> JoinedOutcome.AGENT
            FailureCause.ENVIRONMENT -> JoinedOutcome.ENVIRONMENT
            null -> if (step in run.outcome.known) JoinedOutcome.KNOWN_ISSUE else JoinedOutcome.PASSED
        }
    }

    /** The note of most classes is one sentence for all of a kind; what was seen (B) and what the site says (C) tell them apart. */
    private fun textOf(finding: FindingRecord): String {
        if (finding.findingClass == FindingClass.SITE_CHECK) return SiteProblems.saw(finding)
        val seen = listOfNotNull(finding.b, finding.c).filter { it.isNotBlank() && it !in finding.note }
        return (listOf(finding.note) + seen).joinToString(" · ")
    }

    private companion object {
        val GRAVITY = listOf(RunResult.FAILED, RunResult.ABORTED, RunResult.RUNNING, RunResult.PASSED)
        val SHELVES = listOf(Shelf.SITE_BUG, Shelf.INVESTIGATE, Shelf.TOOL_GAP)
    }
}

/** Writes one format of a [JoinedReport] into a directory and returns the written file. */
interface JoinedReportWriter {
    fun write(
        report: JoinedReport,
        directory: Path,
    ): Path
}
