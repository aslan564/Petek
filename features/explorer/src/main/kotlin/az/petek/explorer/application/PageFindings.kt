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

package az.petek.explorer.application

import az.petek.browser.domain.HttpProbeResult
import az.petek.browser.domain.PageHealth
import az.petek.core.ids.ArtifactId
import az.petek.explorer.domain.FindingKind
import az.petek.explorer.domain.PageFacts
import az.petek.explorer.domain.PageHeuristics
import az.petek.explorer.domain.Severity
import az.petek.explorer.domain.UrlPatterns
import java.net.URI

/** What the browser saw while the page was open: read at once, since the next page takes its place. */
internal data class SeenHealth(
    val page: PageHealth?,
    val overflow: Int?,
)

/** Writes down what is wrong with a page the explorer read as [role]: slow, empty, hard to use, broken in the browser. */
internal class PageFindings(
    private val context: ExplorationContext,
    private val role: String,
) {
    suspend fun brokenLink(
        url: URI,
        text: String,
        fromPattern: String?,
        answer: HttpProbeResult,
        pageEvidence: List<ArtifactId> = emptyList(),
    ) {
        val http = context.capture.httpEvidence(role, answer.status, answer.body)
        val link = listOfNotNull("Link", text.takeIf { it.isNotBlank() }?.let { "'$it'" }, fromPattern?.let { "on $it" }).joinToString(" ")
        context.findings.record(
            FindingKind.BROKEN_LINK,
            Severity.MEDIUM,
            UrlPatterns.display(url),
            "$link points to ${UrlPatterns.display(url)}, which answers ${answer.status}.",
            role,
            pageEvidence + http,
            key = "${FindingKind.BROKEN_LINK}|${UrlPatterns.display(url)}",
        )
    }

    suspend fun httpError(
        url: URI,
        answer: HttpProbeResult,
        severity: Severity,
    ) {
        val http = context.capture.httpEvidence(role, answer.status, answer.body)
        context.findings.record(
            FindingKind.HTTP_ERROR,
            severity,
            UrlPatterns.display(url),
            "The page answers ${answer.status}.",
            role,
            listOf(http),
        )
    }

    suspend fun record(
        url: URI,
        facts: PageFacts,
        load: PageLoad,
        evidence: List<ArtifactId>,
    ) {
        val page = UrlPatterns.display(url)
        val settings = context.settings
        val loadMs = load.millis
        if (!load.shown) {
            context.findings.record(
                FindingKind.UNEXPECTED_UI,
                Severity.MEDIUM,
                page,
                "The page loaded and stayed empty: no element and no text within ${settings.pageSettleTimeout} after it.",
                role,
                evidence,
            )
        }
        if (loadMs >= settings.slowPageMs) {
            val severity = if (loadMs >= settings.verySlowPageMs) Severity.HIGH else Severity.MEDIUM
            context.findings.record(
                FindingKind.SLOW_PAGE,
                severity,
                page,
                "The page took $loadMs ms to load (threshold ${settings.slowPageMs} ms), measured by the harness.",
                role,
                evidence,
            )
        }
        if (facts.accessibilityIssues.isNotEmpty()) {
            val severity = if (PageHeuristics.hasUnnamedFields(facts.accessibilityIssues)) Severity.MEDIUM else Severity.LOW
            context.findings.record(FindingKind.ACCESSIBILITY, severity, page, facts.accessibilityIssues.joinToString("; "), role, evidence)
        }
        if (facts.anomalies.isNotEmpty()) {
            context.findings.record(
                FindingKind.UNEXPECTED_UI,
                Severity.MEDIUM,
                page,
                "The page shows text that looks like a leaked error: " + facts.anomalies.joinToString(" | "),
                role,
                evidence,
            )
        }
    }

    /**
     * What the browser itself saw go wrong since the page started loading (script errors, failed requests to the site)
     * and whether the page fits a phone's screen. A message other pages repeat is one finding with all of them.
     * A session that cannot tell reports nothing, never a problem.
     */
    suspend fun recordHealth(
        url: URI,
        seen: SeenHealth,
        evidence: List<ArtifactId>,
    ) {
        val page = UrlPatterns.display(url)
        val settings = context.settings
        val (health, overflow) = seen
        health?.consoleErrors.orEmpty().forEach {
            val detail = "The page reported a script error: $it"
            context.findings.recordMessage(FindingKind.CONSOLE_ERROR, Severity.MEDIUM, page, it, detail, role, evidence)
        }
        health?.failedRequests.orEmpty().forEach {
            val severity = if (serverError(it)) Severity.HIGH else Severity.MEDIUM
            val detail = "A request of the page to the site failed: $it"
            context.findings.recordMessage(FindingKind.FAILED_REQUEST, severity, page, it, detail, role, evidence)
        }
        if (overflow != null && overflow > settings.mobileTolerancePx) {
            context.findings.record(
                FindingKind.MOBILE_OVERFLOW,
                Severity.MEDIUM,
                page,
                "At ${settings.phoneWidth}x${settings.phoneHeight} (a phone) the page is $overflow px wider than the screen: " +
                    "part of it is cut off or scrolls sideways.",
                role,
                evidence,
            )
        }
    }

    /** `GET /api/x -> 500`: the site itself failed, not the request. */
    private fun serverError(request: String): Boolean =
        request
            .substringAfterLast("-> ", "")
            .trim()
            .toIntOrNull()
            ?.let { it >= SERVER_ERROR } == true

    private companion object {
        const val SERVER_ERROR = 500
    }
}
