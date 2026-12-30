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

import az.petek.core.ids.AgentId
import az.petek.core.ids.ArtifactId
import az.petek.core.ids.CorrelationId
import az.petek.core.ids.RunId
import az.petek.core.ids.StepId
import az.petek.evidence.domain.ABORT_ACTION
import az.petek.evidence.domain.AbortDetail
import az.petek.evidence.domain.ArtifactRecord
import az.petek.evidence.domain.ArtifactStore
import az.petek.evidence.domain.ArtifactType
import az.petek.evidence.domain.CAPACITY_ACTION
import az.petek.evidence.domain.COVERAGE_ACTION
import az.petek.evidence.domain.CapacityDetail
import az.petek.evidence.domain.EXPLORER_NOTES_ACTION
import az.petek.evidence.domain.EvidenceSource.HARNESS
import az.petek.evidence.domain.EvidenceSource.ORACLE
import az.petek.evidence.domain.EvidenceSource.RECEIVER
import az.petek.evidence.domain.EvidenceSource.SENDER
import az.petek.evidence.domain.FindingClass
import az.petek.evidence.domain.NOT_COVERED
import az.petek.evidence.domain.NOT_REACHED_ACTION
import az.petek.evidence.domain.NotReached
import az.petek.evidence.domain.OTHER_ORIGINS_ACTION
import az.petek.evidence.domain.OtherOriginsDetail
import az.petek.evidence.domain.PageTimingRecord
import az.petek.evidence.domain.ROLL_CALL_ACTION
import az.petek.evidence.domain.ROSTER_ACTION
import az.petek.evidence.domain.RosterDetail
import az.petek.evidence.domain.SKIP_ACTION
import az.petek.evidence.domain.SkipDetail
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepStatus
import az.petek.evidence.domain.UNCOVERED_ACTION
import az.petek.evidence.domain.Verdict.FAILED
import az.petek.evidence.domain.Verdict.PASSED
import az.petek.evidence.domain.Verdict.SKIPPED
import az.petek.evidence.domain.WAVE_COVERAGE_ACTION
import az.petek.evidence.testing.InMemoryArtifactStore
import az.petek.evidence.testing.InMemoryEvidence
import az.petek.reporting.ReportTestData.RUN_ID
import az.petek.reporting.ReportTestData.START
import az.petek.reporting.ReportTestData.assertion
import az.petek.reporting.ReportTestData.event
import az.petek.reporting.ReportTestData.finding
import az.petek.reporting.ReportTestData.receipt
import az.petek.reporting.ReportTestData.run
import az.petek.reporting.ReportTestData.step
import az.petek.reporting.ReportTestData.usage
import az.petek.reporting.domain.AgentDirectory
import az.petek.reporting.domain.FailedAgentRow
import az.petek.reporting.domain.RunNotFoundException
import az.petek.reporting.domain.ScreenChangeRow
import az.petek.reporting.domain.StabilityRow
import az.petek.reporting.domain.StepRow
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.nio.file.Path

class BuildReportUseCaseTest {
    private val evidence = InMemoryEvidence()
    private val store = InMemoryArtifactStore(Path.of("/evidence"))
    private val names = AgentDirectory { mapOf(AgentId("a01") to "Əli Məmmədov", AgentId("a07") to "Vəli Həsənov") }
    private val useCase = BuildReportUseCase(evidence, evidence, store, names)

    private suspend fun artifact(
        stepId: String,
        owner: String,
        type: ArtifactType = ArtifactType.SCREENSHOT,
        runId: RunId = RUN_ID,
    ): ArtifactRecord = store.write(runId, StepId(stepId), owner, type, byteArrayOf(1, 2, 3)).also { evidence.artifact(it) }

    /** A small but complete run: one sender, receivers, a registration failure, a blocked agent and usage. */
    private suspend fun seedRun() {
        evidence.create(run())
        listOf(
            step("announce", "a01", StepStatus.PASSED, StepKind.DO, stepId = "stp_announce_a01", durationMs = 4_200),
            step("join", "a07", StepStatus.FAILED, StepKind.RUN, detail = "mail_timeout: no e-mail in 60s", stepId = "stp_join_a07"),
            step("read_announce", "a02", StepStatus.PASSED, StepKind.WAIT, stepId = "stp_wait_a02"),
            step("read_announce", "a03", StepStatus.BLOCKED, StepKind.DO, detail = "no progress for 120s", stepId = "stp_read_a03"),
            step("read_announce", null, kind = StepKind.SYSTEM, action = "network_observation", detail = "SSE, polling", stepId = "s1"),
            step("ticket", null, kind = StepKind.SYSTEM, action = "network_observation", detail = "POLLING,WEBSOCKET,", stepId = "s2"),
            step("ticket", null, kind = StepKind.SYSTEM, action = "teardown", detail = "IGNORED", stepId = "s3"),
            step("read_announce", "a02", StepStatus.FAILED, StepKind.ASSERT, detail = "timeout", stepId = "stp_assert_a02"),
            step("race", "a05", StepStatus.SKIPPED, StepKind.DO, stepId = "stp_race_a05"),
        ).forEach { evidence.step(it) }
        listOf(
            assertion("announce", "a01", SENDER, PASSED),
            assertion("announce", "a01", ORACLE, PASSED),
            assertion("read_announce", "a02", RECEIVER, FAILED),
            assertion("read_announce", "a02", ORACLE, PASSED),
            assertion("read_announce", "a04", HARNESS, FAILED),
            assertion("read_announce", "a04", ORACLE, SKIPPED),
        ).forEach { evidence.assertion(it) }
        evidence.event(event("evt_1"))
        evidence.receipt(receipt("evt_1", "a02", 700))
        evidence.receipt(receipt("evt_1", "a03", null, received = false))
        evidence.usage(usage("a01", input = 1_000_000, output = 234_567, cost = 0.03))
        evidence.usage(usage("a02", input = 234_567, output = 0, cost = null))
        evidence.finding(finding("fnd_1", "read_announce", "a02"))
    }

