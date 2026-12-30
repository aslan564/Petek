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

import az.petek.evidence.domain.FindingRecord
import az.petek.reporting.domain.ReportModel
import az.petek.reporting.domain.ReportWriter
import az.petek.reporting.domain.causeTally
import az.petek.reporting.infrastructure.ReportFormat.NONE
import java.nio.file.Path

/**
 * Writes `report.md`: the same sections as the HTML report, readable raw in a terminal and rendered on a code host.
 * Every value that came from the target, the LLM or the scenario is escaped, so it can neither break a table nor
 * inject HTML or links into a rendered view. Public because the composition root assembles the writer list.
 */
class MarkdownReportWriter : ReportWriter {
    override val fileName: String = "report.md"

    override fun write(
        model: ReportModel,
        directory: Path,
    ): Path = ReportFormat.writeFile(directory, fileName, render(model))

    /** The Markdown document for [model]. */
    fun render(model: ReportModel): String =
        buildString {
            header(model)
            summary(model)
            findings(model)
            explorerNotes(model)
            knownIssues(model)
            steps(model)
            dbChecks(model)
            latency(model)
            pageSpeed(model)
            stability(model)
            rollCall(model)
            failedAgents(model)
            usage(model)
        }

    private fun StringBuilder.header(model: ReportModel) {
        val run = model.run
        line("# ${md(ReportFormat.title(model))}")
        line()
        table(
            listOf("", ""),
            listOfNotNull(
                listOf("Run", md(run.runId.value)),
                listOf("Hədəf", md(run.target)),
                run.openTesting?.let { listOf("Sayt", md(ReportFormat.openTesting(it))) },
                listOf("Başladı", ReportFormat.instant(run.startedAt)),
                listOf("Bitdi", ReportFormat.instant(run.endedAt)),
                listOf("Nəticə", ReportFormat.runResult(model)),
                listOf("Seed", run.seed.toString()),
                run.repeatGroup?.let { listOf("Təkrar qrupu", md(it) + (run.repeatIndex?.let { i -> " (#$i)" } ?: "")) },
            ),
        )
    }

    private fun StringBuilder.summary(model: ReportModel) {
        val s = model.summary
        section("Xülasə")
        table(
            listOf("Göstərici", "Dəyər"),
            listOf(
                listOf("Keçən addımlar", s.stepsPassed.toString()),
                listOf("Keçməyən addımlar", s.stepsFailed.toString()),
                listOf("Səbəb", causeTally(model.steps).line()),
                listOf(
                    "Assertlər",
                    "${s.assertionsPassed} keçdi · ${s.assertionsFailed} keçmədi · ${s.assertionsSkipped} ötürüldü" +
                        (if (s.assertionsNotApplicable > 0) " · ${s.assertionsNotApplicable} N/A (oracle yoxdur)" else "") +
                        (if (s.assertionsInconclusive > 0) " · ${s.assertionsInconclusive} ${ReportFormat.INCONCLUSIVE}" else "") +
                        (if (s.assertionsKnown > 0) " · ${s.assertionsKnown} ${ReportFormat.KNOWN}" else ""),
                ),
                listOf(
                    "Tapıntılar",
                    model.findings.size.toString() + ReportFormat.findingsByShelf(model.findings)?.let { " ($it)" }.orEmpty(),
                ),
                listOf("Testerlər", ReportFormat.rollCallLine(model)),
                listOf("Müddət", ReportFormat.duration(s.durationMs)),
                listOf(
                    "Tokenlər",
                    "giriş ${ReportFormat.count(s.inputTokens)} · keşdən ${ReportFormat.count(s.cacheReadTokens)} · " +
                        "çıxış ${ReportFormat.count(s.outputTokens)}",
                ),
                listOf("Xərc", ReportFormat.cost(s.costUsd)),
                listOf("Real-time nəqliyyat", s.realtimeTransports.joinToString(", ") { md(it) }.ifEmpty { NONE }),
            ),
        )
        model.rollCall.abortReason?.let { paragraph("**Run vaxtından əvvəl dayandı:** ${md(it)}") }
        model.rollCall.overCapacity?.let { paragraph("**Diqqət:** ${md(ReportFormat.overCapacity(it))}") }
        model.rollCall.otherOrigins
            .takeIf { it.isNotEmpty() }
            ?.let { paragraph("**Diqqət:** ${md(ReportFormat.otherOrigins(it))}") }
        // What the scenario left unchecked, in the summary itself (2026-09-30).
        if (model.coverage.isNotEmpty()) {
            paragraph("**${ReportFormat.COVERAGE_TITLE} (${model.coverage.size}):**")
            model.coverage.forEach { line("- ${md(it)}") }
            line()
        }
    }

