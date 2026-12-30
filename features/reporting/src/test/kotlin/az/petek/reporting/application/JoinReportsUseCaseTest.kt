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

package az.petek.reporting.application

import az.petek.core.ids.RunId
import az.petek.evidence.domain.EvidenceSource
import az.petek.evidence.domain.FindingClass
import az.petek.evidence.domain.RunResult
import az.petek.evidence.domain.StepStatus
import az.petek.evidence.domain.Verdict
import az.petek.evidence.testing.InMemoryArtifactStore
import az.petek.evidence.testing.InMemoryEvidence
import az.petek.reporting.ReportTestData.START
import az.petek.reporting.ReportTestData.assertion
import az.petek.reporting.ReportTestData.finding
import az.petek.reporting.ReportTestData.run
import az.petek.reporting.ReportTestData.step
import az.petek.reporting.domain.JoinedOutcome
import az.petek.reporting.infrastructure.JoinedReportHtmlWriter
import az.petek.reporting.infrastructure.JoinedReportMarkdownWriter
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** Two passes that went side by side, each in an evidence folder of its own, told in one report (the testers' P21). */
class JoinReportsUseCaseTest {
    @TempDir
    lateinit var dir: Path

    private val useCase = JoinReportsUseCase(listOf(JoinedReportHtmlWriter(), JoinedReportMarkdownWriter()))

    /** A folder with one run: everybody joined; `read` passed or the site failed it for a01 and a02. */
    private suspend fun folder(
        name: String,
        id: String,
        passes: Boolean,
        note: String = "the list <b>lacks</b> the | note ![x](https://evil.test/p.png)",
        result: RunResult = if (passes) RunResult.PASSED else RunResult.FAILED,
    ): JoinReportsUseCase.Source {
        val evidence = InMemoryEvidence()
        val runId = RunId(id)
        evidence.create(run(runId, startedAt = START, result = result))
        evidence.step(step("join", "a01", runId = runId))
        for (agent in listOf("a01", "a02")) {
            evidence.step(step("read", agent, runId = runId))
            val verdict = if (passes) Verdict.PASSED else Verdict.FAILED
            evidence.assertion(assertion("read", agent, EvidenceSource.RECEIVER, verdict, runId = runId))
            if (!passes) evidence.finding(finding("fnd_$agent", "read", agent, FindingClass.BACKEND, note = note).copy(runId = runId))
        }
        val root = dir.resolve(name)
        return JoinReportsUseCase.Source(root, evidence, evidence, InMemoryArtifactStore(root), runId = null)
    }

    @Test
    fun `a finding both runs share is told once, and each step has one column per run`() =
        runBlocking<Unit> {
            val one = folder("one", "run_1", passes = false)
            val two = folder("two", "run_2", passes = false)
            val three = folder("three", "run_3", passes = true)
            three.let { (it.runs as InMemoryEvidence).step(step("late", "a01", status = StepStatus.PASSED, runId = RunId("run_3"))) }

            val result = useCase.join(listOf(one, two, three), dir.resolve("joined"))

            result.report.result shouldBe RunResult.FAILED
            val shared = result.report.findings.single()
            shared.runs shouldBe listOf(1, 2)
            shared.testers shouldBe 4
            result.report.steps.associate { it.scenarioStep to it.outcomes } shouldBe
                mapOf(
                    "join" to listOf(JoinedOutcome.PASSED, JoinedOutcome.PASSED, JoinedOutcome.PASSED),
                    "read" to listOf(JoinedOutcome.SITE, JoinedOutcome.SITE, JoinedOutcome.PASSED),
                    "late" to listOf(null, null, JoinedOutcome.PASSED),
                )
        }

    @Test
    fun `two problems of one kind in the same step stay two and say what was seen`() =
        runBlocking<Unit> {
            fun withError(
                source: JoinReportsUseCase.Source,
                seen: String,
            ) = source.also {
                val evidence = it.runs as InMemoryEvidence
                runBlocking {
                    val note = "The step passed, but the page itself reported an error meanwhile."
                    val record = finding("fnd_page", "join", "a01", FindingClass.INVESTIGATE, b = seen, c = null, note = note)
                    evidence.finding(record.copy(runId = evidence.latest()!!.runId))
                }
            }
            val refused = "the page GET /billing answered 403"
            val one = withError(folder("one", "run_1", passes = true), refused)
            val two = withError(folder("two", "run_2", passes = true), "the page's own code failed: TypeError")

            val findings = useCase.join(listOf(one, two), dir.resolve("joined")).report.findings

            findings.map { it.runs } shouldBe listOf(listOf(1), listOf(2))
            findings.first().text shouldContain refused
        }

    @Test
    fun `steps and findings of different scenarios stay apart, and a known issue is no plain pass`() =
        runBlocking<Unit> {
            val one = folder("one", "run_1", passes = false)
            val two = folder("two", "run_2", passes = false)
            val evidence = two.runs as InMemoryEvidence
            evidence.create(evidence.latest()!!.copy(runId = RunId("run_9"), campaignName = "Other", startedAt = START.plusSeconds(9)))
            val known = assertion("read", "a01", EvidenceSource.RECEIVER, Verdict.KNOWN_ISSUE, runId = RunId("run_9"))
            evidence.step(step("read", "a01", runId = RunId("run_9")))
            evidence.assertion(known)

            val report = useCase.join(listOf(one, two), dir.resolve("joined")).report

            val name =
                report.runs[0]
                    .model.run.campaignName
            report.steps.associate { it.scenarioStep to it.outcomes } shouldBe
                mapOf(
                    "$name / join" to listOf(JoinedOutcome.PASSED, null),
                    "$name / read" to listOf(JoinedOutcome.SITE, null),
                    "Other / read" to listOf(null, JoinedOutcome.KNOWN_ISSUE),
                )
            report.findings.single().scenarioStep shouldBe "$name / read"
        }

    @Test
    fun `both formats name the folders, link the runs' own reports and keep the site's words harmless`() =
        runBlocking<Unit> {
            val one = folder("first folder", "run_1", passes = false)
            val two = folder("two", "run_2", passes = true)
            val page = dir.resolve("first folder/run_1/report/index.html")
            Files.createDirectories(page.parent)
            Files.writeString(page, "")

            val files = useCase.join(listOf(one, two), dir.resolve("joined/run_1")).files

            val html = Files.readString(files[0])
            html shouldContain "href=\"../../first%20folder/run_1/report/index.html\""
            html shouldContain "the list &lt;b&gt;lacks&lt;/b&gt; the | note"
            html shouldNotContain "run_2/report/index.html"
            val markdown = Files.readString(files[1])
            markdown shouldContain "| 2 | run_2 |"
            markdown shouldContain "the list \\<b>lacks\\</b> the \\| note !\\[x\\]("
        }

    @Test
    fun `a store without a finished run and one run named twice are refused`() =
        runBlocking<Unit> {
            val one = folder("one", "run_1", passes = true)
            val running = folder("two", "run_2", passes = true, result = RunResult.RUNNING)

            shouldThrow<JoinRefusedException> { useCase.join(listOf(one, running), dir) }.message shouldContain "No finished run"
            shouldThrow<JoinRefusedException> { useCase.join(listOf(one, one), dir) }.message shouldContain "named twice"
        }
}
