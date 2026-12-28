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
import az.petek.reporting.domain.ReportModel
import az.petek.reporting.domain.ReportWriter
import az.petek.reporting.domain.Shelf
import az.petek.reporting.domain.SiteProblem
import az.petek.reporting.domain.SiteProblems
import java.nio.file.Path

/**
 * The customer layer of the report (`report/summary.html`, Faza 20): one page in short sentences for the site's owner
 * (not a tester), findings on three shelves ([Shelf]), and a link to the detail layer (`index.html`) with every step and
 * its proof. Written in Azerbaijani, or in English when [english] (the owner's working language).
 */
class CustomerSummaryWriter(
    private val english: Boolean = false,
) : ReportWriter {
    override val fileName: String = "summary.html"

    override fun write(
        model: ReportModel,
        directory: Path,
    ): Path = ReportFormat.writeFile(directory, fileName, render(model))

    fun render(model: ReportModel): String {
        val t = if (english) EN else AZ
        val run = model.run
        val s = model.summary
        // The same problem seen by several testers is one line, with how many saw it. A site check lists what each
        // tester saw on each screen, so its findings are read as distinct problems instead ([SiteProblems]).
        val (siteChecks, others) = model.findings.partition { it.findingClass == FindingClass.SITE_CHECK }
        val lines =
            Shelf.entries.associateWith { shelf ->
                others
                    .filter { Shelf.of(it) == shelf }
                    .groupBy(t::sentence)
                    .map { (sentence, seen) -> sentence to seen.mapNotNull { it.agentId }.distinct().size } +
                    SiteProblems.of(siteChecks.filter { Shelf.of(it) == shelf }).map { t.problem(it) to it.testers }
            }
        val cut = siteChecks.groupBy(Shelf::of).filterValues(SiteProblems::truncated).keys
        val problems = lines.values.sumOf { it.size }
        return buildString {
            append("<!DOCTYPE html>\n<html lang=\"").append(if (english) "en" else "az").append("\"><head><meta charset=\"utf-8\">")
            append(
                "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><meta name=\"color-scheme\" content=\"light dark\">",
            )
            append(
                "<title>",
            ).append(esc(t.title(run.campaignName))).append("</title><style>").append(CSS).append("</style></head><body><main>")
            append("<h1>").append(esc(t.title(run.campaignName))).append("</h1>")
            append("<p class=\"lead\">").append(esc(t.lead(run.target, s.agents, ReportFormat.duration(s.durationMs)))).append("</p>")
            append("<p class=\"verdict ")
                .append(
                    if (model.findings.isEmpty() &&
                        run.result == RunResult.PASSED
                    ) {
                        "ok"
                    } else {
                        "bad"
                    },
                ).append("\">")
            append(esc(t.verdict(problems, s.stepsPassed, s.stepsPassed + s.stepsFailed))).append("</p>")
            passed(model, t)?.let { append("<p class=\"passed\">").append(esc(it)).append("</p>") }
            val known = model.shownIssues.map { it.issue }.distinct()
            if (known.isNotEmpty()) {
                append("<section><h2>")
                    .append(esc(t.known))
                    .append(" (")
                    .append(known.size)
                    .append(")</h2><ul>")
                known.forEach { append("<li>").append(esc("${it.id}: ${it.reason}")).append("</li>") }
                append("</ul></section>")
            }
            Shelf.entries.forEach { shelf ->
                val findings = lines[shelf].orEmpty()
                if (findings.isEmpty() && shelf !in cut) return@forEach
                append("<section><h2>")
                    .append(esc(t.shelf(shelf)))
                    .append(" (")
                    .append(findings.size)
                    .append(")</h2><ul>")
                findings.forEach { (sentence, testers) ->
                    append("<li>").append(esc(sentence + if (testers > 1) t.seenBy(testers) else "")).append("</li>")
                }
                append("</ul>")
                if (shelf in cut) append("<p class=\"coverage\">").append(esc(t.listCut)).append("</p>")
                append("</section>")
            }
            // Nobody is left out silently: testers that did not get to their steps, and steps nobody ran, are said here too.
            val call = model.rollCall
            val left =
                call.notReached
                    .map { it.agentId }
                    .toSet()
                    .size
            call.abortReason?.let { append("<p class=\"coverage\">").append(esc(t.stopped(it))).append("</p>") }
            if (left > 0 || call.uncovered.isNotEmpty()) {
                append("<p class=\"coverage\">")
                    .append(esc(t.leftOut(call.planned.size.takeIf { it > 0 } ?: s.agents, left, call.uncovered.size)))
                    .append("</p>")
            }
            if (!call.recorded) append("<p class=\"coverage\">").append(esc(t.rollCallMissing())).append("</p>")
            // A passed run is never read as "everything was checked": what the scenario left out is said here too.
            if (model.coverage.isNotEmpty()) append("<p class=\"coverage\">").append(esc(t.notChecked(model.coverage.size))).append("</p>")
            append("<p class=\"more\"><a href=\"index.html\">").append(esc(t.details)).append("</a></p>")
            append("</main></body></html>\n")
        }
    }

    /** What went well, so a list of problems is not read as "nothing worked"; null when there is nothing to say. */
    private fun passed(
        model: ReportModel,
        t: Texts,
    ): String? {
        val events = model.latency.filter { it.receivers > 0 }
        val parts =
            listOfNotNull(
                model.summary.assertionsPassed
                    .takeIf { it > 0 }
                    ?.let(t::checksPassed),
                events.takeIf { it.isNotEmpty() }?.let { seen ->
                    t.delivered(seen.size, seen.count { it.received == it.receivers }, seen.mapNotNull { it.maxMs }.maxOrNull())
                },
            )
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    /** The sentences of one language. */
    private interface Texts {
        /** One site problem, with its page and the screens it was seen on. */
        fun problem(problem: SiteProblem): String

        fun checksPassed(count: Int): String

        /** Of [events] real-time events with receivers, [delivered] reached all of them, the slowest in [slowestMs]. */
        fun delivered(
            events: Int,
            delivered: Int,
            slowestMs: Long?,
        ): String

        /** Said under a list from which a cut text may have dropped problems. */
        val listCut: String

        fun title(campaign: String): String

        fun lead(
            target: String,
            testers: Int,
            duration: String,
        ): String

        /** The run stopped before its end, and why. */
        fun stopped(reason: String): String

        /** The run's roll call was never closed, so who was left out is not known. */
        fun rollCallMissing(): String

        /** Testers that did not get to all their steps ([left] of [planned]) and steps nobody ran ([uncovered]). */
        fun leftOut(
            planned: Int,
            left: Int,
            uncovered: Int,
        ): String

        fun verdict(
            findings: Int,
            passed: Int,
            steps: Int,
        ): String

        fun shelf(shelf: Shelf): String

        fun sentence(finding: FindingRecord): String

        /** Added to a sentence when several testers saw the same problem. */
        fun seenBy(testers: Int): String

        /** That the scenario left [count] things unchecked, listed in the detailed report. */
        fun notChecked(count: Int): String

        val details: String

        /** Heads the differences the scenario's `known_issue` notes cover, which are not counted as problems. */
        val known: String
    }

    private object AZ : Texts {
        private val devices = mapOf("phone" to "telefon", "tablet" to "planşet", "desktop" to "kompüter")

        override fun problem(problem: SiteProblem): String {
            val screens = problem.devices.joinToString(", ") { devices[it] ?: it }
            return when {
                problem.page.isEmpty() -> problem.text
                screens.isEmpty() -> "${problem.page} səhifəsində: ${problem.text}"
                else -> "${problem.page} səhifəsində ($screens): ${problem.text}"
            }
        }

        override fun checksPassed(count: Int) = "$count yoxlama keçdi."

        override fun delivered(
            events: Int,
            delivered: Int,
            slowestMs: Long?,
        ) = "Real-time: $events hadisədən $delivered-i bütün alıcılarına çatdı" + (slowestMs?.let { " (ən gec $it ms)." } ?: ".")

        override val known = "Əvvəlcədən bilinən fərqlər, problem sayılmır"

        override val listCut = "Siyahı tam olmaya bilər: bəzi yoxlamaların mətni qısaldılıb; hamısı ətraflı hesabatdadır."

        override fun title(campaign: String) = "Qısa nəticə: $campaign"

        override fun lead(
            target: String,
            testers: Int,
            duration: String,
        ) = "Pətək $target saytını $testers testerlə $duration ərzində yoxladı."

        override fun stopped(reason: String) = "Run vaxtından əvvəl dayandı: $reason."

        override fun rollCallMissing() = "Testerlərin yoxlaması yazılmayıb: kimin hansı addıma çatmadığı bilinmir."

        override fun leftOut(
            planned: Int,
            left: Int,
            uncovered: Int,
        ) = listOfNotNull(
            "Planlanan $planned testerdən $left nəfəri bütün addımlarına çatmadı.".takeIf { left > 0 },
            "$uncovered addımı heç kim icra etmədi.".takeIf { uncovered > 0 },
            "Kim və niyə: hesabatın \"${ReportFormat.ROLL_CALL_TITLE}\" bölməsi.",
        ).joinToString(" ")

        override fun verdict(
            findings: Int,
            passed: Int,
            steps: Int,
        ) = if (findings ==
            0
        ) {
            "Problem tapılmadı: $steps addımdan $passed-i keçdi."
        } else {
            "$findings problem tapıldı; $steps addımdan $passed-i keçdi."
        }

        override fun shelf(shelf: Shelf) =
            when (shelf) {
                Shelf.SITE_BUG -> "Saytda düzəldilməli"
                Shelf.TOOL_GAP -> "Pətək bacarmadı (saytın xətası deyil)"
                Shelf.INVESTIGATE -> "Bir insan baxmalıdır"
            }

        override fun sentence(finding: FindingRecord): String {
            val step = "„${finding.scenarioStep}“"
            return when (finding.findingClass) {
                FindingClass.BACKEND -> "$step addımında sayt dəyişikliyi düzgün saxlamadı və ya gözlənilən cavabı vermədi."
                FindingClass.DELIVERY_UI -> "$step addımında dəyişiklik saxlanıldı, amma istifadəçilər onu ekranda görmədi."
                FindingClass.SITE_CHECK -> "$step addımında kodun yoxlaması saytda problem tapdı: ${SiteProblems.saw(finding)}"
                FindingClass.INVESTIGATE -> "$step addımında mənbələr uyğun gəlmir; səbəbi aydınlaşdırılmalıdır."
                FindingClass.FLAKY -> "$step addımı təkrar run-larda gah keçir, gah keçmir."
                FindingClass.AGENT_FAILURE -> "$step addımında tester işini bitirə bilmədi."
                FindingClass.INCONCLUSIVE -> "$step addımında yoxlama qərara gələ bilmədi: sübut yetərli deyildi."
            }
        }

        override fun seenBy(testers: Int) = " ($testers tester gördü)"

        override fun notChecked(count: Int) =
            "Bu test hər şeyi əhatə etmir: ssenari $count şeyi yoxlamadı (hansıları və niyə, ətraflı hesabatdadır)."

        override val details = "Bütün addımlar, sübutlar və screenshot-lar: ətraflı hesabat"
    }

    private object EN : Texts {
        override fun problem(problem: SiteProblem): String {
            val screens = problem.devices.joinToString(", ")
            return when {
                problem.page.isEmpty() -> problem.text
                screens.isEmpty() -> "On ${problem.page}: ${problem.text}"
                else -> "On ${problem.page} ($screens): ${problem.text}"
            }
        }

        override fun checksPassed(count: Int) = "$count checks passed."

        override fun delivered(
            events: Int,
            delivered: Int,
            slowestMs: Long?,
        ) = "Real-time: $delivered of $events events reached all their receivers" + (slowestMs?.let { " (slowest $it ms)." } ?: ".")

        override val known = "Already known differences, not counted as problems"

        override val listCut = "The list may be incomplete: some checks' text was cut; all of it is in the detailed report."

        override fun title(campaign: String) = "Summary: $campaign"

        override fun lead(
            target: String,
            testers: Int,
            duration: String,
        ) = "Pətək checked $target with $testers testers in $duration."

        override fun stopped(reason: String) = "The run stopped before its end: $reason."

        override fun rollCallMissing() = "The roll call was not recorded: who did not get to which step is not known."

        override fun leftOut(
            planned: Int,
            left: Int,
            uncovered: Int,
        ) = listOfNotNull(
            "Of $planned planned testers, $left did not get to all their steps.".takeIf { left > 0 },
            "$uncovered steps were run by nobody.".takeIf { uncovered > 0 },
            "Who and why: the report's roll call.",
        ).joinToString(" ")

        override fun verdict(
            findings: Int,
            passed: Int,
            steps: Int,
        ) = if (findings ==
            0
        ) {
            "No problems found: $passed of $steps steps passed."
        } else {
            "$findings problems found; $passed of $steps steps passed."
        }

        override fun shelf(shelf: Shelf) =
            when (shelf) {
                Shelf.SITE_BUG -> "To fix on the site"
                Shelf.TOOL_GAP -> "Pətək could not do it (not the site's fault)"
                Shelf.INVESTIGATE -> "A person should look"
            }

        override fun sentence(finding: FindingRecord): String {
            val step = "\"${finding.scenarioStep}\""
            return when (finding.findingClass) {
                FindingClass.BACKEND -> "In step $step the site did not store the change correctly or answered wrongly."
                FindingClass.DELIVERY_UI -> "In step $step the change was stored, but users did not see it on screen."
                FindingClass.SITE_CHECK -> "In step $step a check made by code found a problem on the site: ${SiteProblems.saw(finding)}"
                FindingClass.INVESTIGATE -> "In step $step the sources disagree; the cause needs a closer look."
                FindingClass.FLAKY -> "Step $step passes in some runs and fails in others."
                FindingClass.AGENT_FAILURE -> "In step $step a tester could not finish its task."
                FindingClass.INCONCLUSIVE -> "In step $step a check could not reach a verdict: its evidence was not enough."
            }
        }

        override fun seenBy(testers: Int) = " (seen by $testers testers)"

        override fun notChecked(count: Int) =
            "This test does not cover everything: its scenario left $count things unchecked (which and why: the detailed report)."

        override val details = "Every step, its proof and screenshots: the detailed report"
    }

    private fun esc(text: String): String =
        text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

    private companion object {
        const val CSS =
            ":root{color-scheme:light dark;--fg:#1f2937;--bg:#fff;--ok:#15803d;--bad:#b91c1c;--muted:#6b7280}" +
                "@media (prefers-color-scheme: dark){:root{--fg:#e5e7eb;--bg:#111827;--ok:#4ade80;--bad:#f87171;--muted:#9ca3af}}" +
                "body{margin:0;background:var(--bg);color:var(--fg);font:16px/1.55 system-ui,sans-serif}" +
                "main{max-width:720px;margin:0 auto;padding:32px 20px}h1{font-size:1.6rem;margin:0 0 8px}" +
                ".lead{color:var(--muted)}.verdict{font-weight:700;font-size:1.15rem}.verdict.ok{color:var(--ok)}" +
                ".verdict.bad{color:var(--bad)}.passed{color:var(--ok)}h2{font-size:1.1rem;margin-top:28px}li{margin:6px 0}.more{margin-top:32px}"
    }
}
