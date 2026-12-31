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

import az.petek.core.ids.CorrelationId
import az.petek.core.testing.SequentialIdGenerator
import az.petek.evidence.domain.FindingClass
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepRecord
import az.petek.evidence.domain.StepStatus
import az.petek.reporting.ReportTestData
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test

/** What `site_health` saw is told once: a message many pages and testers met, and a problem its own notes repeat. */
class PageMessageFindingsTest {
    private val judge = ThreeSourceJudge(SequentialIdGenerator())
    private val run = ReportTestData.run()
    private val refused = "GET /api/setting/version-info -> 403"

    /** One tester's failed `site_health`: its parts, then its own record. */
    private fun health(
        agent: String,
        outcome: String,
        messages: String? = null,
        noted: String = outcome,
        step: String = "public-pages",
        status: StepStatus = StepStatus.FAILED,
    ): List<StepRecord> {
        fun record(
            name: String,
            action: String,
            status: StepStatus,
            detail: String,
        ) = ReportTestData.step(step, agent, status, StepKind.RUN, detail, action, "stp_$step$agent$name", correlation = "cor_$step$agent")
        return listOfNotNull(
            messages?.let { record("m", "site_health: page message", StepStatus.SKIPPED, it) },
            record("p", "site_health: problems found", status, noted),
            record("r", "run site_health", status, "unhealthy_page: $outcome"),
        )
    }

    @Test
    fun `a problem whose own words contain a failure key is one finding about the site`() {
        val problem = "/: console error: Refused to run an inline handler. The action has been blocked."

        val findings = judge.findings(run, emptyList(), health("a01", "1 problem(s): $problem", noted = problem))

        findings.map { it.findingClass } shouldContainExactly listOf(FindingClass.SITE_CHECK)
    }

    @Test
    fun `an error of the page's own program says what it means for a reader, another message does not`() {
        fun noteOf(message: String) =
            judge
                .findings(
                    run,
                    emptyList(),
                    health("a01", "1 problem(s): /: console error: $message", "console error: $message\n  /"),
                ).single()
                .note

        noteOf("SyntaxError: \"[object Object]\" is not valid JSON") shouldContain "may keep showing old data"
        noteOf("Failed to load resource: the server responded with a status of 404") shouldNotContain "old data"
    }

    @Test
    fun `a request that failed on the pages of several testers is one finding with all the pages`() {
        fun seen(
            agent: String,
            vararg pages: String,
        ) = health(
            agent,
            "1 problem(s): request failed on ${pages.size} pages (${pages.joinToString()}): $refused",
            "request failed: $refused\n" + pages.joinToString("\n") { "  $it" },
        )

        val steps = seen("a01", "/a", "/b (phone)", "/b (tablet)", "/c") + seen("a02", "/d", "/e") + seen("a03", "/a", "/e")
        val finding = judge.findings(run, emptyList(), steps).single()

        finding.findingClass shouldBe FindingClass.SITE_CHECK
        finding.b shouldBe
            "unhealthy_page: 1 problem(s): request failed on 5 pages, seen by 3 testers (/a, /b (phone), /c and 2 more): $refused"
        finding.note shouldContain "(unhealthy_page)"
        SiteProblems.of(listOf(finding)).single().text shouldContain "on 5 pages"
        SiteProblems.truncated(listOf(finding)) shouldBe false
    }

    @Test
    fun `the other problems a tester saw stay its own finding, counted without the shared message`() {
        val wide = "/a is 12 px wider than a 375px screen"
        val steps =
            health(
                "a01",
                "2 problem(s): $wide; /a: request failed: $refused",
                "request failed: $refused\n  /a",
            ) + health("a02", "1 problem(s): /b: request failed: $refused", "request failed: $refused\n  /b", step = "admin-pages")

        judge.findings(run, emptyList(), steps).map { it.agentId?.value to it.b } shouldContainExactly
            listOf(
                "a01" to "unhealthy_page: 1 problem(s): $wide",
                "a01" to "unhealthy_page: 1 problem(s): request failed on 2 pages, seen by 2 testers (/a, /b): $refused",
            )
    }

    @Test
    fun `a message that holds the sign between problems is still one problem of the summary`() {
        val policy = "Refused to run a handler: directive \"script-src 'self'; style-src 'self'\""
        val steps = health("a01", "1 problem(s): /: console error: $policy", "console error: $policy\n  /")

        SiteProblems.of(judge.findings(run, emptyList(), steps)).size shouldBe 1
    }

    @Test
    fun `an attempt that passed in the end leaves no message behind`() {
        val steps = health("a01", "nothing wrong", "request failed: $refused\n  /a", status = StepStatus.PASSED)

        judge.findings(run, emptyList(), steps).shouldBeEmpty()
    }

    @Test
    fun `a check that only met messages does not hide another check of the step that found a problem`() {
        val wide = "/b is 12 px wider than a 375px screen"
        val messages = health("a01", "1 problem(s): /a: request failed: $refused", "request failed: $refused\n  /a")
        // The same tester in the same step, in another action.
        val problem = health("a01", "1 problem(s): $wide").map { it.copy(correlationId = CorrelationId("cor_other")) }

        judge.findings(run, emptyList(), messages + problem).map { it.b } shouldContainExactlyInAnyOrder
            listOf("unhealthy_page: 1 problem(s): $wide", "unhealthy_page: 1 problem(s): /a: request failed: $refused")
    }
}