    @Test
    fun `the summary counts steps assertions agents duration tokens and cost`() =
        runTest {
            seedRun()

            val summary = useCase.build(RUN_ID).summary

            summary.stepsPassed shouldBe 2
            summary.stepsFailed shouldBe 2
            summary.assertionsPassed shouldBe 3
            summary.assertionsFailed shouldBe 2
            summary.assertionsSkipped shouldBe 1
            summary.agents shouldBe 6
            summary.durationMs shouldBe 245_000
            summary.inputTokens shouldBe 1_234_567
            summary.outputTokens shouldBe 234_567
            summary.costUsd shouldBe 0.03
        }

    @Test
    fun `real-time transports come from network observations without duplicates`() =
        runTest {
            seedRun()

            useCase.build(RUN_ID).summary.realtimeTransports shouldContainExactly listOf("SSE", "POLLING", "WEBSOCKET")
        }

    @Test
    fun `the step table lists do run and wait steps with their last screenshot`() =
        runTest {
            seedRun()
            artifact("stp_announce_a01", "a01")
            val last = artifact("stp_announce_a01", "a01")
            artifact("stp_announce_a01", "a01", ArtifactType.DOM)
            val join = artifact("stp_join_a07", "a07")

            val steps = useCase.build(RUN_ID).steps

            steps.map { it.scenarioStep to it.agentId } shouldContainExactly
                listOf("announce" to "a01", "join" to "a07", "read_announce" to "a02", "read_announce" to "a03", "race" to "a05")
            steps.first() shouldBe
                StepRow(
                    scenarioStep = "announce",
                    agentId = "a01",
                    agentName = "Əli Məmmədov",
                    kind = "DO",
                    status = "PASSED",
                    durationMs = 4_200,
                    detail = null,
                    screenshot = last.artifactId.value,
                )
            steps[1].screenshot shouldBe join.artifactId.value
            steps[2].screenshot.shouldBeNull()
            steps[2].agentName.shouldBeNull()
        }

    @Test
    fun `a page look's capture is linked from its own sub-action only`() =
        runTest {
            evidence.create(run())
            listOf(
                step("public-look", "a02", StepStatus.PASSED, StepKind.RUN, stepId = "open", startOffsetMs = 0, durationMs = 400),
                step("public-look", "a02", StepStatus.PASSED, StepKind.RUN, stepId = "look", startOffsetMs = 1_000),
                step("public-look", "a02", StepStatus.PASSED, StepKind.RUN, stepId = "after", startOffsetMs = 2_000, durationMs = 300),
            ).forEach { evidence.step(it) }
            val main = artifact("look", "a02", ArtifactType.VISUAL)
            artifact("look", "a02", ArtifactType.VISUAL)

            val shots = useCase.build(RUN_ID).steps.associate { it.durationMs to it.screenshot }

            shots[1_000L] shouldBe main.artifactId.value
            shots[400L].shouldBeNull()
            // A later row of the same agent and step borrows screenshots only, never a look.
            shots[300L].shouldBeNull()
        }

