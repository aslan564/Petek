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

import az.petek.evidence.domain.FindingClass
import az.petek.evidence.domain.FindingRecord
import az.petek.evidence.domain.RunResult
import az.petek.reporting.application.ReportLayout
import az.petek.reporting.domain.LatencyStats
import az.petek.reporting.domain.ReportModel
import az.petek.reporting.domain.ReportWriter
import az.petek.reporting.domain.causeTally
import az.petek.reporting.infrastructure.ReportFormat.NONE
import kotlinx.html.FlowContent
import kotlinx.html.HEAD
import kotlinx.html.TBODY
import kotlinx.html.TR
import kotlinx.html.a
import kotlinx.html.article
import kotlinx.html.body
import kotlinx.html.details
import kotlinx.html.div
import kotlinx.html.footer
import kotlinx.html.h1
import kotlinx.html.h2
import kotlinx.html.h3
import kotlinx.html.head
import kotlinx.html.header
import kotlinx.html.html
import kotlinx.html.img
import kotlinx.html.li
import kotlinx.html.main
import kotlinx.html.meta
import kotlinx.html.p
import kotlinx.html.section
import kotlinx.html.span
import kotlinx.html.stream.appendHTML
import kotlinx.html.style
import kotlinx.html.summary
import kotlinx.html.table
import kotlinx.html.tbody
import kotlinx.html.td
import kotlinx.html.th
import kotlinx.html.thead
import kotlinx.html.title
import kotlinx.html.tr
import kotlinx.html.ul
import kotlinx.html.unsafe
import java.nio.file.Path

/**
 * Writes `index.html`: one self-contained page (inline CSS, light and dark via `prefers-color-scheme`, no scripts,
 * no network) that opens straight from the evidence directory. Screenshots are linked relatively, so the page and
 * the run's artifacts travel together. All data goes through kotlinx.html text and attribute escaping; the only
 * raw markup is the constant stylesheet. Public because the composition root assembles the writer list.
 */
class HtmlReportWriter : ReportWriter {
    override val fileName: String = "index.html"

    override fun write(
        model: ReportModel,
        directory: Path,
    ): Path = ReportFormat.writeFile(directory, fileName, render(model))

