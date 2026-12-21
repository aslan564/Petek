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

import az.petek.core.ids.FindingId
import az.petek.core.ids.RunId
import az.petek.core.ids.StepId
import az.petek.evidence.domain.ArtifactType
import az.petek.evidence.testing.InMemoryArtifactStore
import az.petek.evidence.testing.InMemoryEvidence
import az.petek.reporting.ReportTestData
import az.petek.reporting.domain.RunNotFoundException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class BuildFindingBundlesUseCaseTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `a finding comes with its step and its evidence, text evidence inline and images by path`() =
        runBlocking<Unit> {
            val evidence = InMemoryEvidence()
            val artifacts = InMemoryArtifactStore(root)
            val run = ReportTestData.run()
            evidence.create(run)
            val step = ReportTestData.step("read_announce", "a17", stepId = "stp_read_announce_a17")
            evidence.step(step)
            val screenshot = artifacts.write(run.runId, step.stepId, "a17", ArtifactType.SCREENSHOT, byteArrayOf(1, 2, 3))
            val oracle = artifacts.write(run.runId, step.stepId, "a17", ArtifactType.ORACLE, "{\"status\":\"published\"}".toByteArray())
            listOf(screenshot, oracle).forEach { record ->
                Files.createDirectories(artifacts.resolve(record).parent)
                Files.write(artifacts.resolve(record), artifacts.contents.getValue(record.artifactId))
                evidence.artifact(record)
            }
            evidence.finding(
                ReportTestData.finding(
                    "fnd_1",
                    "read_announce",
                    "a17",
                    artifacts = listOf(screenshot.artifactId.value, oracle.artifactId.value),
                ),
            )
            evidence.finding(ReportTestData.finding("fnd_2", "join", "a07"))
            val useCase =
                BuildFindingBundlesUseCase(
                    evidence,
                    evidence,
                    artifacts,
                    Dispatchers.Unconfined,
                    traces = { id -> listOf("2026-09-26 ERROR [$id] NullPointerException in AnnouncementService") },
                )

            val bundle = useCase.bundles(run.runId, FindingId("fnd_1")).single()

            bundle.target shouldBe "https://staging.portal.test"
            bundle.step?.stepId shouldBe StepId("stp_read_announce_a17")
            bundle.evidence.map { it.type } shouldBe listOf(ArtifactType.SCREENSHOT, ArtifactType.ORACLE)
            bundle.evidence[0].text shouldBe null
            bundle.evidence[0].path shouldBe artifacts.resolve(screenshot).toString()
            bundle.evidence[1].text shouldBe "{\"status\":\"published\"}"
            bundle.serverLog shouldBe listOf("2026-09-26 ERROR [${step.correlationId.value}] NullPointerException in AnnouncementService")
            useCase.bundles(run.runId).map { it.finding.findingId.value } shouldBe listOf("fnd_1", "fnd_2")
            useCase.bundles(run.runId, FindingId("fnd_none")).shouldBeEmpty()
            shouldThrow<RunNotFoundException> { useCase.bundles(RunId("run_unknown")) }
        }

    @Test
    fun `an agent failure without evidence of its own shows the screenshot and texts of the step it failed at`() =
        runBlocking<Unit> {
            val evidence = InMemoryEvidence()
            val artifacts = InMemoryArtifactStore(root)
            val run = ReportTestData.run()
            evidence.create(run)
            val step = ReportTestData.step("checkout", "a03", stepId = "stp_checkout_a03", detail = "The pay button is missing")
            evidence.step(step)
            val screenshot = artifacts.write(run.runId, step.stepId, "a03", ArtifactType.SCREENSHOT, byteArrayOf(1, 2, 3))
            val tree = artifacts.write(run.runId, step.stepId, "a03", ArtifactType.A11Y, "- button \"Back\"".toByteArray())
            listOf(screenshot, tree).forEach { record ->
                Files.createDirectories(artifacts.resolve(record).parent)
                Files.write(artifacts.resolve(record), artifacts.contents.getValue(record.artifactId))
                evidence.artifact(record)
            }
            evidence.finding(ReportTestData.finding("fnd_1", "checkout", "a03", note = "Agent failure: problem_reported."))

            val bundle = BuildFindingBundlesUseCase(evidence, evidence, artifacts, Dispatchers.Unconfined).bundles(run.runId).single()

            bundle.evidence.map { it.type } shouldBe listOf(ArtifactType.SCREENSHOT, ArtifactType.A11Y)
            bundle.evidence[1].text shouldBe "- button \"Back\""
        }

    @Test
    fun `an agent failure on its do step shows what the step's turns left, not another tester's`() =
        runBlocking<Unit> {
            val evidence = InMemoryEvidence()
            val artifacts = InMemoryArtifactStore(root)
            val run = ReportTestData.run()
            evidence.create(run)
            // As a run records it: the do step itself has no files; its turns, recorded as their own steps, have them.
            evidence.step(ReportTestData.step("checkout", "a03"))
            val turn = ReportTestData.step("checkout", "a03", stepId = "stp_turn_2_a03", action = "report_problem bug")
            val other = ReportTestData.step("checkout", "a04", stepId = "stp_turn_1_a04", action = "click 3")
            listOf(turn, other).forEach { evidence.step(it) }
            val screenshot = artifacts.write(run.runId, turn.stepId, "a03", ArtifactType.SCREENSHOT, byteArrayOf(1, 2, 3))
            val prompt = artifacts.write(run.runId, turn.stepId, "a03", ArtifactType.PROMPT, "# User (decision 2)".toByteArray())
            val foreign = artifacts.write(run.runId, other.stepId, "a04", ArtifactType.SCREENSHOT, byteArrayOf(4))
            listOf(screenshot, prompt, foreign).forEach { record ->
                Files.createDirectories(artifacts.resolve(record).parent)
                Files.write(artifacts.resolve(record), artifacts.contents.getValue(record.artifactId))
                evidence.artifact(record)
            }
            evidence.finding(ReportTestData.finding("fnd_1", "checkout", "a03", note = "Agent failure: problem_reported."))

            val bundle = BuildFindingBundlesUseCase(evidence, evidence, artifacts, Dispatchers.Unconfined).bundles(run.runId).single()

            bundle.evidence.map { it.path } shouldBe listOf(artifacts.resolve(screenshot).toString(), artifacts.resolve(prompt).toString())
            bundle.evidence[1].text shouldBe "# User (decision 2)"
        }

    @Test
    fun `the log file source returns the lines with the correlation id, bounded, and nothing for a missing file`() =
        runBlocking<Unit> {
            val log = Files.writeString(root.resolve("app.log"), "a cid-1 x\nb other\nc cid-1 y\n")

            az.petek.reporting.infrastructure
                .LogFileTraceSource(log, maxLines = 1)
                .lines("cid-1") shouldBe listOf("a cid-1 x")
            az.petek.reporting.infrastructure
                .LogFileTraceSource(root.resolve("absent.log"))
                .lines("cid-1")
                .shouldBeEmpty()
        }
}