    @Test
    fun `the roll call sets the planned testers against who acted, who did not get to which step and the step nobody ran`() =
        runTest {
            evidence.create(run())
            listOf(
                step("harness", null, StepStatus.PASSED, StepKind.SYSTEM, detail = "4 testers: a01, a02, a03, a04", action = ROSTER_ACTION),
                step(
                    "harness",
                    null,
                    StepStatus.SKIPPED,
                    StepKind.SYSTEM,
                    detail = "over_capacity: 4 testers at once (4 in the run); this machine is advised for up to 2 at once, so slow pages",
                    action = CAPACITY_ACTION,
                    stepId = "stp_capacity",
                ),
                step(
                    "harness",
                    null,
                    StepStatus.SKIPPED,
                    StepKind.SYSTEM,
                    detail = OtherOriginsDetail.of(listOf("https://api.example.test", "https://stats.example")),
                    action = OTHER_ORIGINS_ACTION,
                    stepId = "stp_other_origins",
                ),
                step("join", "a01", StepStatus.PASSED, StepKind.RUN, stepId = "join_a01"),
                step("join", "a02", StepStatus.PASSED, StepKind.RUN, stepId = "join_a02"),
                step("read", "a01", StepStatus.PASSED, StepKind.DO, stepId = "read_a01"),
                step(
                    "read",
                    "a02",
                    StepStatus.SKIPPED,
                    StepKind.SYSTEM,
                    detail = "run_aborted: time budget of 2m used up",
                    action = NOT_REACHED_ACTION,
                    stepId = "nr_read_a02",
                ),
                step(
                    "read",
                    "a03",
                    StepStatus.SKIPPED,
                    StepKind.SYSTEM,
                    detail = "failed_earlier: registration_failed",
                    action = NOT_REACHED_ACTION,
                    stepId = "nr_read_a03",
                ),
                step(
                    "second_manager",
                    null,
                    StepStatus.FAILED,
                    StepKind.SYSTEM,
                    detail = "not_covered: no tester matched 'manager[n=2]' in the run; nobody ran this step",
                    action = UNCOVERED_ACTION,
                    stepId = "uncovered",
                ),
                step(
                    "harness",
                    null,
                    StepStatus.SKIPPED,
                    StepKind.SYSTEM,
                    detail = "run aborted: time budget of 2m used up; steps not run: approve",
                    action = ABORT_ACTION,
                    stepId = "stp_abort",
                ),
                step("harness", null, StepStatus.PASSED, StepKind.SYSTEM, detail = "done", action = ROLL_CALL_ACTION, stepId = "stp_rc"),
            ).forEach { evidence.step(it) }

            val model = useCase.build(RUN_ID)

            model.rollCall.planned shouldContainExactly listOf("a01", "a02", "a03", "a04")
            // A tester the harness only wrote about never acted; the roll call names it instead of counting it.
            model.rollCall.acted shouldContainExactly listOf("a01", "a02")
            model.summary.agents shouldBe 2
            model.rollCall.notReached.map { Triple(it.agentId, it.scenarioStep, it.key) } shouldContainExactly
                listOf(Triple("a02", "read", "run_aborted"), Triple("a03", "read", "failed_earlier"))
            model.rollCall.uncovered
                .single()
                .scenarioStep shouldBe "second_manager"
            model.rollCall.abortReason shouldBe "time budget of 2m used up"
            model.rollCall.overCapacity.shouldNotBeNull()
            model.rollCall.otherOrigins shouldBe listOf("https://api.example.test", "https://stats.example")
            model.rollCall.idle shouldContainExactly listOf("a04")
            model.rollCall.finished shouldBe 1
            model.rollCall.complete shouldBe false
            // The step nobody ran is a failed row; a step a tester did not get to is a row too, never its failure.
            model.summary.stepsFailed shouldBe 1
            model.steps.map { it.scenarioStep to it.status } shouldContainAll
                listOf("second_manager" to "FAILED", "read" to "SKIPPED")
            model.failedAgents.shouldBeEmpty()
        }

    @Test
    fun `a run where every planned tester got to every step is complete`() =
        runTest {
            evidence.create(run())
            evidence.step(step("harness", null, StepStatus.PASSED, StepKind.SYSTEM, detail = "1 testers: a01", action = ROSTER_ACTION))
            evidence.step(step("join", "a01", StepStatus.PASSED, StepKind.RUN))
            evidence.step(
                step("harness", null, StepStatus.PASSED, StepKind.SYSTEM, detail = "done", action = ROLL_CALL_ACTION, stepId = "rc"),
            )

            val call = useCase.build(RUN_ID).rollCall

            call.complete shouldBe true
            call.finished shouldBe 1
            call.idle.shouldBeEmpty()
        }

    @Test
    fun `a run whose roll call was never closed, killed or still going, never says nobody is missing`() =
        runTest {
            evidence.create(run())
            evidence.step(step("harness", null, StepStatus.PASSED, StepKind.SYSTEM, detail = "2 testers: a01, a02", action = ROSTER_ACTION))
            evidence.step(step("join", "a01", StepStatus.PASSED, StepKind.RUN))
            evidence.step(step("join", "a02", StepStatus.PASSED, StepKind.RUN, stepId = "join_a02"))

            val call = useCase.build(RUN_ID).rollCall

            call.recorded shouldBe false
            call.complete shouldBe false
            call.finished.shouldBeNull()
            call.idle.shouldBeEmpty()
        }