    /**
     * The HTML document for [model]; with [pdfLink] its header offers the report as a PDF (`report.pdf` beside it, which
     * the panel prints when it is asked for and `petek report --pdf` writes).
     */
    fun render(
        model: ReportModel,
        pdfLink: Boolean = true,
    ): String =
        buildString {
            append("<!DOCTYPE html>\n")
            appendHTML().html {
                attributes["lang"] = "az"
                head { head(model) }
                body {
                    div("wrap") {
                        pageHeader(model, pdfLink)
                        main {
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
                        footer { +"Pətək · run ${model.run.runId.value} · kampaniya heşi ${model.run.campaignHash}" }
                    }
                }
            }
        }

    private fun HEAD.head(model: ReportModel) {
        meta(charset = "utf-8")
        meta(name = "viewport", content = "width=device-width, initial-scale=1")
        meta(name = "color-scheme", content = "light dark")
        title(ReportFormat.title(model))
        style { unsafe { raw(CSS) } }
    }

    private fun FlowContent.pageHeader(
        model: ReportModel,
        pdfLink: Boolean,
    ) {
        val run = model.run
        header("page-header") {
            h1 { +ReportFormat.title(model) }
            if (pdfLink) {
                p("actions no-print") {
                    a(href = ReportLayout.PDF) {
                        attributes["download"] = "petek-${run.runId.value}.pdf"
                        +ReportFormat.PDF_DOWNLOAD
                    }
                }
            }
            ul("meta") {
                li { +"Run: ${run.runId.value}" }
                li { +"Hədəf: ${run.target}" }
                run.openTesting?.let { li { +ReportFormat.openTesting(it) } }
                li { +"Başladı: ${ReportFormat.instant(run.startedAt)}" }
                li { +"Bitdi: ${ReportFormat.instant(run.endedAt)}" }
                li { +"Seed: ${run.seed}" }
                run.repeatGroup?.let { group ->
                    li { +("Təkrar qrupu: $group" + (run.repeatIndex?.let { " (#$it)" } ?: "")) }
                }
                li {
                    +"Nəticə: "
                    pill(ReportFormat.runResult(model), runTone(model))
                }
            }
        }
    }

    private fun FlowContent.summary(model: ReportModel) {
        val s = model.summary
        section {
            h2 { +"Xülasə" }
            div("tiles") {
                tile("Keçən addımlar", s.stepsPassed.toString(), "ok")
                tile("Keçməyən addımlar", s.stepsFailed.toString(), if (s.stepsFailed > 0) "bad" else null)
                tile("Səbəb", causeTally(model.steps).line())
                tile(
                    "Assertlər",
                    "${s.assertionsPassed} / ${s.assertionsFailed} / ${s.assertionsSkipped}",
                    null,
                    "keçdi / keçmədi / ötürüldü" +
                        (if (s.assertionsNotApplicable > 0) " · ${s.assertionsNotApplicable} N/A (oracle yoxdur)" else "") +
                        (if (s.assertionsInconclusive > 0) " · ${s.assertionsInconclusive} ${ReportFormat.INCONCLUSIVE}" else "") +
                        (if (s.assertionsKnown > 0) " · ${s.assertionsKnown} ${ReportFormat.KNOWN}" else ""),
                )
                tile(
                    "Tapıntılar",
                    model.findings.size.toString(),
                    if (model.findings.isNotEmpty()) "bad" else "ok",
                    ReportFormat.findingsByShelf(model.findings),
                )
                tile(
                    "Testerlər",
                    testers(model),
                    if (model.rollCall.complete) null else "warn",
                    ReportFormat.rollCallLine(model).takeIf {
                        it.contains('·')
                    },
                )
                tile("Müddət", ReportFormat.duration(s.durationMs))
                tile("Tokenlər", ReportFormat.count(s.inputTokens + s.cacheReadTokens + s.outputTokens), null, tokenHint(model))
                tile("Xərc", ReportFormat.cost(s.costUsd))
                tile("Real-time", s.realtimeTransports.joinToString(", ").ifEmpty { NONE }, null, "aşkar edilən nəqliyyat")
            }
            coverage(model)
            model.rollCall.abortReason?.let { p("warn") { +"Run vaxtından əvvəl dayandı: $it" } }
            model.rollCall.overCapacity?.let { p("warn") { +ReportFormat.overCapacity(it) } }
            model.rollCall.otherOrigins
                .takeIf { it.isNotEmpty() }
                ?.let { p("warn") { +ReportFormat.otherOrigins(it) } }
        }
    }

    /** Acted / planned, or acted alone for a run recorded before rosters were kept. */
    private fun testers(model: ReportModel): String {
        val planned = model.rollCall.planned.size
        return if (planned == 0) model.summary.agents.toString() else "${model.summary.agents} / $planned"
    }

    /** Every planned tester: who did not get to which step and why, which step nobody ran, who had nothing to do. */
    private fun FlowContent.rollCall(model: ReportModel) {
        val call = model.rollCall
        section {
            h2 { +ReportFormat.ROLL_CALL_TITLE }
            p { +ReportFormat.rollCallLine(model) }
            if (!call.recorded) p("warn") { +ReportFormat.ROLL_CALL_MISSING }
            if (call.complete && call.idle.isEmpty()) return@section empty(ReportFormat.ALL_FINISHED)
            if (call.uncovered.isNotEmpty()) {
                h3 { +"Heç kimin icra etmədiyi addımlar (${call.uncovered.size})" }
                dataTable(listOf("Addım", "Səbəb")) {
                    call.uncovered.forEach { row ->
                        tr {
                            td { +row.scenarioStep }
                            td { +row.reason }
                        }
                    }
                }
            }
            if (call.notReached.isNotEmpty()) {
                h3 { +"Çatılmayan addımlar (${call.notReached.size})" }
                dataTable(listOf("Addım", "Testerlər", "Səbəb")) {
                    call.notReached.groupBy { Triple(it.scenarioStep, it.key, it.reason) }.forEach { (key, rows) ->
                        tr {
                            td { +key.first }
                            td { +rows.joinToString(", ") { it.agentId } }
                            td { +"${ReportFormat.notReached(key.second)}: ${key.third}" }
                        }
                    }
                }
            }
            if (call.idle.isNotEmpty()) {
                p("muted") { +"Ssenarinin heç bir addım vermədiyi testerlər (${call.idle.size}): ${call.idle.joinToString(", ")}" }
            }
        }
    }

    /** The checks with a `known_issue` note: what the site still does, and which notes can go. */
    private fun FlowContent.knownIssues(model: ReportModel) {
        if (model.knownIssues.isEmpty()) return
        section {
            h2 { +"${ReportFormat.KNOWN_TITLE} (${model.knownIssues.size})" }
            p { +ReportFormat.KNOWN_INTRO }
            dataTable(ReportFormat.KNOWN_COLUMNS) {
                ReportFormat.knownRows(model).forEach { row -> tr { row.forEach { td { +it } } } }
            }
        }
    }

    /** What the scenario left unchecked, right in the summary: a passed run is never read as "everything was checked". */
    private fun FlowContent.coverage(model: ReportModel) {
        if (model.coverage.isEmpty()) return
        div("coverage") {
            p { +"${ReportFormat.COVERAGE_TITLE} (${model.coverage.size}):" }
            ul { model.coverage.forEach { li { +it } } }
        }
    }

    private fun FlowContent.findings(model: ReportModel) {
        section {
            h2 { +"Tapıntılar (${model.findings.size})" }
            if (model.findings.isEmpty()) return@section empty("Tapıntı yoxdur: bütün mənbələr uyğun gəlir.")
            model.findings.forEachIndexed { i, finding -> finding(model, i + 1, finding) }
        }
    }

    private fun FlowContent.explorerNotes(model: ReportModel) {
        if (model.explorerNotes.isEmpty()) return
        section {
            h2 { +"${ReportFormat.EXPLORER_NOTES_TITLE} (${model.explorerNotes.size})" }
            p { +ReportFormat.EXPLORER_NOTES_NOTE }
            ul { model.explorerNotes.forEach { li { +it } } }
        }
    }

    private fun FlowContent.finding(
        model: ReportModel,
        number: Int,
        finding: FindingRecord,
    ) {
        article("finding ${findingTone(finding.findingClass)}") {
            h3 {
                pill(ReportFormat.findingClass(finding.findingClass), findingTone(finding.findingClass))
                +" $number. ${finding.scenarioStep} · "
                val agent = finding.agentId?.value
                +ReportFormat.agent(agent, ReportFormat.agentName(model, agent))
                +" "
                pill(ReportFormat.evidenceTier(finding.evidenceTier), "tier")
            }
            div("abc") {
                source("A · göndərən", finding.a)
                source("B · alan", finding.b)
                source("C · oracle", finding.c)
            }
            p("note") { +finding.note }
            val links = finding.artifactIds.mapNotNull { id -> ReportFormat.safeLink(model.artifactLinks[id.value]) }
            if (links.isNotEmpty()) evidence(links)
        }
    }

    private fun FlowContent.source(
        label: String,
        value: String?,
    ) {
        div("source") {
            div("label") { +label }
            div(if (value == null) "value muted" else "value") { +(value ?: NONE) }
        }
    }

    private fun FlowContent.evidence(links: List<String>) {
        div("thumbs") {
            links.forEach { link ->
                a(href = link) {
                    if (ReportFormat.isImage(link)) {
                        img(src = link, alt = "screenshot ${ReportFormat.fileLabel(link)}") { attributes["loading"] = "lazy" }
                    } else {
                        span("file") { +ReportFormat.fileLabel(link) }
                    }
                }
            }
        }
    }

    private fun FlowContent.steps(model: ReportModel) {
        section {
            h2 { +"Addımlar (${model.steps.size})" }
            if (model.steps.isEmpty()) return@section empty("Addım qeydə alınmayıb.")
            dataTable(listOf("Addım", "Agent", "Növ", "Nəticə", "Müddət", "Detal", "Screenshot"), numeric = setOf(4)) {
                model.steps.forEach { row ->
                    tr {
                        td { +row.scenarioStep }
                        td { +ReportFormat.agent(row.agentId, row.agentName) }
                        td { +row.kind.lowercase() }
                        td { pill(ReportFormat.stepStatus(row), ReportFormat.stepTone(row)) }
                        td("num") { +ReportFormat.duration(row.durationMs) }
                        td("detail") { +(row.detail ?: NONE) }
                        td {
                            val link = ReportFormat.safeLink(row.screenshot?.let { model.artifactLinks[it] })
                            if (link == null) {
                                +NONE
                            } else {
                                a(href = link) { img(src = link, alt = "screenshot", classes = "thumb") { attributes["loading"] = "lazy" } }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun FlowContent.dbChecks(model: ReportModel) {
        val checks = model.steps.filter(ReportFormat::isDbCheck)
        if (checks.isEmpty()) return
        section {
            h2 { +"${ReportFormat.DB_CHECKS_TITLE} (${checks.size})" }
            p { +ReportFormat.DB_CHECKS_INTRO }
            dataTable(listOf("Yoxlama", "Nəticə", "Müddət", "Detal"), numeric = setOf(2)) {
                checks.forEach { row ->
                    tr {
                        td { +ReportFormat.dbCheckName(row) }
                        td { pill(ReportFormat.stepStatus(row), ReportFormat.stepTone(row)) }
                        td("num") { +ReportFormat.duration(row.durationMs) }
                        td("detail") { +(row.detail ?: NONE) }
                    }
                }
            }
        }
    }

    private fun FlowContent.latency(model: ReportModel) {
        section {
            h2 { +"Real-time gecikmə" }
            if (model.latency.isEmpty()) return@section empty("Real-time hadisəsi olmayıb.")
            dataTable(listOf("Hadisə", "Alanlar", "Çatdı", "Orta", "p95", "Maks", "Çatmayanlar"), numeric = setOf(1, 2, 3, 4, 5)) {
                model.latency.forEach { stats -> latencyRow(stats) }
            }
            model.latency.filter { it.perReceiverMs.isNotEmpty() }.forEach { stats ->
                details {
                    summary { +"${stats.event}: alan başına gecikmə" }
                    dataTable(listOf("Alan", "Gecikmə"), numeric = setOf(1)) {
                        stats.perReceiverMs.forEach { (agent, ms) ->
                            tr {
                                td { +agent }
                                td(if (ms == null) "num bad-text" else "num") { +(ms?.let { "$it ms" } ?: "çatmadı") }
                            }
                        }
                    }
                }
            }
        }
    }

    /** How fast each page the testers opened became usable; shown only when the run timed pages. */
    private fun FlowContent.pageSpeed(model: ReportModel) {
        if (model.pageSpeed.isEmpty() && model.screenChanges.isEmpty()) return
        section {
            h2 { +ReportFormat.PAGE_SPEED_TITLE }
            if (model.pageSpeed.isNotEmpty()) loadedPages(model)
            if (model.screenChanges.isNotEmpty()) screenChanges(model)
        }
    }

    private fun FlowContent.loadedPages(model: ReportModel) {
        p("muted") { +ReportFormat.PAGE_SPEED_NOTE }
        dataTable(ReportFormat.PAGE_SPEED_COLUMNS, numeric = setOf(1, 2, 3, 4, 5, 6)) {
            model.pageSpeed.forEach { row ->
                tr {
                    td { +(row.page + (row.device?.let { " ($it)" } ?: "")) }
                    td("num") { +row.testers.toString() }
                    td("num") { +ReportFormat.latency(row.ttfbMs) }
                    td("num") { +ReportFormat.latency(row.domContentLoadedMs) }
                    td("num") { +ReportFormat.latency(row.loadMs) }
                    td("num") { +ReportFormat.latency(row.largestPaintMs) }
                    td("num") { +ReportFormat.shift(row.layoutShift) }
                }
            }
        }
    }

    private fun FlowContent.screenChanges(model: ReportModel) {
        h3 { +ReportFormat.SCREENS_TITLE }
        p("muted") { +ReportFormat.SCREENS_NOTE }
        dataTable(ReportFormat.SCREENS_COLUMNS, numeric = setOf(1, 2, 3)) {
            model.screenChanges.forEach { row ->
                tr {
                    td { +row.page }
                    td("num") { +row.testers.toString() }
                    td("num") { +row.changes.toString() }
                    td("num") { +ReportFormat.latency(row.settledMs) }
                }
            }
        }
    }

    private fun TBODY.latencyRow(stats: LatencyStats) {
        tr {
            td { +stats.event }
            td("num") { +stats.receivers.toString() }
            td("num") { +stats.received.toString() }
            td("num") { +ReportFormat.latency(stats.avgMs) }
            td("num") { +ReportFormat.latency(stats.p95Ms) }
            td("num") { +ReportFormat.latency(stats.maxMs) }
            td { +stats.missing.joinToString(", ").ifEmpty { NONE } }
        }
    }

    private fun FlowContent.stability(model: ReportModel) {
        val rows = model.stability ?: return
        section {
            h2 { +"Stabillik" }
            if (rows.isEmpty()) return@section empty("Təkrar qrupunda addım yoxdur.")
            dataTable(listOf("Addım", "Run-lar", "Keçdi", "Keçmə faizi", "Vəziyyət"), numeric = setOf(1, 2, 3)) {
                rows.forEach { row ->
                    tr {
                        td { +row.scenarioStep }
                        td("num") { +row.runs.toString() }
                        td("num") { +row.passed.toString() }
                        td("num") { +ReportFormat.percent(row.passRate) }
                        td {
                            val tone =
                                if (row.flaky) {
                                    "warn"
                                } else if (row.unsteady) {
                                    "info"
                                } else if (row.runs > 0 && row.passed == row.runs) {
                                    "ok"
                                } else {
                                    "bad"
                                }
                            pill(ReportFormat.stability(row), tone)
                        }
                    }
                }
            }
        }
    }

    private fun FlowContent.failedAgents(model: ReportModel) {
        val (siteChecks, agents) = model.failedAgents.partition { it.site }
        section {
            h2 { +"Uğursuz agentlər (${agents.size})" }
            if (agents.isEmpty()) {
                return@section empty(if (model.rollCall.complete) "Bütün agentlər addımlarını tamamladı." else "Uğursuz agent yoxdur.")
            }
            dataTable(listOf("Agent", "Ad", "Addım", "Səbəb")) {
                agents.forEach { row ->
                    tr {
                        td { +row.agentId }
                        td { +row.name }
                        td { +row.scenarioStep }
                        td { +row.reason }
                    }
                }
            }
        }
        if (siteChecks.isEmpty()) return
        section {
            h2 { +"${ReportFormat.SITE_CHECKS_TITLE} (${siteChecks.size})" }
            p { +ReportFormat.SITE_CHECKS_INTRO }
            dataTable(listOf("Addım", "Tester", "Nə görüldü")) {
                siteChecks.forEach { row ->
                    tr {
                        td { +row.scenarioStep }
                        td { +"${row.name} (${row.agentId})" }
                        td { +row.reason }
                    }
                }
            }
        }
    }

    private fun FlowContent.usage(model: ReportModel) {
        val s = model.summary
        section {
            h2 { +"İstifadə: token və xərc" }
            dataTable(listOf("Agent", "Giriş", "Çıxış", "Keşdən oxunan", "Çağırışlar", "Xərc"), numeric = setOf(1, 2, 3, 4, 5)) {
                model.usage.sortedBy { it.agentId }.forEach { u ->
                    tr {
                        td { +u.agentId.value }
                        numbers(
                            ReportFormat.count(u.inputTokens),
                            ReportFormat.count(u.outputTokens),
                            ReportFormat.count(u.cacheReadTokens),
                            u.calls.toString(),
                            ReportFormat.cost(u.costUsd),
                        )
                    }
                }
                tr("total") {
                    td { +"Cəmi" }
                    numbers(
                        ReportFormat.count(s.inputTokens),
                        ReportFormat.count(s.outputTokens),
                        ReportFormat.count(model.usage.sumOf { it.cacheReadTokens }),
                        model.usage.sumOf { it.calls }.toString(),
                        ReportFormat.cost(s.costUsd),
                    )
                }
            }
        }
    }

    private fun TR.numbers(vararg values: String) {
        values.forEach { value -> td("num") { +value } }
    }

    private fun FlowContent.dataTable(
        headers: List<String>,
        numeric: Set<Int> = emptySet(),
        rows: TBODY.() -> Unit,
    ) {
        div("scroll") {
            table {
                thead {
                    tr { headers.forEachIndexed { i, h -> th(classes = if (i in numeric) "num" else null) { +h } } }
                }
                tbody { rows() }
            }
        }
    }

    private fun FlowContent.tile(
        label: String,
        value: String,
        tone: String? = null,
        hint: String? = null,
    ) {
        div(listOfNotNull("tile", tone).joinToString(" ")) {
            div("k") { +label }
            div("v") { +value }
            hint?.let { div("h") { +it } }
        }
    }

    private fun FlowContent.pill(
        text: String,
        tone: String,
    ) {
        span("pill $tone") { +text }
    }

    private fun FlowContent.empty(text: String) {
        p("empty") { +text }
    }

    private fun tokenHint(model: ReportModel): String =
        "giriş ${ReportFormat.count(model.summary.inputTokens)} · keşdən ${ReportFormat.count(model.summary.cacheReadTokens)} · " +
            "çıxış ${ReportFormat.count(model.summary.outputTokens)}"

    private fun runTone(model: ReportModel): String =
        when (model.run.result) {
            RunResult.PASSED -> "ok"
            RunResult.RUNNING -> "muted"
            RunResult.FAILED, RunResult.ABORTED -> "bad"
        }

    private fun findingTone(value: FindingClass): String =
        when (value) {
            FindingClass.BACKEND, FindingClass.DELIVERY_UI, FindingClass.SITE_CHECK -> "bad"
            FindingClass.INVESTIGATE, FindingClass.FLAKY -> "warn"
            FindingClass.AGENT_FAILURE, FindingClass.INCONCLUSIVE -> "info"
        }

    internal companion object {
        /** Constant stylesheet: the only raw markup in the page. Never interpolate data into it. */
        val CSS =
            """
            :root {
              color-scheme: light dark;
              --bg: #f6f6f3; --surface: #ffffff; --sunken: #f0f0ec; --text: #1c1c1e; --muted: #66666d;
              --border: #e2e2dd; --ok: #1a7f37; --ok-bg: #e5f3e9; --bad: #c0362c; --bad-bg: #fbe9e7;
              --warn: #8a5a00; --warn-bg: #fdf1d6; --info: #0b5cad; --info-bg: #e6effa;
            }
            @media (prefers-color-scheme: dark) {
              :root {
                --bg: #141416; --surface: #1c1c1f; --sunken: #232327; --text: #ececef; --muted: #a2a2aa;
                --border: #303036; --ok: #5cc27d; --ok-bg: #173022; --bad: #ff7b6e; --bad-bg: #3b1c19;
                --warn: #e6b450; --warn-bg: #352a10; --info: #72b4ff; --info-bg: #142a45;
              }
            }
            * { box-sizing: border-box; }
            body { margin: 0; background: var(--bg); color: var(--text);
              font: 15px/1.5 system-ui, -apple-system, "Segoe UI", Roboto, sans-serif; }
            .wrap { max-width: 1200px; margin: 0 auto; padding: 24px 16px 48px; }
            h1 { font-size: 1.6rem; margin: 0 0 6px; }
            h2 { font-size: 1.2rem; margin: 36px 0 12px; }
            h3 { font-size: 1rem; margin: 0 0 8px; display: flex; flex-wrap: wrap; gap: 6px; align-items: center; }
            a { color: var(--info); }
            .meta { list-style: none; margin: 0; padding: 0; display: flex; flex-wrap: wrap; gap: 4px 18px;
              color: var(--muted); font-size: .9rem; overflow-wrap: anywhere; }
            .tiles { display: grid; grid-template-columns: repeat(auto-fill, minmax(170px, 1fr)); gap: 12px; }
            .tile { background: var(--surface); border: 1px solid var(--border); border-radius: 10px; padding: 12px 14px; }
            .tile .k { color: var(--muted); font-size: .85rem; }
            .tile .v { font-size: 1.45rem; font-weight: 650; font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
            .tile .h { color: var(--muted); font-size: .78rem; }
            .tile.ok .v { color: var(--ok); }
            .tile.bad .v { color: var(--bad); }
            .tile.warn .v { color: var(--warn); }
            p.warn { color: var(--warn); }
            .tile.muted .v { color: var(--muted); }
            .scroll { overflow-x: auto; background: var(--surface); border: 1px solid var(--border); border-radius: 10px; }
            table { border-collapse: collapse; width: 100%; font-size: .9rem; }
            th, td { padding: 8px 10px; text-align: left; vertical-align: top; border-bottom: 1px solid var(--border); }
            th { color: var(--muted); font-weight: 600; white-space: nowrap; }
            tbody tr:last-child td { border-bottom: 0; }
            .num { text-align: right; font-variant-numeric: tabular-nums; white-space: nowrap; }
            td.detail { max-width: 420px; overflow-wrap: anywhere; }
            tr.total td { font-weight: 650; border-top: 2px solid var(--border); }
            .pill { display: inline-block; padding: 1px 9px; border-radius: 999px; font-size: .8rem; font-weight: 600;
              white-space: nowrap; }
            .pill.ok { color: var(--ok); background: var(--ok-bg); }
            .pill.bad { color: var(--bad); background: var(--bad-bg); }
            .pill.warn { color: var(--warn); background: var(--warn-bg); }
            .pill.info { color: var(--info); background: var(--info-bg); }
            .pill.muted { color: var(--muted); background: var(--sunken); }
            .bad-text { color: var(--bad); }
            .finding { background: var(--surface); border: 1px solid var(--border); border-left: 4px solid var(--bad);
              border-radius: 10px; padding: 14px 16px; margin-bottom: 12px; }
            .finding.warn { border-left-color: var(--warn); }
            .finding.info { border-left-color: var(--info); }
            .abc { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 10px; margin: 10px 0; }
            .source { background: var(--sunken); border-radius: 8px; padding: 8px 10px; min-width: 0; }
            .source .label { color: var(--muted); font-size: .78rem; font-weight: 600; text-transform: uppercase; }
            .source .value { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: .85rem;
              white-space: pre-wrap; overflow-wrap: anywhere; }
            .note { margin: 6px 0; }
            .thumbs { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 8px; }
            .thumbs img { width: 180px; height: auto; display: block; border: 1px solid var(--border); border-radius: 6px; }
            .thumbs .file { display: inline-block; padding: 4px 8px; border: 1px solid var(--border); border-radius: 6px;
              font-size: .85rem; }
            img.thumb { width: 96px; height: auto; max-height: 160px; object-fit: cover; object-position: top; display: block;
              border: 1px solid var(--border); border-radius: 4px; }
            .muted, .empty { color: var(--muted); }
            .empty { font-style: italic; }
            details { margin-top: 10px; }
            details .scroll { margin-top: 8px; }
            summary { cursor: pointer; color: var(--muted); }
            footer { margin-top: 40px; color: var(--muted); font-size: .8rem; overflow-wrap: anywhere; }
            .look { background: var(--surface); border: 1px solid var(--border); border-left: 4px solid var(--warn);
              border-radius: 10px; padding: 12px 16px; margin: 0 0 12px; }
            .look.bad { border-left-color: var(--bad); }
            .look > summary { color: var(--text); font-weight: 600; overflow-wrap: anywhere; }
            .looks { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 10px; margin: 4px 0 12px; }
            .looks figure { margin: 0; min-width: 0; }
            .looks img { width: 100%; height: auto; display: block; border: 1px solid var(--border); border-radius: 6px; }
            .looks figcaption { color: var(--muted); font-size: .78rem; font-weight: 600; text-transform: uppercase; }
            .cap { margin: 10px 0 0; font-size: .85rem; }
            .prov { font-size: .8rem; overflow-wrap: anywhere; margin: 2px 0; }
            pre.mask { background: var(--sunken); border-radius: 8px; padding: 8px 10px; overflow-x: auto; font-size: .85rem; }
            .legend .item { display: inline-block; white-space: nowrap; margin-right: 14px; }
            .legend .sw { display: inline-block; width: 10px; height: 10px; border-radius: 2px; margin-right: 5px; }
            .sw.red { background: #e5484d; } .sw.orange { background: #f59e0b; } .sw.blue { background: #3b82f6; }
            .sw.yellow { background: #eab308; } .sw.green { background: #22c55e; } .sw.violet { background: #d946ef; }
            @media (max-width: 720px) { .abc, .looks { grid-template-columns: 1fr; } }
            .actions { margin: 8px 0 10px; }
            .actions a { display: inline-block; padding: 4px 12px; border: 1px solid var(--border); border-radius: 8px;
              background: var(--surface); text-decoration: none; font-size: .9rem; }
            @media print {
              :root {
                color-scheme: light;
                --bg: #ffffff; --surface: #ffffff; --sunken: #f0f0ec; --text: #1c1c1e; --muted: #55555c;
                --border: #d8d8d2; --ok: #1a7f37; --ok-bg: #e5f3e9; --bad: #c0362c; --bad-bg: #fbe9e7;
                --warn: #8a5a00; --warn-bg: #fdf1d6; --info: #0b5cad; --info-bg: #e6effa;
              }
              .wrap { max-width: none; padding: 0; }
              .no-print { display: none; }
              .scroll { overflow: visible; }
              .finding, .tile, .source, tr, img { break-inside: avoid; }
              h2, h3 { break-after: avoid; }
            }
            """.trimIndent()
    }
}
