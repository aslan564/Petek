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

package az.petek.reporting.infrastructure

import az.petek.reporting.domain.ReportModel
import az.petek.reporting.domain.ReportWriter
import az.petek.reporting.domain.StepRow
import az.petek.reporting.domain.causeTally
import java.nio.file.Path

/**
 * The run as JUnit XML (`report/junit.xml`, Faza 12 CI mode): one test case per step row (scenario step × agent), so CI
 * servers show Pətək's steps like unit tests. A lost race and an expected refusal are passes (the step asked for them),
 * a skipped or blocked step is `<skipped>`, a failed or errored one a `<failure>` with its detail. What went wrong inside
 * an action that passed all the same is told in the case's `<system-out>`. Findings go to SARIF.
 */
class JUnitReportWriter : ReportWriter {
    override val fileName: String = "junit.xml"

    override fun write(
        model: ReportModel,
        directory: Path,
    ): Path = ReportFormat.writeFile(directory, fileName, render(model))

    fun render(model: ReportModel): String {
        val rows = model.steps
        val cases = cases(rows)
        val failures = cases.count { it.failed }
        val skipped = cases.count { it.skipped != null }
        val seconds = model.summary.durationMs / MILLIS_PER_SECOND
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<testsuites name=\"").append(xml("Pətək")).append("\" tests=\"").append(cases.size)
            append("\" failures=\"")
                .append(failures)
                .append("\" time=\"")
                .append(seconds)
                .append("\">\n")
            append("  <testsuite name=\"").append(xml(model.run.campaignName)).append("\" tests=\"").append(cases.size)
            append("\" failures=\"").append(failures).append("\" errors=\"0\" skipped=\"").append(skipped)
            append("\" time=\"")
                .append(seconds)
                .append("\" timestamp=\"")
                .append(model.run.startedAt)
                .append("\">\n")
            append("    <properties>\n")
            property("run_id", model.run.runId.value)
            property("target", model.run.target)
            property("workspace_id", model.workspaceId.value)
            property("result", model.run.result.name)
            property("findings", model.findings.size.toString())
            // Checks whose evidence could not decide them (Faza 24.12): the run is not PASSED because of them.
            property("inconclusive", model.summary.assertionsInconclusive.toString())
            property("known_issues", model.shownIssues.size.toString())
            val causes = causeTally(rows)
            property("site_failures", causes.site.toString())
            property("agent_failures", causes.agent.toString())
            property("environment_failures", causes.environment.toString())
            append("    </properties>\n")
            cases.forEach { case -> testCase(model, case) }
            append("  </testsuite>\n</testsuites>\n")
        }
    }

    private fun StringBuilder.property(
        name: String,
        value: String,
    ) {
        append("      <property name=\"")
            .append(xml(name))
            .append("\" value=\"")
            .append(xml(value))
            .append("\"/>\n")
    }

    /**
     * One test case per tester and scenario step: the step's own record and the agent's actions inside it are rows of
     * the step table, but a CI system counts tests, so one failed step is one failure. The case failed when any of its
     * rows failed (as the stability table judges a step), where an action is judged by its own record and not by the calls
     * inside it ([StepRow.partOfAction]): the agent may have recovered from one. It was skipped when no such record judged anything, and lasted as long as its
     * longest row, the step's own record that spans the others.
     */
    private class Case(
        val rows: List<StepRow>,
    ) {
        val first: StepRow = rows.first()
        private val decisive: List<StepRow> = rows.filterNot { it.partOfAction }.ifEmpty { rows }
        val failed: Boolean = decisive.any(::failed)
        val failures: List<StepRow> = rows.filter(::failed)

        /** The action's own record when nothing in the case was judged; what its calls did on the way is no verdict. */
        val skipped: StepRow? = decisive.first().takeIf { decisive.all { row -> row.status in SKIPPED_STATUSES } }
        val durationMs: Long = rows.maxOf { it.durationMs }

        /** The longest failed row (the step's own record) names the failure; the body keeps every failed row's detail. */
        val failure: StepRow? = if (failed) decisive.filter(::failed).maxByOrNull { it.durationMs } else null

        /** What failed inside although the step passed. */
        val recovered: List<String> = if (failed) emptyList() else failures.map { it.detail ?: it.status }.distinct()
    }

    private fun cases(rows: List<StepRow>): List<Case> = rows.groupBy { it.scenarioStep to it.agentId }.values.map(::Case)

    private fun StringBuilder.testCase(
        model: ReportModel,
        case: Case,
    ) {
        val row = case.first
        val who = ReportFormat.agent(row.agentId, row.agentName)
        append("    <testcase classname=\"").append(xml("${model.run.campaignName}.${row.scenarioStep}")).append("\" name=\"")
        append(xml("${row.scenarioStep} · $who")).append("\" time=\"").append(case.durationMs / MILLIS_PER_SECOND).append("\"")
        val failure = case.failure
        when {
            failure != null -> {
                val message = failure.detail ?: failure.status
                val body = (listOf(failure) + case.failures).map { it.detail ?: it.status }.distinct().joinToString("\n")
                append(">\n      <failure message=\"").append(xml(message)).append("\" type=\"").append(failure.status)
                append("\">").append(xml(body)).append("</failure>\n    </testcase>\n")
            }

            case.skipped != null -> {
                append(
                    ">\n      <skipped message=\"",
                ).append(xml(case.skipped.detail ?: case.skipped.status)).append("\"/>\n    </testcase>\n")
            }

            case.recovered.isNotEmpty() -> {
                val note = "Went wrong inside, and the step went on: ${case.recovered.joinToString("\n")}"
                append(">\n      <system-out>").append(xml(note)).append("</system-out>\n    </testcase>\n")
            }

            else -> {
                append("/>\n")
            }
        }
    }

    private companion object {
        fun failed(row: StepRow): Boolean = row.status in FAILED_STATUSES && !row.lostRace && !row.refused

        const val MILLIS_PER_SECOND = 1000.0
        val FAILED_STATUSES = setOf("FAILED", "ERROR")
        val SKIPPED_STATUSES = setOf("SKIPPED", "BLOCKED")
        private val INVALID_XML = Regex("[^\\u0009\\u000A\\u000D\\u0020-\\uD7FF\\uE000-\\uFFFD]")

        fun xml(text: String): String =
            INVALID_XML
                .replace(text, "")
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;")
    }
}