    @Test
    fun `a tester out since a failed gate or browser is left out of the steps that began without it, not finished`() =
        runTest {
            evidence.create(run())
            listOf(
                step("harness", null, StepStatus.PASSED, StepKind.SYSTEM, detail = "3 testers: a01, a02, a03", action = ROSTER_ACTION),
                step("join", "a01", StepStatus.PASSED, StepKind.RUN, stepId = "j1"),
                step("join", "a02", StepStatus.FAILED, StepKind.RUN, detail = "mail_timeout: no e-mail", stepId = "j2"),
                step("read", "a01", StepStatus.PASSED, StepKind.DO, stepId = "r1"),
                step(
                    "read",
                    "a02",
                    StepStatus.SKIPPED,
                    StepKind.SYSTEM,
                    detail = "agent failed earlier (mail_timeout)",
                    action = "skip",
                    stepId = "s2",
                ),
                // a03's browser never opened: it acted nowhere, and every step began without it.
                step(
                    "harness",
                    "a03",
                    StepStatus.ERROR,
                    StepKind.SYSTEM,
                    detail = "browser_error: launch timed out",
                    action = "open_session",
                    stepId = "o3",
                ),
                step(
                    "join",
                    "a03",
                    StepStatus.SKIPPED,
                    StepKind.SYSTEM,
                    detail = "agent failed earlier (browser_error)",
                    action = "skip",
                    stepId = "s3j",
                ),
                step(
                    "read",
                    "a03",
                    StepStatus.SKIPPED,
                    StepKind.SYSTEM,
                    detail = "agent failed earlier (browser_error)",
                    action = "skip",
                    stepId = "s3r",
                ),
                // The wave plan left a step's receivers without any wave that could serve them.
                step(
                    "late",
                    null,
                    StepStatus.FAILED,
                    StepKind.SYSTEM,
                    detail = "not_covered: no wave holds both",
                    action = "coverage",
                    stepId = "cov",
                ),
                step("harness", null, StepStatus.PASSED, StepKind.SYSTEM, detail = "done", action = ROLL_CALL_ACTION, stepId = "rc"),
            ).forEach { evidence.step(it) }

            val model = useCase.build(RUN_ID)
            val call = model.rollCall

            call.notReached.map { Triple(it.agentId, it.scenarioStep, it.key + ":" + it.reason) } shouldContainExactly
                listOf(
                    Triple("a02", "read", "failed_earlier:mail_timeout"),
                    Triple("a03", "join", "failed_earlier:browser_error"),
                    Triple("a03", "read", "failed_earlier:browser_error"),
                )
            call.idle.shouldBeEmpty()
            call.finished shouldBe 1
            call.uncovered.single().scenarioStep shouldBe "late"
            call.complete shouldBe false
            model.steps.map { Triple(it.scenarioStep, it.agentId, it.status) } shouldContainAll
                listOf(Triple("late", null, "FAILED"), Triple("read", "a02", "SKIPPED"), Triple("read", "a03", "SKIPPED"))
        }

    /**
     * The runner writes these records with the evidence domain's helpers (its tests read them back with the same
     * helpers), so the report must read what those helpers write: a rename on either side fails one of the two.
     */
    @Test
    fun `the roll call reads the runner's records as the evidence domain's helpers write them`() =
        runTest {
            evidence.create(run())
            listOf(
                step(
                    "harness",
                    null,
                    StepStatus.PASSED,
                    StepKind.SYSTEM,
                    detail = RosterDetail.of(listOf("a01", "a02", "a03")),
                    action = ROSTER_ACTION,
                ),
                step(
                    "harness",
                    null,
                    StepStatus.SKIPPED,
                    StepKind.SYSTEM,
                    detail = CapacityDetail.over(CapacityDetail.Numbers(live = 3, total = 3, advice = 2)),
                    action = CAPACITY_ACTION,
                    stepId = "cap",
                ),
                step("join", "a01", StepStatus.PASSED, StepKind.RUN, stepId = "j1"),
                step("join", "a02", StepStatus.FAILED, StepKind.RUN, detail = "mail_timeout: no e-mail", stepId = "j2"),
                step("read", "a01", StepStatus.PASSED, StepKind.DO, stepId = "r1"),
                step(
                    "read",
                    "a02",
                    StepStatus.SKIPPED,
                    StepKind.SYSTEM,
                    detail = SkipDetail.failedEarlier("mail_timeout"),
                    action = SKIP_ACTION,
                    stepId = "s2",
                ),
                step(
                    "read",
                    "a03",
                    StepStatus.SKIPPED,
                    StepKind.SYSTEM,
                    detail = NotReached.detail(NotReached.RUN_ABORTED, "the owner stopped it; at once"),
                    action = NOT_REACHED_ACTION,
                    stepId = "nr3",
                ),
                step(
                    "late",
                    null,
                    StepStatus.FAILED,
                    StepKind.SYSTEM,
                    detail = "$NOT_COVERED: 0 of 2 receivers could wait",
                    action = WAVE_COVERAGE_ACTION,
                    stepId = "cov",
                ),
                step(
                    "harness",
                    null,
                    StepStatus.SKIPPED,
                    StepKind.SYSTEM,
                    detail = AbortDetail.of("the owner stopped it; at once", listOf("wave 2: read, late")),
                    action = ABORT_ACTION,
                    stepId = "abort",
                ),
                step("harness", null, StepStatus.PASSED, StepKind.SYSTEM, detail = "done", action = ROLL_CALL_ACTION, stepId = "rc"),
            ).forEach { evidence.step(it) }

            val model = useCase.build(RUN_ID)
            val call = model.rollCall

            call.planned shouldContainExactly listOf("a01", "a02", "a03")
            call.notReached.map { Triple(it.agentId, it.scenarioStep, it.key + ":" + it.reason) } shouldContainExactly
                listOf(
                    Triple("a02", "read", "${NotReached.FAILED_EARLIER}:mail_timeout"),
                    Triple("a03", "read", "${NotReached.RUN_ABORTED}:the owner stopped it; at once"),
                )
            call.uncovered.map { it.scenarioStep to it.reason } shouldContainExactly listOf("late" to "0 of 2 receivers could wait")
            call.abortReason shouldBe "the owner stopped it; at once"
            call.overCapacity.shouldNotBeNull()
            call.complete shouldBe false
            // The tester left out since its failure is a row, never a passed or a failed one; the wave's gap fails.
            model.summary.stepsFailed shouldBe 2
            model.steps.map { Triple(it.scenarioStep, it.agentId, it.status) } shouldContainAll
                listOf(Triple("late", null, "FAILED"), Triple("read", "a02", "SKIPPED"))
        }