    private fun StringBuilder.findings(model: ReportModel) {
        section("Tapıntılar (${model.findings.size})")
        if (model.findings.isEmpty()) return paragraph("Tapıntı yoxdur: bütün mənbələr uyğun gəlir.")
        model.findings.forEachIndexed { i, finding -> finding(model, i + 1, finding) }
    }

    private fun StringBuilder.explorerNotes(model: ReportModel) {
        if (model.explorerNotes.isEmpty()) return
        section("${ReportFormat.EXPLORER_NOTES_TITLE} (${model.explorerNotes.size})")
        paragraph(ReportFormat.EXPLORER_NOTES_NOTE)
        model.explorerNotes.forEach { line("- ${md(it)}") }
        line()
    }

    private fun StringBuilder.finding(
        model: ReportModel,
        number: Int,
        finding: FindingRecord,
    ) {
        val agent = finding.agentId?.value
        val who = ReportFormat.agent(agent, ReportFormat.agentName(model, agent))
        line("### $number. ${ReportFormat.findingClass(finding.findingClass)} · ${md(finding.scenarioStep)} · ${md(who)}")
        line()
        table(
            listOf("Mənbə", "Dəyər"),
            listOf(
                listOf("A: göndərən", md(finding.a ?: NONE)),
                listOf("B: alan", md(finding.b ?: NONE)),
                listOf("C: oracle", md(finding.c ?: NONE)),
                listOf("Sübut səviyyəsi", ReportFormat.evidenceTier(finding.evidenceTier)),
            ),
        )
        paragraph("Qeyd: ${md(finding.note)}")
        val evidence = evidenceLinks(model, finding.artifactIds.map { it.value })
        paragraph("Sübut: ${evidence.ifEmpty { NONE }}")
    }

    private fun StringBuilder.knownIssues(model: ReportModel) {
        if (model.knownIssues.isEmpty()) return
        section("${ReportFormat.KNOWN_TITLE} (${model.knownIssues.size})")
        paragraph(ReportFormat.KNOWN_INTRO)
        table(ReportFormat.KNOWN_COLUMNS, ReportFormat.knownRows(model).map { row -> row.map(::md) })
    }

    private fun StringBuilder.steps(model: ReportModel) {
        section("Addımlar (${model.steps.size})")
        if (model.steps.isEmpty()) return paragraph("Addım qeydə alınmayıb.")
        table(
            listOf("Addım", "Agent", "Növ", "Nəticə", "Müddət", "Detal", "Screenshot"),
            model.steps.map { row ->
                listOf(
                    md(row.scenarioStep),
                    md(ReportFormat.agent(row.agentId, row.agentName)),
                    row.kind.lowercase(),
                    ReportFormat.stepStatus(row),
                    ReportFormat.duration(row.durationMs),
                    md(row.detail ?: NONE),
                    link(model, row.screenshot) ?: NONE,
                )
            },
        )
    }

    private fun StringBuilder.dbChecks(model: ReportModel) {
        val checks = model.steps.filter(ReportFormat::isDbCheck)
        if (checks.isEmpty()) return
        section("${ReportFormat.DB_CHECKS_TITLE} (${checks.size})")
        paragraph(ReportFormat.DB_CHECKS_INTRO)
        table(
            listOf("Yoxlama", "Nəticə", "Müddət", "Detal"),
            checks.map { row ->
                listOf(
                    md(ReportFormat.dbCheckName(row)),
                    ReportFormat.stepStatus(row),
                    ReportFormat.duration(row.durationMs),
                    md(row.detail ?: NONE),
                )
            },
        )
    }

