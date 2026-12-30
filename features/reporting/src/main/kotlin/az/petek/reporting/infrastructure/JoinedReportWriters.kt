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

import az.petek.reporting.domain.CauseTally
import az.petek.reporting.domain.JoinedFinding
import az.petek.reporting.domain.JoinedOutcome
import az.petek.reporting.domain.JoinedReport
import az.petek.reporting.domain.JoinedReportWriter
import az.petek.reporting.domain.JoinedRun
import az.petek.reporting.domain.Shelf
import az.petek.reporting.domain.causeTally
import kotlinx.html.FlowContent
import kotlinx.html.a
import kotlinx.html.body
import kotlinx.html.div
import kotlinx.html.h1
import kotlinx.html.h2
import kotlinx.html.head
import kotlinx.html.header
import kotlinx.html.html
import kotlinx.html.main
import kotlinx.html.meta
import kotlinx.html.p
import kotlinx.html.section
import kotlinx.html.span
import kotlinx.html.stream.appendHTML
import kotlinx.html.style
import kotlinx.html.table
import kotlinx.html.tbody
import kotlinx.html.td
import kotlinx.html.th
import kotlinx.html.thead
import kotlinx.html.title
import kotlinx.html.tr
import kotlinx.html.unsafe
import java.nio.file.Path

/** The joined report's words and numbers (Azerbaijani, like the report), the same in both formats. */
internal class JoinedText(
    val report: JoinedReport,
) {
    val title = "Pətək: ${report.runs.size} run-ın ortaq hesabatı"
    val runHeads = listOf("№", "Run", "Ssenari", "Sayt", "Qovluq", "Nəticə", "Addımlar", "Tapıntı", "Səbəb", "Müddət")
    val findingHeads = listOf("Kimin", "Addım", "Nə görünüb", "Run", "Tester")
    val stepHeads = listOf("Addım") + report.runs.map { "Run ${it.number}" }
    val noFindings = "Tapıntı yoxdur."

    val summary: List<Pair<String, String>>
        get() {
            val tallies = report.runs.map { causeTally(it.model.steps) }
            val causes = CauseTally(tallies.sumOf { it.site }, tallies.sumOf { it.agent }, tallies.sumOf { it.environment })
            return listOf(
                "Nəticə" to ReportFormat.runResult(report.result),
                "Addımlar" to steps(report.runs.sumOf { it.model.summary.stepsPassed }, report.runs.sumOf { it.model.summary.stepsFailed }),
                "Səbəb" to causes.line(),
                "Tapıntı" to "${report.findings.size} (təkrarlanan bir dəfə sayılır)",
                "Tester" to report.runs.sumOf { it.model.summary.agents }.toString(),
            )
        }

    fun run(run: JoinedRun): List<String> {
        val record = run.model.run
        val totals = run.model.summary
        return listOf(
            run.number.toString(),
            record.runId.value,
            record.campaignName,
            record.target,
            // The page is made to be passed on: the folder's own name is enough, not where it lies on this machine.
            run.folder
                .toList()
                .takeLast(2)
                .joinToString("/"),
            ReportFormat.runResult(run.model),
            steps(totals.stepsPassed, totals.stepsFailed),
            run.model.findings.size
                .toString(),
            causeTally(run.model.steps).line(),
            ReportFormat.duration(totals.durationMs),
        )
    }

    fun finding(finding: JoinedFinding): List<String> =
        listOf(
            when (finding.shelf) {
                Shelf.SITE_BUG -> "sayt"
                Shelf.INVESTIGATE -> "insan baxmalıdır"
                Shelf.TOOL_GAP -> "Pətəkin özü edə bilmədi"
            },
            finding.scenarioStep,
            finding.text,
            finding.runs.joinToString(", "),
            finding.testers.toString(),
        )

    fun outcome(value: JoinedOutcome?): String =
        when (value) {
            JoinedOutcome.PASSED -> "keçdi"
            JoinedOutcome.KNOWN_ISSUE -> "keçdi, bilinən xəta ilə"
            JoinedOutcome.SITE -> "keçmədi: sayt"
            JoinedOutcome.AGENT -> "keçmədi: tester"
            JoinedOutcome.ENVIRONMENT -> "keçmədi: mühit"
            null -> ReportFormat.NONE
        }

    private fun steps(
        passed: Int,
        failed: Int,
    ): String = "keçdi $passed · keçmədi $failed"
}