    @Test
    fun `a row without its own screenshot links the last one its agent took in that scenario step up to its end`() =
        runTest {
            evidence.create(run())
            listOf(
                step("read_announce", "a02", StepStatus.PASSED, StepKind.WAIT, stepId = "wait", startOffsetMs = 0, durationMs = 500),
                step("read_announce", "a02", StepStatus.PASSED, StepKind.DO, stepId = "act_1", startOffsetMs = 1_000),
                step("read_announce", "a02", StepStatus.PASSED, StepKind.DO, stepId = "act_2", startOffsetMs = 2_000),
                // The orchestrator's per-actor summary spans the whole action and has no screenshot of its own.
                step("read_announce", "a02", StepStatus.PASSED, StepKind.DO, stepId = "summary", startOffsetMs = 900, durationMs = 2_500),
                step("read_announce", "a03", StepStatus.FAILED, StepKind.DO, stepId = "other_agent", startOffsetMs = 1_000),
                step("announce", "a02", StepStatus.PASSED, StepKind.DO, stepId = "other_step", startOffsetMs = 5_000),
            ).forEach { evidence.step(it) }
            artifact("act_1", "a02")
            val last = artifact("act_2", "a02")
            artifact("act_2", "a02", ArtifactType.A11Y)
            artifact("other_step", "a02")

            val shots = useCase.build(RUN_ID).steps.associate { it.scenarioStep + "/" + it.agentId + "/" + it.durationMs to it.screenshot }

            shots["read_announce/a02/2500"] shouldBe last.artifactId.value
            // A wait that ended before any action has no screenshot yet; another agent never borrows one.
            shots["read_announce/a02/500"].shouldBeNull()
            shots["read_announce/a03/1000"].shouldBeNull()
        }

    @Test
    fun `the coverage the run recorded at its start comes back line by line, and counts as no step`() =
        runTest {
            evidence.create(run())
            evidence.step(step("announce", "a01"))
            evidence.step(
                step(
                    "harness",
                    null,
                    StepStatus.SKIPPED,
                    StepKind.SYSTEM,
                    detail = "The explorer never saw the site as manager.\nBOUNDARY of 'Göndər' was not written: no rules.",
                    action = COVERAGE_ACTION,
                ),
            )
            evidence.step(
                step(
                    "harness",
                    null,
                    StepStatus.SKIPPED,
                    StepKind.SYSTEM,
                    detail = "Broken link (/help): 404",
                    action = EXPLORER_NOTES_ACTION,
                    stepId = "notes",
                ),
            )
            // The runner's own record of a wave's receivers is another thing, never a line of the scenario's coverage.
            evidence.step(
                step("harness", null, StepStatus.PASSED, StepKind.SYSTEM, detail = "2 of 5 receivers could wait", action = "coverage"),
            )

            val model = useCase.build(RUN_ID)

            model.explorerNotes shouldContainExactly listOf("Broken link (/help): 404")
            model.coverage shouldContainExactly
                listOf("The explorer never saw the site as manager.", "BOUNDARY of 'Göndər' was not written: no rules.")
            model.summary.stepsPassed shouldBe 1
            model.summary.stepsFailed shouldBe 0
        }

    @Test
    fun `a step that could not judge what it sent is named as unchecked, once for all testers`() =
        runTest {
            evidence.create(run())
            val said = "could not judge the double click: no list shows what was sent."
            evidence.step(step("twice", "a01", kind = StepKind.RUN, detail = said).copy(judged = false))
            evidence.step(step("twice", "a02", kind = StepKind.RUN, detail = said).copy(judged = false))
            evidence.step(step("empty", "a01", kind = StepKind.RUN, detail = "/orders did not take its form."))
            evidence.step(step("words", "a01", kind = StepKind.RUN, detail = "could not judge, says the page itself"))

            useCase.build(RUN_ID).coverage shouldContainExactly listOf("twice: $said")
        }