    private fun StringBuilder.latency(model: ReportModel) {
        section("Real-time gecikmə")
        if (model.latency.isEmpty()) return paragraph("Real-time hadisəsi olmayıb.")
        table(
            listOf("Hadisə", "Alanlar", "Çatdı", "Orta", "p95", "Maks", "Çatmayanlar"),
            model.latency.map { stats ->
                listOf(
                    md(stats.event),
                    stats.receivers.toString(),
                    stats.received.toString(),
                    ReportFormat.latency(stats.avgMs),
                    ReportFormat.latency(stats.p95Ms),
                    ReportFormat.latency(stats.maxMs),
                    stats.missing.joinToString(", ") { md(it) }.ifEmpty { NONE },
                )
            },
        )
        model.latency.filter { it.perReceiverMs.isNotEmpty() }.forEach { stats ->
            val perReceiver = stats.perReceiverMs.entries.joinToString(", ") { (agent, ms) -> "${md(agent)} ${ReportFormat.latency(ms)}" }
            line("- **${md(stats.event)}**: $perReceiver")
        }
        line()
    }

    private fun StringBuilder.pageSpeed(model: ReportModel) {
        if (model.pageSpeed.isEmpty() && model.screenChanges.isEmpty()) return
        section(ReportFormat.PAGE_SPEED_TITLE)
        if (model.pageSpeed.isNotEmpty()) loadedPages(model)
        if (model.screenChanges.isNotEmpty()) {
            line("### ${ReportFormat.SCREENS_TITLE}")
            line()
            paragraph(ReportFormat.SCREENS_NOTE)
            table(
                ReportFormat.SCREENS_COLUMNS,
                model.screenChanges.map {
                    listOf(md(it.page), it.testers.toString(), it.changes.toString(), ReportFormat.latency(it.settledMs))
                },
            )
            line()
        }
    }

    private fun StringBuilder.loadedPages(model: ReportModel) {
        paragraph(ReportFormat.PAGE_SPEED_NOTE)
        table(
            ReportFormat.PAGE_SPEED_COLUMNS,
            model.pageSpeed.map { row ->
                listOf(
                    md(row.page + (row.device?.let { " ($it)" } ?: "")),
                    row.testers.toString(),
                    ReportFormat.latency(row.ttfbMs),
                    ReportFormat.latency(row.domContentLoadedMs),
                    ReportFormat.latency(row.loadMs),
                    ReportFormat.latency(row.largestPaintMs),
                    ReportFormat.shift(row.layoutShift),
                )
            },
        )
        line()
    }

    private fun StringBuilder.stability(model: ReportModel) {
        val rows = model.stability ?: return
        section("Stabillik")
        if (rows.isEmpty()) return paragraph("Təkrar qrupunda addım yoxdur.")
        table(
            listOf("Addım", "Run-lar", "Keçdi", "Keçmə faizi", "Vəziyyət"),
            rows.map { row ->
                listOf(
                    md(row.scenarioStep),
                    row.runs.toString(),
                    row.passed.toString(),
                    ReportFormat.percent(row.passRate),
                    ReportFormat.stability(row),
                )
            },
        )
    }

    private fun StringBuilder.rollCall(model: ReportModel) {
        val call = model.rollCall
        section(ReportFormat.ROLL_CALL_TITLE)
        paragraph(ReportFormat.rollCallLine(model))
        if (!call.recorded) paragraph("**Diqqət:** ${ReportFormat.ROLL_CALL_MISSING}")
        if (call.complete && call.idle.isEmpty()) return paragraph(ReportFormat.ALL_FINISHED)
        if (call.uncovered.isNotEmpty()) {
            paragraph("**Heç kimin icra etmədiyi addımlar (${call.uncovered.size})**")
            table(listOf("Addım", "Səbəb"), call.uncovered.map { listOf(md(it.scenarioStep), md(it.reason)) })
        }
        if (call.notReached.isNotEmpty()) {
            paragraph("**Çatılmayan addımlar (${call.notReached.size})**")
            table(
                listOf("Addım", "Testerlər", "Səbəb"),
                call.notReached.groupBy { Triple(it.scenarioStep, it.key, it.reason) }.map { (key, rows) ->
                    listOf(
                        md(key.first),
                        md(rows.joinToString(", ") { it.agentId }),
                        md("${ReportFormat.notReached(key.second)}: ${key.third}"),
                    )
                },
            )
        }
        if (call.idle.isNotEmpty()) {
            paragraph("Ssenarinin heç bir addım vermədiyi testerlər (${call.idle.size}): ${md(call.idle.joinToString(", "))}")
        }
    }

