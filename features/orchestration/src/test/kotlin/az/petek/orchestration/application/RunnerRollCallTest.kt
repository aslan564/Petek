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

package az.petek.orchestration.application

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.FailureReason
import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.Campaign
import az.petek.campaign.domain.OnFail
import az.petek.campaign.domain.Pacing
import az.petek.core.model.Role
import az.petek.evidence.domain.ABORT_ACTION
import az.petek.evidence.domain.AbortDetail
import az.petek.evidence.domain.CAPACITY_ACTION
import az.petek.evidence.domain.CapacityDetail
import az.petek.evidence.domain.NOT_REACHED_ACTION
import az.petek.evidence.domain.NotReached
import az.petek.evidence.domain.ROLL_CALL_ACTION
import az.petek.evidence.domain.ROSTER_ACTION
import az.petek.evidence.domain.RosterDetail
import az.petek.evidence.domain.SKIP_ACTION
import az.petek.evidence.domain.SkipDetail
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepStatus
import az.petek.evidence.domain.UNCOVERED_ACTION
import az.petek.evidence.domain.Verdict
import az.petek.orchestration.domain.RunOptions
import az.petek.orchestration.domain.RunOutcome
import az.petek.orchestration.testing.RunnerFixture
import az.petek.orchestration.testing.VirtualClock
import az.petek.orchestration.testing.actors
import az.petek.orchestration.testing.admin
import az.petek.orchestration.testing.campaign
import az.petek.orchestration.testing.employees
import az.petek.orchestration.testing.everyoneButAdmin
import az.petek.orchestration.testing.managers
import az.petek.orchestration.testing.selector
import az.petek.orchestration.testing.setupStep
import az.petek.orchestration.testing.step
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/**
 * Nobody planned is left out of the evidence: the roster at the start, a `not_reached` record for every planned
 * tester × step without a final record of its own at the end (waves included), the abort reason per wave, the machine's
 * capacity next to the run's size, and a step nobody ran counted against the run.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RunnerRollCallTest {
    private fun TestScope.fixture() = RunnerFixture(VirtualClock(testScheduler))

    private val ok = ActionOutcome(ActionStatus.SUCCEEDED, "ok")

    private fun RunnerFixture.rollCall(): List<Triple<String, String, String>> =
        system(NOT_REACHED_ACTION).map { Triple(it.scenarioStep, it.agentId!!.value, it.detail!!) }

    private fun Campaign.inWavesOf(size: Int): Campaign = copy(settings = settings.copy(waveSize = size))

    @Test
    fun `the roster lists every planned tester at the start and a run that went to its end needs no roll call`() =
        runTest {
            val f = fixture()

            val summary = f.runner().run(campaign(managers = 1, employees = 2, steps = listOf(step("work", everyoneButAdmin()))))

            f.system(ROSTER_ACTION).single().let {
                it.agentId shouldBe null
                it.status shouldBe StepStatus.PASSED
                it.detail shouldBe "4 testers: a01, a02, a03, a04"
            }
            f.evidence.stepList
                .first()
                .action shouldBe ROSTER_ACTION
            f.rollCall().shouldBeEmpty()
            // ...and the roll call is closed, so a report can say nobody is missing.
            f.system(ROLL_CALL_ACTION).single().detail shouldBe "done"
            summary.outcome shouldBe RunOutcome.PASSED
        }

    @Test
    fun `testers of a wave the budget cut short or never reached are each accounted for`() =
        runTest {
            val f = fixture()
            f.agents.script = { _, _ ->
                delay(50.seconds)
                ok
            }
            // Six employees in three waves of two (a02 a05 | a03 a06 | a04 a07), two steps of 50 s, a budget of 3 min:
            // the budget runs out during wave 2's `check`, and wave 3 never begins.
            val waved =
                campaign(
                    managers = 0,
                    employees = 6,
                    steps = listOf(step("read", employees()), step("check", employees())),
                    maxMinutes = 3,
                ).inWavesOf(2)

            val summary = f.runner().run(waved)

            summary.outcome shouldBe RunOutcome.ABORTED
            val budget = "time budget of 3 min exceeded"
            f.rollCall() shouldContainExactly
                listOf(
                    Triple("check", "a03", "run_aborted: $budget"),
                    Triple("check", "a06", "run_aborted: $budget"),
                    Triple("read", "a04", "wave_not_started: wave 3 of 3 never began; run aborted: $budget"),
                    Triple("read", "a07", "wave_not_started: wave 3 of 3 never began; run aborted: $budget"),
                    Triple("check", "a04", "wave_not_started: wave 3 of 3 never began; run aborted: $budget"),
                    Triple("check", "a07", "wave_not_started: wave 3 of 3 never began; run aborted: $budget"),
                )
            f.system(NOT_REACHED_ACTION).map { it.status }.toSet() shouldBe setOf(StepStatus.SKIPPED)
            // Wave 2's `check` was cut short; only wave 3's steps never did, although wave 1 ran them all.
            f.system(ABORT_ACTION).single().detail shouldBe
                "run aborted: $budget; steps not run: wave 3: read, check; cut short: wave 2: check"
            // Every planned tester × step has a final record: its own action, or why it had none.
            val accounted =
                f.evidence.stepList
                    .filter { it.agentId != null && (it.kind == StepKind.DO || it.action == NOT_REACHED_ACTION) }
                    .map { it.scenarioStep to it.agentId!!.value }
            accounted.toSet() shouldBe listOf("read", "check").flatMap { s -> (2..7).map { s to "a0$it" } }.toSet()
        }

    @Test
    fun `after an abort the testers of the steps never reached are named, those out since setup with their failure`() =
        runTest {
            val f = fixture()
            f.agents.script = { call, _ ->
                when {
                    call.scenarioStep == "join" && call.agentId.value == "a05" -> {
                        ActionOutcome(ActionStatus.FAILED, "no code", failureReason = FailureReason.REGISTRATION_FAILED)
                    }

                    call.scenarioStep == "announce" -> {
                        ActionOutcome(ActionStatus.FAILED, "the form was refused")
                    }

                    else -> {
                        ok
                    }
                }
            }
            val campaign =
                campaign(
                    setup = listOf(setupStep("join", everyoneButAdmin())),
                    steps = listOf(step("announce", admin(), onFail = OnFail.ABORT), step("read", employees())),
                )

            f.runner().run(campaign)

            val aborted = "run_aborted: step 'announce' failed and on_fail is abort"
            f.rollCall() shouldContainExactly
                listOf(
                    Triple("read", "a04", aborted),
                    Triple("read", "a05", "failed_earlier: registration_failed"),
                    Triple("read", "a06", aborted),
                    Triple("read", "a07", aborted),
                )
            f.system(ABORT_ACTION).single().detail shouldBe
                "run aborted: step 'announce' failed and on_fail is abort; steps not run: read"
        }

    /**
     * The report reads these records with the evidence domain's helpers (its tests write them with the same helpers),
     * so the runner must write what those helpers read: a rename on either side fails one of the two. The tests above
     * pin the stored text itself, which older evidence still has.
     */
    @Test
    fun `the runner writes its roll call records as the evidence domain's helpers read them`() =
        runTest {
            val f = fixture()
            f.agents.script = { call, _ ->
                when {
                    call.scenarioStep == "join" && call.agentId.value == "a05" -> {
                        ActionOutcome(ActionStatus.FAILED, "no code", failureReason = FailureReason.REGISTRATION_FAILED)
                    }

                    call.scenarioStep == "announce" -> {
                        ActionOutcome(ActionStatus.FAILED, "the form was refused")
                    }

                    else -> {
                        ok
                    }
                }
            }
            val campaign =
                campaign(
                    setup = listOf(setupStep("join", everyoneButAdmin())),
                    steps =
                        listOf(
                            step("read", employees()),
                            step("announce", admin(), onFail = OnFail.ABORT),
                            step("approve", managers()),
                        ),
                )

            f.runner().run(campaign, RunOptions(capacityAdvice = 2))

            RosterDetail.agentIds(f.system(ROSTER_ACTION).single().detail) shouldContainExactly (1..7).map { "a0$it" }
            val capacity = f.system(CAPACITY_ACTION).single().detail
            CapacityDetail.isOver(capacity) shouldBe true
            CapacityDetail.numbers(capacity.orEmpty()) shouldBe CapacityDetail.Numbers(live = 7, total = 7, advice = 2)
            // a05 failed to join, so `read` began without it: the report reads that as a tester out since its failure.
            f
                .system(SKIP_ACTION)
                .filter { it.agentId != null }
                .map { Triple(it.scenarioStep, it.agentId!!.value, SkipDetail.failedEarlierReason(it.detail)) } shouldContainExactly
                listOf(Triple("read", "a05", "registration_failed"))
            AbortDetail.reason(f.system(ABORT_ACTION).single().detail) shouldBe "step 'announce' failed and on_fail is abort"
            f.system(NOT_REACHED_ACTION).map { Triple(it.scenarioStep, it.agentId!!.value, NotReached.key(it.detail)) } shouldContainExactly
                listOf("a02", "a03").map { Triple("approve", it, NotReached.RUN_ABORTED) }
            NotReached.why(f.system(NOT_REACHED_ACTION).first().detail) shouldBe "step 'announce' failed and on_fail is abort"
        }

    @Test
    fun `actors still waiting for their turn when the budget ends are accounted for`() =
        runTest {
            val f = fixture()
            f.agents.script = { _, _ ->
                delay(50.seconds)
                ok
            }
            val base = campaign(managers = 0, employees = 5, steps = listOf(step("read", employees())), maxMinutes = 2)
            val paced = base.copy(settings = base.settings.copy(pacing = Pacing(maxParallelActors = 1)))

            f.runner().run(paced)

            // a02 and a03 read in turn; a04 was cut off acting, a05 and a06 never got their turn.
            f.steps("read", StepKind.DO).map { it.agentId!!.value } shouldContainExactly listOf("a02", "a03")
            f.rollCall().map { it.second to it.third } shouldContainExactly
                listOf("a04", "a05", "a06").map { it to "run_aborted: time budget of 2 min exceeded" }
        }

    @Test
    fun `testers the account swap planned are accounted for when the budget ends it`() =
        runTest {
            val f = fixture()
            f.agents.script = { _, _ ->
                delay(50.seconds)
                ok
            }
            // `read` takes 50 s in the first pass; the swap's `read@swap` is cut off by the 1 min budget.
            val campaign = campaign(managers = 0, employees = 2, steps = listOf(step("read", employees())), maxMinutes = 1)

            f.runner().run(campaign, RunOptions(swapAccounts = true))

            f.rollCall() shouldContainExactly
                listOf("a02", "a03").map { Triple("read@swap", it, "run_aborted: time budget of 1 min exceeded") }
        }

    @Test
    fun `the machine's capacity is recorded next to the run's size and changes no verdict`() =
        runTest {
            val within = fixture()
            within.runner().run(
                campaign(managers = 0, employees = 3, steps = listOf(step("read", employees()))),
                RunOptions(capacityAdvice = 4),
            )
            val over = fixture()

            val summary =
                over.runner().run(
                    campaign(managers = 0, employees = 4, steps = listOf(step("read", employees()))).inWavesOf(2),
                    RunOptions(capacityAdvice = 2),
                )

            within.system(CAPACITY_ACTION).single().let {
                it.status shouldBe StepStatus.PASSED
                it.detail shouldBe "within_capacity: 4 testers at once (4 in the run); this machine is advised for up to 4 at once"
            }
            // Waves keep three live at once (the admin and a wave of two): still one more than advised.
            over.system(CAPACITY_ACTION).single().let {
                it.status shouldBe StepStatus.SKIPPED
                it.detail shouldBe
                    "over_capacity: 3 testers at once (5 in the run); this machine is advised for up to 2 at once, so slow " +
                    "pages and late screens may come from this machine, not from the site"
            }
            summary.outcome shouldBe RunOutcome.PASSED
            fixture().apply { runner().run(campaign(steps = listOf(step("read", employees())))) }.system(CAPACITY_ACTION).shouldBeEmpty()
        }

    @Test
    fun `the runner asks its settings for this machine's capacity, and a machine it cannot measure costs only the record`() =
        runTest {
            val read = campaign(managers = 0, employees = 2, steps = listOf(step("read", employees())))

            fun settings(advice: suspend () -> Int?) =
                RunnerSettings(mailDomain = "test.example.test", storageRoot = Path.of("build", "storage"), capacityAdvice = advice)
            val measured = fixture()
            measured.runner(settings = settings { 2 }).run(read)
            val unknown = fixture()

            val summary = unknown.runner(settings = settings { error("no /proc here") }).run(read)

            measured.system(CAPACITY_ACTION).single().detail shouldBe
                "over_capacity: 3 testers at once (3 in the run); this machine is advised for up to 2 at once, so slow " +
                "pages and late screens may come from this machine, not from the site"
            unknown.system(CAPACITY_ACTION).shouldBeEmpty()
            summary.outcome shouldBe RunOutcome.PASSED
        }

    @Test
    fun `a run with more testers at once than this machine's memory carries stops before a browser opens, unless allowed`() =
        runTest {
            val read = campaign(managers = 0, employees = 4, steps = listOf(step("read", employees())))
            val refused = fixture()
            val allowed = fixture()

            val stopped = refused.runner().run(read, RunOptions(capacityAdvice = 2, memoryCapacity = 2))
            val ran = allowed.runner().run(read, RunOptions(capacityAdvice = 2, memoryCapacity = 2, overCapacity = true))

            stopped.outcome shouldBe RunOutcome.ABORTED
            stopped.abort.shouldNotBeNull().machineLimit shouldBe true
            stopped.abort.reason shouldBe AbortDetail.reason(refused.system(ABORT_ACTION).single().detail)
            ran.abort shouldBe null
            refused.browser.opened.shouldBeEmpty()
            AbortDetail.reason(refused.system(ABORT_ACTION).single().detail) shouldBe
                "5 testers would be live at once, more than this machine's memory is advised to carry (2, petek capacity): " +
                "too many browsers run out of memory and can take the site's server down with them. Set campaign.wave_size " +
                "(waves of fewer testers), run fewer testers (--testers), or allow it with --over-capacity " +
                "(PETEK_OVER_CAPACITY=true)"
            ran.outcome shouldBe RunOutcome.PASSED
            allowed.browser.opened.size shouldBe 5
        }

    @Test
    fun `the memory guard asks the runner's settings, and a machine it cannot measure is never stopped`() =
        runTest {
            val read = campaign(managers = 0, employees = 2, steps = listOf(step("read", employees())))

            fun settings(memory: suspend () -> Int?) =
                RunnerSettings(mailDomain = "test.example.test", storageRoot = Path.of("build", "storage"), memoryCapacity = memory)

            fixture().runner(settings = settings { 2 }).run(read).outcome shouldBe RunOutcome.ABORTED
            fixture().runner(settings = settings { 3 }).run(read).outcome shouldBe RunOutcome.PASSED
            fixture().runner(settings = settings { error("no /proc here") }).run(read).outcome shouldBe RunOutcome.PASSED
        }

    @Test
    fun `a step no wave has a tester for is done by nobody, so the run cannot pass`() =
        runTest {
            val f = fixture()
            // Two managers dealt one to each wave: 'the second manager' is nobody in every wave.
            val secondManager = actors(selector(Role.MANAGER, nth = 2))
            val waved =
                campaign(
                    managers = 2,
                    employees = 2,
                    steps =
                        listOf(
                            step("read", employees()),
                            step("approve", secondManager, assertions = listOf(AssertionSpec.Count("#approved", 1))),
                        ),
                ).inWavesOf(2)

            val summary = f.runner().run(waved)

            val uncovered = f.system(UNCOVERED_ACTION).single()
            uncovered.agentId shouldBe null
            uncovered.scenarioStep shouldBe "approve"
            uncovered.status shouldBe StepStatus.FAILED
            uncovered.detail shouldBe
                "not_covered: no tester matched '${secondManager.raw}' in any wave it ran in (1 of 2); nobody ran this step"
            f.evidence.assertionList
                .filter { it.scenarioStep == "approve" }
                .map { it.verdict to it.stepId } shouldContainExactly listOf(Verdict.SKIPPED to uncovered.stepId)
            f.steps("read", StepKind.DO).map { it.status }.toSet() shouldBe setOf(StepStatus.PASSED)
            summary.outcome shouldBe RunOutcome.FAILED
            summary.stepsFailed shouldBe 1
            summary.failedAgents shouldBe 0
        }

    @Test
    fun `a step only a wave the run never began has a tester for is left to the roll call, not called done by nobody`() =
        runTest {
            val f = fixture()
            f.agents.script = { _, _ ->
                delay(50.seconds)
                ok
            }
            // Three managers dealt one to each wave (a02 IT | a03 HR | a04 Sales); `read` takes 50 s, the budget 1 min:
            // it runs out during wave 2's `read`, so wave 3, the only one with the Sales manager, never begins.
            val waved =
                campaign(
                    managers = 3,
                    employees = 0,
                    departments = listOf("IT", "HR", "Sales"),
                    steps =
                        listOf(
                            step("read", managers()),
                            step("approve", managers("Sales"), assertions = listOf(AssertionSpec.Count("#approved", 1))),
                            step("audit", managers("Finance"), assertions = listOf(AssertionSpec.Count("#audited", 1))),
                        ),
                    maxMinutes = 1,
                ).inWavesOf(1)

            val summary = f.runner().run(waved)

            summary.outcome shouldBe RunOutcome.ABORTED
            val budget = "time budget of 1 min exceeded"
            f.system(ABORT_ACTION).single().detail shouldBe
                "run aborted: $budget; steps not run: wave 3: read, approve; cut short: wave 2: read"
            // Wave 1 began `approve` with nobody, but wave 3 would have given it to a04: the abort, not the scenario, cut it.
            f.rollCall() shouldContainExactly
                listOf(
                    Triple("read", "a03", "run_aborted: $budget"),
                    Triple("read", "a04", "wave_not_started: wave 3 of 3 never began; run aborted: $budget"),
                    Triple("approve", "a04", "wave_not_started: wave 3 of 3 never began; run aborted: $budget"),
                )
            // `audit` matches nobody in any wave, began or not: still a step nobody ran, its check not evaluated. `approve`'s
            // check is not written off as "nobody ran the step": the abort, not a missing tester, kept it from running.
            f.system(UNCOVERED_ACTION).map { it.scenarioStep } shouldContainExactly listOf("audit")
            f.evidence.assertionList.map { it.scenarioStep to it.verdict } shouldContainExactly listOf("audit" to Verdict.SKIPPED)
        }

    @Test
    fun `a step nobody ran says which of its testers were out after failing earlier`() =
        runTest {
            val f = fixture()
            f.agents.script = { call, _ ->
                if (call.scenarioStep == "join" && call.agentId.value == "a02") {
                    ActionOutcome(ActionStatus.FAILED, "no code", failureReason = FailureReason.REGISTRATION_FAILED)
                } else {
                    ok
                }
            }
            val campaign =
                campaign(managers = 1, setup = listOf(setupStep("join", everyoneButAdmin())), steps = listOf(step("approve", managers())))

            f.runner().run(campaign)

            f.system(UNCOVERED_ACTION).single().detail shouldBe
                "not_covered: no tester matched '${managers().raw}' in the run; nobody ran this step; its testers were out after " +
                "failing earlier: a02 (registration_failed)"
            // Its own skip says why it sat the step out, so the roll call has nothing to add.
            f.rollCall().shouldBeEmpty()
        }

    @Test
    fun `a step whose n-th tester is gone because an earlier one failed names that failure`() =
        runTest {
            val f = fixture()
            // IT employees a02 and a04: a02 fails to join, so a04 is the only IT employee left and nobody is the second.
            f.agents.script = { call, _ ->
                if (call.scenarioStep == "join" && call.agentId.value == "a02") {
                    ActionOutcome(ActionStatus.FAILED, "no code", failureReason = FailureReason.MAIL_TIMEOUT)
                } else {
                    ok
                }
            }
            val secondInIt = employees("IT", nth = 2)
            val campaign =
                campaign(
                    managers = 0,
                    employees = 4,
                    setup = listOf(setupStep("join", employees())),
                    steps = listOf(step("approve", secondInIt)),
                )

            f.runner().run(campaign)

            f.system(UNCOVERED_ACTION).single().detail shouldBe
                "not_covered: no tester matched '${secondInIt.raw}' in the run; nobody ran this step; its testers were out after " +
                "failing earlier: a02 (mail_timeout)"
        }

    @Test
    fun `a tester that fails after a step began without it is not called missing from that step`() =
        runTest {
            val f = fixture()
            // a02 fails to join, so `pick` (the second employee) goes to a04; a03 fails only in `confirm`, after `pick`.
            f.agents.script = { call, _ ->
                when {
                    call.scenarioStep == "join" && call.agentId.value == "a02" -> {
                        ActionOutcome(ActionStatus.FAILED, "no code", failureReason = FailureReason.REGISTRATION_FAILED)
                    }

                    call.scenarioStep == "confirm" && call.agentId.value == "a03" -> {
                        ActionOutcome(ActionStatus.FAILED, "wrong password", failureReason = FailureReason.LOGIN_FAILED)
                    }

                    else -> {
                        ok
                    }
                }
            }
            val campaign =
                campaign(
                    managers = 0,
                    employees = 3,
                    setup =
                        listOf(
                            setupStep("join", employees()),
                            setupStep("pick", employees(nth = 2)),
                            setupStep("confirm", employees()),
                        ),
                    steps = listOf(step("read", employees())),
                )

            f.runner().run(campaign)

            f.agents.callsFor("pick").map { it.agentId.value } shouldContainExactly listOf("a04")
            // Every tester out has its own skip where it was out; nobody is called missing from `pick`.
            f.rollCall().shouldBeEmpty()
        }
}