    @Test
    fun `the pages' own timing comes back per page and screen as the median over the testers that timed it`() =
        runTest {
            evidence.create(run())

            fun timed(
                agent: String,
                page: String,
                load: Long,
                device: String? = "phone",
            ) = PageTimingRecord(
                RUN_ID,
                StepId("stp_$agent"),
                AgentId(agent),
                "public-pages",
                page,
                device,
                90,
                300,
                load,
                1_000,
                0.02,
                START,
            )
            listOf(timed("a01", "/", 900), timed("a02", "/", 1_300), timed("a03", "/", 1_100), timed("a01", "/", 700, "desktop"))
                .forEach { evidence.pageTiming(it) }

            val rows = useCase.build(RUN_ID).pageSpeed

            rows.map { listOf(it.page, it.device, it.testers, it.loadMs) } shouldBe
                listOf(listOf("/", "phone", 3, 1_100L), listOf("/", "desktop", 1, 700L))
            rows.first().largestPaintMs shouldBe 1_000
            rows.first().layoutShift shouldBe 0.02
        }

    @Test
    fun `screen changes of a single-page application stand apart from the loaded pages`() =
        runTest {
            evidence.create(run())

            fun changed(
                agent: String,
                page: String,
                ms: Long,
            ) = PageTimingRecord(
                RUN_ID,
                StepId("stp_$agent"),
                AgentId(agent),
                "orders",
                page,
                null,
                null,
                null,
                null,
                null,
                null,
                START,
                screenMs = ms,
            )
            listOf(changed("a01", "/orders", 400), changed("a02", "/orders", 900), changed("a02", "/orders", 600))
                .forEach { evidence.pageTiming(it) }

            val report = useCase.build(RUN_ID)

            report.pageSpeed.shouldBeEmpty()
            report.screenChanges shouldBe listOf(ScreenChangeRow("/orders", testers = 2, changes = 3, settledMs = 600))
        }

    @Test
    fun `a tester whose only failure is a check of the site is marked as such`() =
        runTest {
            evidence.create(run())
            evidence.step(
                step(
                    "content",
                    "a01",
                    StepStatus.FAILED,
                    kind = StepKind.RUN,
                    detail = "unhealthy_page: 1 problem(s): / has no title",
                    stepId = "c1",
                ),
            )
            // The check's own note of what it saw: failed too, without a key.
            evidence.step(step("content", "a01", StepStatus.FAILED, kind = StepKind.RUN, detail = "/ has no title", stepId = "c0"))
            evidence.step(step("read", "a02", StepStatus.BLOCKED, detail = "no progress for 120s", stepId = "c2"))

            val rows = useCase.build(RUN_ID).failedAgents

            rows.single { it.agentId == "a01" }.site shouldBe true
            rows.single { it.agentId == "a02" }.site shouldBe false
        }

    @Test
    fun `the words of a failed site check's own note are no failure of the tester`() =
        runTest {
            evidence.create(run())
            val told = "/: console error: Refused to run an inline handler. The action has been blocked."
            val whole = "unhealthy_page: 1 problem(s): $told"
            evidence.step(
                step("pages", "a01", StepStatus.FAILED, StepKind.RUN, told, "site_health: problems found", "h1", correlation = "cor_h"),
            )
            evidence.step(step("pages", "a01", StepStatus.FAILED, StepKind.RUN, whole, "run site_health", "h2", correlation = "cor_h"))

            useCase
                .build(RUN_ID)
                .failedAgents
                .single()
                .site shouldBe true
        }

    @Test
    fun `a forbidden action the target refused counts as passed and is no failed agent`() =
        runTest {
            evidence.create(run())
            evidence.step(step("forbidden", "a12", StepStatus.BLOCKED, detail = "permission_denied: no approve button", stepId = "f1"))
            evidence.step(step("forbidden", "a13", StepStatus.BLOCKED, detail = "no progress for 120s", stepId = "f2"))

            val model = useCase.build(RUN_ID)

            model.summary.stepsPassed shouldBe 1
            model.summary.stepsFailed shouldBe 1
            model.failedAgents shouldContainExactly listOf(FailedAgentRow("a13", "a13", "forbidden", "blocked"))
        }