    private fun StringBuilder.failedAgents(model: ReportModel) {
        val (siteChecks, agents) = model.failedAgents.partition { it.site }
        section("Uğursuz agentlər (${agents.size})")
        if (agents.isEmpty()) {
            paragraph(if (model.rollCall.complete) "Bütün agentlər addımlarını tamamladı." else "Uğursuz agent yoxdur.")
        } else {
            table(
                listOf("Agent", "Ad", "Addım", "Səbəb"),
                agents.map { listOf(md(it.agentId), md(it.name), md(it.scenarioStep), md(it.reason)) },
            )
        }
        if (siteChecks.isEmpty()) return
        section("${ReportFormat.SITE_CHECKS_TITLE} (${siteChecks.size})")
        paragraph(ReportFormat.SITE_CHECKS_INTRO)
        table(
            listOf("Addım", "Tester", "Nə görüldü"),
            siteChecks.map { listOf(md(it.scenarioStep), md("${it.name} (${it.agentId})"), md(it.reason)) },
        )
    }

    private fun StringBuilder.usage(model: ReportModel) {
        section("İstifadə: token və xərc")
        val s = model.summary
        val total =
            listOf(
                "**Cəmi**",
                ReportFormat.count(s.inputTokens),
                ReportFormat.count(s.outputTokens),
                ReportFormat.count(model.usage.sumOf { it.cacheReadTokens }),
                model.usage.sumOf { it.calls }.toString(),
                ReportFormat.cost(s.costUsd),
            )
        table(
            listOf("Agent", "Giriş", "Çıxış", "Keşdən oxunan", "Çağırışlar", "Xərc"),
            model.usage.sortedBy { it.agentId }.map { u ->
                listOf(
                    md(u.agentId.value),
                    ReportFormat.count(u.inputTokens),
                    ReportFormat.count(u.outputTokens),
                    ReportFormat.count(u.cacheReadTokens),
                    u.calls.toString(),
                    ReportFormat.cost(u.costUsd),
                )
            } + listOf(total),
        )
    }

    private fun evidenceLinks(
        model: ReportModel,
        artifactIds: List<String>,
    ): String = artifactIds.mapNotNull { link(model, it) }.joinToString(", ")

    private fun link(
        model: ReportModel,
        artifactId: String?,
    ): String? {
        val target = ReportFormat.safeLink(artifactId?.let { model.artifactLinks[it] }) ?: return null
        return "[${md(ReportFormat.fileLabel(target))}](${destination(target)})"
    }

    private fun StringBuilder.section(title: String) = paragraph("## $title")

    private fun StringBuilder.paragraph(text: String) {
        line(text)
        line()
    }

    private fun StringBuilder.table(
        header: List<String>,
        rows: List<List<String>>,
    ) {
        line(header.joinToString(" | ", "| ", " |"))
        line(header.joinToString(" | ", "| ", " |") { "---" })
        rows.forEach { line(it.joinToString(" | ", "| ", " |")) }
        line()
    }

    private fun StringBuilder.line(text: String = "") {
        append(text).append('\n')
    }

    internal companion object {
        private val MARKDOWN_SPECIAL = Regex("""[\\`*\[\]|<#]""")
        private val LINE_BREAKS = Regex("\\s*[\\r\\n]+\\s*")
        private val DESTINATION_SPECIAL = Regex("""[\\<>]""")

        /**
         * Escapes untrusted text for a single-line, mid-line Markdown context (table cell, heading, list item):
         * line breaks are flattened, `<` can open no tag, and link, emphasis, code and table syntax is neutral.
         * `>` stays readable because it only means something at the start of a line.
         */
        fun md(text: String): String = text.replace(LINE_BREAKS, " ").replace(MARKDOWN_SPECIAL) { "\\" + it.value }

        /** Link destinations in angle brackets tolerate spaces; `<`, `>` and `\` are escaped inside. */
        private fun destination(path: String): String = "<" + path.replace(DESTINATION_SPECIAL) { "\\" + it.value } + ">"
    }
}