/** The joined report as one page (`index.html`) in the report's own look; all data goes through kotlinx.html escaping. */
class JoinedReportHtmlWriter : JoinedReportWriter {
    override fun write(
        report: JoinedReport,
        directory: Path,
    ): Path = ReportFormat.writeFile(directory, "index.html", render(report))

    fun render(report: JoinedReport): String {
        val text = JoinedText(report)
        return buildString {
            append("<!DOCTYPE html>\n")
            appendHTML().html {
                attributes["lang"] = "az"
                head {
                    meta(charset = "utf-8")
                    meta(name = "viewport", content = "width=device-width, initial-scale=1")
                    meta(name = "color-scheme", content = "light dark")
                    title(text.title)
                    style { unsafe { raw(HtmlReportWriter.CSS) } }
                }
                body {
                    div("wrap") {
                        header("page-header") { h1 { +text.title } }
                        main { sections(text) }
                    }
                }
            }
        }
    }

    private fun FlowContent.sections(text: JoinedText) {
        val report = text.report
        section {
            h2 { +"Xülasə" }
            text.summary.forEach { (name, value) -> p { +"$name: $value" } }
        }
        section {
            h2 { +"Run-lar" }
            grid(text.runHeads) {
                report.runs.forEach { run ->
                    tr {
                        text.run(run).forEachIndexed { column, value ->
                            val link = run.reportLink.takeIf { column == RUN_COLUMN }?.let(ReportFormat::safeLink)
                            td { if (link == null) +value else a(href = link) { +value } }
                        }
                    }
                }
            }
        }
        section {
            h2 { +"Tapıntılar (${report.findings.size})" }
            if (report.findings.isEmpty()) {
                p { +text.noFindings }
            } else {
                grid(text.findingHeads) { report.findings.forEach { row -> tr { text.finding(row).forEach { td { +it } } } } }
            }
        }
        section {
            h2 { +"Addımlar (${report.steps.size})" }
            grid(text.stepHeads) {
                report.steps.forEach { step ->
                    tr {
                        td { +step.scenarioStep }
                        step.outcomes.forEach { td { span("pill ${tone(it)}") { +text.outcome(it) } } }
                    }
                }
            }
        }
    }

    private fun FlowContent.grid(
        heads: List<String>,
        rows: kotlinx.html.TBODY.() -> Unit,
    ) {
        div("scroll") {
            table {
                thead { tr { heads.forEach { th { +it } } } }
                tbody { rows() }
            }
        }
    }

    private fun tone(value: JoinedOutcome?): String =
        when (value) {
            JoinedOutcome.PASSED -> "ok"
            JoinedOutcome.SITE -> "bad"
            JoinedOutcome.AGENT, JoinedOutcome.ENVIRONMENT, JoinedOutcome.KNOWN_ISSUE -> "warn"
            null -> "muted"
        }

    private companion object {
        const val RUN_COLUMN = 1
    }
}

/** The joined report as Markdown (`report.md`), for a CI job summary or a message. */
class JoinedReportMarkdownWriter : JoinedReportWriter {
    override fun write(
        report: JoinedReport,
        directory: Path,
    ): Path = ReportFormat.writeFile(directory, "report.md", render(report))

    fun render(report: JoinedReport): String {
        val text = JoinedText(report)
        return buildString {
            appendLine("# ${text.title}\n")
            text.summary.forEach { (name, value) -> appendLine("- $name: ${MarkdownReportWriter.md(value)}") }
            appendLine("\n## Run-lar\n")
            grid(text.runHeads, report.runs.map(text::run))
            appendLine("\n## Tapıntılar (${report.findings.size})\n")
            if (report.findings.isEmpty()) appendLine(text.noFindings) else grid(text.findingHeads, report.findings.map(text::finding))
            appendLine("\n## Addımlar (${report.steps.size})\n")
            grid(text.stepHeads, report.steps.map { step -> listOf(step.scenarioStep) + step.outcomes.map(text::outcome) })
        }
    }

    private fun StringBuilder.grid(
        heads: List<String>,
        rows: List<List<String>>,
    ) {
        appendLine(heads.joinToString(" | ", "| ", " |"))
        appendLine(heads.joinToString("|", "|", "|") { "---" })
        rows.forEach { row -> appendLine(row.joinToString(" | ", "| ", " |", transform = MarkdownReportWriter::md)) }
    }
}