    @Test
    fun `a lost race counts as passed, is no failed agent and its rows say so`() =
        runTest {
            evidence.create(run())
            val loser = CorrelationId("cor_race_a03")
            listOf(
                step("race", "a02", StepStatus.PASSED, detail = "Approved; request: POST /tickets/t2/approve -> 303", stepId = "w1"),
                step(
                    "race",
                    "a03",
                    StepStatus.PASSED,
                    detail = "Clicked [4]",
                    action = "click [4]",
                    stepId = "l1",
                ).copy(correlationId = loser),
                step(
                    "race",
                    "a03",
                    StepStatus.FAILED,
                    detail = "Problem reported | outcome: FAILED problem_reported: Bu müraciət artıq qərarlaşdırılıb",
                    action = "report_problem",
                    stepId = "l2",
                ).copy(correlationId = loser),
                step(
                    "race",
                    "a03",
                    StepStatus.PASSED,
                    detail = "lost_race: POST /tickets/t2/approve -> 409; won by a02; agent: Bu müraciət artıq qərarlaşdırılıb",
                    stepId = "l3",
                ).copy(correlationId = loser),
                step("race", "a04", StepStatus.ERROR, detail = "browser_error: page crashed", stepId = "c1"),
            ).forEach { evidence.step(it) }

            val model = useCase.build(RUN_ID)

            model.summary.stepsPassed shouldBe 4
            model.summary.stepsFailed shouldBe 1
            model.failedAgents shouldContainExactly listOf(FailedAgentRow("a04", "a04", "race", "browser_error"))
            model.steps.map { it.agentId to it.lostRace } shouldContainExactly
                listOf("a02" to false, "a03" to false, "a03" to true, "a03" to true, "a04" to false)
        }

    @Test
    fun `a recorded path outside the run layout gets no link`() =
        runTest {
            val odd = RelativeResolvingStore(store)
            evidence.create(run())
            val good = odd.write(RUN_ID, StepId("stp_1"), "a01", ArtifactType.SCREENSHOT, byteArrayOf(1))
            val climbing = good.copy(artifactId = ArtifactId("art_climb"), relativePath = "$RUN_ID/../../etc/passwd")
            val foreign = good.copy(artifactId = ArtifactId("art_foreign"), relativePath = "run_other/a01/0001-screenshot.png")
            listOf(good, climbing, foreign).forEach { evidence.artifact(it) }

            val links = BuildReportUseCase(evidence, evidence, odd).build(RUN_ID).artifactLinks

            links shouldContainExactly mapOf(good.artifactId.value to "../a01/0001-screenshot.png")
        }

    @Test
    fun `artifact links are relative to the report directory`() =
        runTest {
            seedRun()
            val shot = artifact("stp_announce_a01", "a01")
            val mail = artifact("stp_join_a07", "a07", ArtifactType.MAIL)

            val links = useCase.build(RUN_ID).artifactLinks

            links shouldContainExactly
                mapOf(
                    shot.artifactId.value to "../a01/0001-screenshot.png",
                    mail.artifactId.value to "../a07/0002-mail.json",
                )
        }

    @Test
    fun `links fall back to the store layout when paths cannot be related`() =
        runTest {
            val odd = RelativeResolvingStore(store)
            val record = odd.write(RUN_ID, StepId("stp_1"), "a01", ArtifactType.SCREENSHOT, byteArrayOf(1))
            evidence.create(run())
            evidence.artifact(record)

            val links = BuildReportUseCase(evidence, evidence, odd).build(RUN_ID).artifactLinks

            links shouldContainExactly mapOf(record.artifactId.value to "../a01/0001-screenshot.png")
        }

    @Test
    fun `failed agents are grouped per agent and step with the failure reason and name`() =
        runTest {
            seedRun()
            evidence.step(step("join", "a07", StepStatus.ERROR, StepKind.RUN, detail = "otp_rejected", stepId = "stp_join_a07_2"))
            evidence.step(step("ticket", "a03", StepStatus.FAILED, StepKind.DO, detail = "Button\n not found", stepId = "stp_ticket_a03"))

            useCase.build(RUN_ID).failedAgents shouldContainExactly
                listOf(
                    FailedAgentRow("a03", "a03", "read_announce", "blocked"),
                    FailedAgentRow("a03", "a03", "ticket", "Button not found"),
                    FailedAgentRow("a07", "Vəli Həsənov", "join", "mail_timeout, otp_rejected"),
                )
        }

    @Test
    fun `failed agents are listed by agent number, also past a99 and a999`() =
        runTest {
            evidence.create(run())
            listOf("a1000", "a100", "a99", "a09").forEach { agent ->
                evidence.step(step("join", agent, StepStatus.FAILED, StepKind.RUN, detail = "mail_timeout", stepId = "stp_$agent"))
            }

            useCase.build(RUN_ID).failedAgents.map { it.agentId } shouldContainExactly listOf("a09", "a99", "a100", "a1000")
        }

    @Test
    fun `a failure without key or detail is explained by its status`() =
        runTest {
            evidence.create(run())
            evidence.step(step("announce", "a01", StepStatus.ERROR, detail = null))

            useCase
                .build(RUN_ID)
                .failedAgents
                .single()
                .reason shouldBe "error"
        }

    @Test
    fun `a finding made from a failed step points at that step's screenshot, one with its own evidence keeps it`() =
        runTest {
            seedRun()
            evidence.step(
                step(
                    "mobile",
                    "a01",
                    StepStatus.FAILED,
                    StepKind.RUN,
                    detail = "unhealthy_page: / is 12 px wider",
                    stepId = "stp_mobile_a01",
                ),
            )
            val shot = artifact("stp_mobile_a01", "a01")
            evidence.finding(finding("fnd_2", "mobile", "a01", FindingClass.DELIVERY_UI))
            evidence.finding(finding("fnd_3", "mobile", "a01", FindingClass.DELIVERY_UI, artifacts = listOf("art_own")))

            val findings = useCase.build(RUN_ID).findings.associateBy { it.findingId.value }

            findings.getValue("fnd_2").artifactIds shouldContainExactly listOf(shot.artifactId)
            findings.getValue("fnd_3").artifactIds.map { it.value } shouldContainExactly listOf("art_own")
            findings.getValue("fnd_1").artifactIds.shouldBeEmpty()
        }

