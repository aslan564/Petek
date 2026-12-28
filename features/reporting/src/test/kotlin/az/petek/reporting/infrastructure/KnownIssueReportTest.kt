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

import az.petek.core.testing.SequentialIdGenerator
import az.petek.evidence.domain.EvidenceSource
import az.petek.evidence.domain.RunResult
import az.petek.evidence.domain.Verdict
import az.petek.reporting.ReportTestData
import az.petek.reporting.ReportTestData.assertion
import az.petek.reporting.ReportTestData.noted
import az.petek.reporting.domain.ReportModel
import az.petek.reporting.domain.ThreeSourceJudge
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test

/** How the checks with a `known_issue` note read in every report. */
class KnownIssueReportTest {
    private fun model(vararg verdicts: Pair<String, Verdict>): ReportModel {
        val sample = SampleReport.model()
        return sample.copy(
            run = ReportTestData.run(result = RunResult.PASSED),
            summary = sample.summary.copy(assertionsKnown = verdicts.count { it.second == Verdict.KNOWN_ISSUE }),
            findings = emptyList(),
            assertions = verdicts.map { (agent, verdict) -> noted("read", agent, verdict) },
        )
    }

    private val shown = model("a01" to Verdict.KNOWN_ISSUE, "a02" to Verdict.KNOWN_ISSUE, "a03" to Verdict.PASSED)

    @Test
    fun `a run with a known issue says it passed with one, once however many testers saw it`() {
        val md = MarkdownReportWriter().render(shown)

        md shouldContain "| Nəticə | keçdi, 1 bilinən fərqlə |"
        md shouldContain "4 keçmədi · 2 ötürüldü · 2 bilinən fərq |"
        md shouldContain "## Bilinən fərqlər (1)"
        md shouldContain "| BUG-12: Ad yerinə nömrə çıxır | read | visible_text | hələ var | 2 | expected → observed | 2027-01-31 |"
        val html = HtmlReportWriter().render(shown)
        html shouldContain "keçdi, 1 bilinən fərqlə"
        html shouldContain "Bilinən fərqlər (1)"
        html shouldContain "BUG-12: Ad yerinə nömrə çıxır"
    }

    @Test
    fun `a fixed difference asks for its note to be removed and is not counted`() {
        val md = MarkdownReportWriter().render(model("a01" to Verdict.PASSED))

        md shouldContain "| Nəticə | keçdi |"
        md shouldContain "düzəlib: ssenaridən qeydi silin"
    }

    @Test
    fun `an expired note is not called known`() {
        val md = MarkdownReportWriter().render(model("a01" to Verdict.FAILED, "a02" to Verdict.KNOWN_ISSUE))

        md shouldContain "keçmədi: qeydin vaxtı bitib"
        md shouldNotContain "hələ var"
    }

    @Test
    fun `a run without notes reads as before`() {
        val model = SampleReport.model()

        MarkdownReportWriter().render(model) shouldNotContain "ilinən fərq"
        HtmlReportWriter().render(model) shouldNotContain "ilinən fərq"
        CustomerSummaryWriter().render(model) shouldNotContain "bilinən fərq"
    }

    @Test
    fun `the short summary and the CI report name it apart from the problems`() {
        CustomerSummaryWriter().render(shown) shouldContain "Əvvəlcədən bilinən fərqlər, problem sayılmır (1)"
        CustomerSummaryWriter(english = true).render(shown) shouldContain "Already known differences, not counted as problems (1)"
        JUnitReportWriter().render(shown) shouldContain "<property name=\"known_issues\" value=\"1\"/>"
    }

    @Test
    fun `the judge makes no finding of a known issue, and still one of another failing check`() {
        val judge = ThreeSourceJudge(SequentialIdGenerator())
        val known = noted("read", "a01", Verdict.KNOWN_ISSUE)
        val other = assertion("read", "a01", EvidenceSource.RECEIVER, Verdict.FAILED, expected = "Profil")

        judge.findings(ReportTestData.run(), listOf(known)).shouldBeEmpty()
        judge
            .findings(ReportTestData.run(), listOf(known, other))
            .single()
            .b
            .orEmpty() shouldBe "Profil -> observed"
    }
}