    @Test
    fun `latency findings and assertions are taken from the evidence store`() =
        runTest {
            seedRun()

            val model = useCase.build(RUN_ID)

            model.latency.single().let {
                it.event shouldBe "announcement_created #42"
                it.received shouldBe 1
                it.missing shouldContainExactly listOf("a03")
                it.avgMs shouldBe 700
            }
            model.findings shouldContainExactly evidence.findingList
            model.assertions shouldContainExactly evidence.assertionList
            model.usage shouldContainExactly evidence.usageList
            model.run shouldBe run()
        }

    @Test
    fun `a run outside a repeat group has no stability table`() =
        runTest {
            seedRun()

            useCase.build(RUN_ID).stability.shouldBeNull()
        }

    @Test
    fun `a run of a repeat group gets stability across all runs of the group`() =
        runTest {
            val ids = (1..3).map { RunId("run_r$it") }
            // Created out of order: the report must follow repeat order.
            listOf(2, 0, 1).forEach { i -> evidence.create(run(runId = ids[i], repeatGroup = "grp", repeatIndex = i + 1)) }
            evidence.create(run(runId = RunId("run_elsewhere"), repeatGroup = "other", repeatIndex = 1))
            ids.forEachIndexed { i, id ->
                evidence.step(step("announce", "a01", runId = id, stepId = "a_$i"))
                val status = if (i == 1) StepStatus.FAILED else StepStatus.PASSED
                evidence.step(step("read_announce", "a02", status, runId = id, stepId = "r_$i"))
            }
            evidence.step(step("join", "a09", runId = ids[2], stepId = "j_2"))

            val stability = useCase.build(ids[1]).stability.shouldNotBeNull()

            stability shouldContainExactly
                listOf(
                    StabilityRow("announce", 3, 3),
                    // A failed action without a key the site owns is on the tester; a missing step was not checked.
                    StabilityRow("read_announce", 3, 2, siteFailures = 0, agentFailures = 1),
                    StabilityRow("join", 3, 1, siteFailures = 0),
                )
        }

    @Test
    fun `an open run is measured up to its last recorded step`() =
        runTest {
            evidence.create(run(endedAt = null))
            evidence.step(step("announce", "a01", startOffsetMs = 1_000, durationMs = 2_000, stepId = "s1"))
            evidence.step(step("read_announce", "a02", startOffsetMs = 10_000, durationMs = 5_000, stepId = "s2"))

            useCase.build(RUN_ID).summary.durationMs shouldBe 15_000
        }

    @Test
    fun `an empty run has zero duration no cost and empty tables`() =
        runTest {
            evidence.create(run(endedAt = null))

            val model = useCase.build(RUN_ID)

            model.summary.durationMs shouldBe 0
            model.summary.costUsd.shouldBeNull()
            model.summary.agents shouldBe 0
            model.steps shouldBe emptyList()
            model.latency shouldBe emptyList()
            model.failedAgents shouldBe emptyList()
            model.artifactLinks shouldBe emptyMap()
        }

    @Test
    fun `cost is unknown when no usage record reports one`() =
        runTest {
            evidence.create(run())
            evidence.usage(usage("a01", 10, 5, cost = null))

            useCase
                .build(RUN_ID)
                .summary.costUsd
                .shouldBeNull()
        }

    @Test
    fun `evidence of other runs stays out of the report`() =
        runTest {
            seedRun()
            val other = RunId("run_other")
            evidence.create(run(runId = other, startedAt = START.plusSeconds(1)))
            evidence.step(step("announce", "a09", StepStatus.FAILED, detail = "login_failed", runId = other, stepId = "o1"))
            evidence.usage(usage("a09", 5, 5, 1.0, runId = other))

            val model = useCase.build(RUN_ID)

            model.steps.none { it.agentId == "a09" } shouldBe true
            model.summary.costUsd shouldBe 0.03
        }

    @Test
    fun `an unknown run is rejected`() =
        runTest {
            val error = shouldThrow<RunNotFoundException> { useCase.build(RunId("run_missing")) }

            error.runId shouldBe RunId("run_missing")
        }

    /** A store whose artifact paths are relative while its run directory is absolute, so they cannot be related. */
    private class RelativeResolvingStore(
        private val delegate: ArtifactStore,
    ) : ArtifactStore by delegate {
        override fun resolve(record: ArtifactRecord): Path = Path.of(record.relativePath)

        override fun runDirectory(runId: RunId): Path = Path.of("/elsewhere", runId.value)
    }
}
