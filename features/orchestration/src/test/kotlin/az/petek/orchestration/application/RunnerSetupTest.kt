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
import az.petek.agent.domain.SharedRunState
import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.OnFail
import az.petek.campaign.domain.StepAction
import az.petek.core.ids.AgentId
import az.petek.evidence.domain.RunResult
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepStatus
import az.petek.evidence.domain.UNCOVERED_ACTION
import az.petek.evidence.domain.Verdict
import az.petek.identity.domain.IdentityStatus
import az.petek.oracle.domain.TestCompany
import az.petek.orchestration.domain.AgentState
import az.petek.orchestration.domain.RunOptions
import az.petek.orchestration.domain.RunOutcome
import az.petek.orchestration.testing.RunnerFixture
import az.petek.orchestration.testing.VirtualClock
import az.petek.orchestration.testing.admin
import az.petek.orchestration.testing.campaign
import az.petek.orchestration.testing.employees
import az.petek.orchestration.testing.everyoneButAdmin
import az.petek.orchestration.testing.setupStep
import az.petek.orchestration.testing.step
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

class RunnerSetupTest {
    private fun TestScope.fixture() = RunnerFixture(VirtualClock(testScheduler))

    private val mailTimeout = ActionOutcome(ActionStatus.FAILED, "no e-mail within 60s", failureReason = FailureReason.MAIL_TIMEOUT)

    private val ok = ActionOutcome(ActionStatus.SUCCEEDED, "ok")

    private fun setup() =
        listOf(
            setupStep("owner_signup", admin(), StepAction.Do("sign up")),
            setupStep("join", everyoneButAdmin()),
        )

    @Test
    fun `an actor that fails setup is marked failed and skipped in every later step`() =
        runTest {
            val f = fixture()
            f.agents.script = { call, _ ->
                if (call.scenarioStep == "join" &&
                    call.agentId == AgentId("a03")
                ) {
                    mailTimeout
                } else {
                    ActionOutcome(ActionStatus.SUCCEEDED, "ok")
                }
            }
            val campaign =
                campaign(
                    setup = setup(),
                    steps = listOf(step("work", everyoneButAdmin()), step("more", employees())),
                )

            val summary = f.runner().run(campaign)

            f.agents.callsFor("work").map { it.agentId.value } shouldNotContain "a03"
            f.agents
                .callsFor("work")
                .map { it.agentId.value }
                .sorted() shouldBe listOf("a02", "a04", "a05", "a06", "a07")
            val skipped = f.steps("work", StepKind.SYSTEM).single()
            skipped.agentId shouldBe AgentId("a03")
            skipped.status shouldBe StepStatus.SKIPPED
            skipped.detail shouldBe "agent failed earlier (mail_timeout)"
            f.steps("more", StepKind.SYSTEM).shouldBeEmpty()
            val stored = f.identities.findByRun(summary.runId).associateBy { it.agentId.value }
            stored.getValue("a03").status shouldBe IdentityStatus.FAILED
            f.identities.statusReasons[summary.runId to AgentId("a03")] shouldBe "mail_timeout"
            stored.filterKeys { it != "a03" }.values.all { it.status == IdentityStatus.ACTIVE } shouldBe true
            f.step("join", StepKind.RUN, "a03").detail shouldBe "mail_timeout: no e-mail within 60s"
            summary.outcome shouldBe RunOutcome.FAILED
            summary.failedAgents shouldBe 1
            f.monitor.statuses
                .last { it.agentId == AgentId("a03") }
                .state shouldBe AgentState.FAILED
        }

    @Test
    fun `a check of the pages that could not be finished takes no tester out, and one that told nothing is no pass`() =
        runTest {
            val f = fixture()
            f.agents.script = { call, _ ->
                when (call.scenarioStep) {
                    "look" -> ActionOutcome(ActionStatus.ERROR, "Timeout 15000ms", failureReason = FailureReason.BROWSER_ERROR)
                    "form" -> ActionOutcome(ActionStatus.SUCCEEDED, "could not judge the form: it was not shown", judged = false)
                    else -> ActionOutcome(ActionStatus.SUCCEEDED, "ok")
                }
            }
            // The checks of the step change nothing: a look is a look.
            val look =
                setupStep("look", everyoneButAdmin(), StepAction.Run("site_health"))
                    .copy(assertions = listOf(AssertionSpec.Oracle("/test/x", null, null, null)))
            val form = step("form", employees(), StepAction.Run("form_trials"))

            f.runner().run(campaign(setup = listOf(look) + setup(), steps = listOf(form, step("work", everyoneButAdmin()))))

            f.agents.callsFor("work").size shouldBe f.agents.callsFor("look").size
            f.steps("form", StepKind.RUN).map { it.status }.distinct() shouldBe listOf(StepStatus.SKIPPED)
        }

    @Test
    fun `a step led to a page closed to testers fails nothing, and its checks do not look at the page of the step before`() =
        runTest {
            val f = fixture()
            val closed =
                ActionOutcome(
                    ActionStatus.SUCCEEDED,
                    "could not judge goto: closed",
                    failureReason = FailureReason.BROWSER_ERROR,
                    judged = false,
                )
            f.agents.script = { call, _ -> if (call.scenarioStep == "closed") closed else ActionOutcome(ActionStatus.SUCCEEDED, "ok") }
            val step =
                step("closed", employees(), StepAction.Run("goto"), emits = "thing_made")
                    .copy(assertions = listOf(AssertionSpec.Oracle("/test/x", null, null, null)))

            f.runner().run(campaign(setup = setup(), steps = listOf(step)))

            f.evidence.eventList.shouldBeEmpty()
            f.steps("closed", StepKind.RUN).map { it.status }.distinct() shouldBe listOf(StepStatus.SKIPPED)
            f.evidence.assertionList
                .filter { it.scenarioStep == "closed" }
                .map { it.verdict }
                .distinct() shouldBe listOf(Verdict.SKIPPED)
        }

    private val lostSignIn = ActionOutcome(ActionStatus.FAILED, "The login page shows no form", failureReason = FailureReason.LOGIN_FAILED)

    @Test
    fun `a tester lost at the sign-in gets one more try at it, and one that gets in then is not held against the site`() =
        runTest {
            val f = fixture()
            var tries = 0
            f.agents.script = { call, _ ->
                if (call.scenarioStep == "join" && call.agentId == AgentId("a03") && ++tries == 1) lostSignIn else ok
            }
            val join = setupStep("join", everyoneButAdmin(), StepAction.Run("register_and_login"))

            val summary = f.runner().run(campaign(setup = listOf(join), steps = listOf(step("work", everyoneButAdmin()))))

            // Its account is there already: the second try signs in, it does not sign up again.
            f.agents
                .callsFor("join")
                .filter { it.agentId == AgentId("a03") }
                .map { it.action } shouldBe
                listOf(StepAction.Run("register_and_login"), StepAction.Run("login"))
            f.agents.callsFor("work").map { it.agentId.value } shouldContain "a03"
            f.steps("join", StepKind.RUN).filter { it.agentId == AgentId("a03") }.let { (first, second) ->
                first.status shouldBe StepStatus.SKIPPED
                first.detail!! shouldContain "login_failed: The login page shows no form"
                second.status shouldBe StepStatus.PASSED
                second.correlationId shouldBe first.correlationId
            }
            summary.outcome shouldBe RunOutcome.PASSED
        }

    @Test
    fun `a sign-in that fails twice takes the tester out, and no other failure is tried again`() =
        runTest {
            val f = fixture()
            f.agents.script = { call, _ ->
                when (call.agentId) {
                    AgentId("a03") -> lostSignIn
                    AgentId("a04") -> mailTimeout
                    else -> ok
                }
            }
            val login = setupStep("login", everyoneButAdmin(), StepAction.Run("login"))

            val summary = f.runner().run(campaign(setup = listOf(login), steps = listOf(step("work", everyoneButAdmin()))))

            f.agents.callsFor("login").count { it.agentId == AgentId("a03") } shouldBe 2
            f.agents.callsFor("login").count { it.agentId == AgentId("a04") } shouldBe 1
            f.agents.callsFor("work").map { it.agentId.value } shouldNotContain "a03"
            f.identities.statusReasons[summary.runId to AgentId("a03")] shouldBe "login_failed"
            f.steps("login", StepKind.RUN).filter { it.agentId == AgentId("a03") }.map { it.status } shouldBe
                listOf(StepStatus.SKIPPED, StepStatus.FAILED)
            summary.stepsFailed shouldBe 2
        }

    @Test
    fun `the owner's second try at the sign-in comes before the run is given up`() =
        runTest {
            val f = fixture()
            var tries = 0
            f.agents.script = { call, _ -> if (call.scenarioStep == "login" && ++tries == 1) lostSignIn else ok }
            val login = setupStep("login", admin(), StepAction.Run("login"))

            f.runner().run(campaign(setup = listOf(login), steps = listOf(step("work", admin())))).outcome shouldBe RunOutcome.PASSED
        }

    @Test
    fun `a sign-in the scenario expects to be refused is never tried again`() =
        runTest {
            val f = fixture()
            f.agents.script = { _, _ -> lostSignIn }
            val refused = setupStep("refused", employees("IT"), StepAction.Run("login", mapOf("expect" to "refused")))

            f.runner().run(campaign(setup = listOf(refused)))

            f.agents
                .callsFor("refused")
                .groupBy { it.agentId }
                .values
                .map { it.size }
                .distinct() shouldBe listOf(1)
        }

    @Test
    fun `an agent whose own words are 'could not judge' did its work, only a check's flag says otherwise`() =
        runTest {
            val f = fixture()
            f.agents.script = { _, _ -> ActionOutcome(ActionStatus.SUCCEEDED, "could not judge the colours, but the note was sent") }

            f.runner().run(campaign(steps = listOf(step("note", admin()))))

            f.steps("note").single().status shouldBe StepStatus.PASSED
        }

    @Test
    fun `a failed assertion in setup also fails the actor`() =
        runTest {
            val f = fixture()
            f.verify.oracleVerdict = { _, input -> if (input.agentId == AgentId("a04")) Verdict.FAILED else Verdict.PASSED }
            val join =
                setupStep(
                    "join",
                    everyoneButAdmin(),
                ).copy(assertions = listOf(AssertionSpec.Oracle("/test/users/{self.email}", null, null, null)))

            val summary = f.runner().run(campaign(setup = listOf(join), steps = listOf(step("work", employees()))))

            f.agents.callsFor("work").map { it.agentId.value } shouldNotContain "a04"
            f.identities.statusReasons[summary.runId to AgentId("a04")] shouldBe "assertion_failed"
        }

    @Test
    fun `the run is aborted when the admin fails a setup step`() =
        runTest {
            val f = fixture()
            f.agents.script = { call, _ ->
                if (call.agentId == AgentId("a01")) {
                    ActionOutcome(ActionStatus.FAILED, "registration rejected", failureReason = FailureReason.REGISTRATION_FAILED)
                } else {
                    ActionOutcome(ActionStatus.SUCCEEDED, "ok")
                }
            }

            val summary = f.runner().run(campaign(setup = setup(), steps = listOf(step("work", everyoneButAdmin()))))

            summary.outcome shouldBe RunOutcome.ABORTED
            f.agents.calls
                .map { it.scenarioStep }
                .distinct() shouldContainExactly listOf("owner_signup")
            val abort = f.system("abort").single()
            abort.detail!! shouldContain "the admin failed setup step 'owner_signup' (registration_failed)"
            abort.detail!! shouldContain "steps not run: join, work"
            f.evidence.runList
                .single()
                .result shouldBe RunResult.ABORTED
            f.browser.stops.get() shouldBe 1
            f.finalizer.calls.size shouldBe 1
            f.monitor.events.last() shouldBe "runFinished ABORTED"
        }

    @Test
    fun `the run is aborted when the admin has no browser session`() =
        runTest {
            val f = fixture()
            f.browser.failOpenFor = setOf("a01")

            val summary = f.runner().run(campaign(setup = setup(), steps = listOf(step("work", everyoneButAdmin()))))

            summary.outcome shouldBe RunOutcome.ABORTED
            f.agents.calls.shouldBeEmpty()
            f.system("open_session").single().detail!! shouldContain "browser_error"
            f.browser.sessions.values
                .all { it.closed } shouldBe true
        }

    @Test
    fun `a tester whose browser session cannot be opened is excluded but the others continue`() =
        runTest {
            val f = fixture()
            f.browser.failOpenFor = setOf("a05")

            val summary = f.runner().run(campaign(setup = setup(), steps = listOf(step("work", employees()))))

            summary.outcome shouldBe RunOutcome.FAILED
            summary.failedAgents shouldBe 1
            f.agents.callsFor("work").map { it.agentId.value } shouldBe listOf("a04", "a06", "a07")
            f.identities.statusReasons[summary.runId to AgentId("a05")] shouldBe "browser_error"
            f.steps("join", StepKind.SYSTEM).single().agentId shouldBe AgentId("a05")
        }

    @Test
    fun `only sign-up and login steps activate identities`() =
        runTest {
            val f = fixture()
            val campaign =
                campaign(
                    setup =
                        listOf(
                            setupStep("seed", admin(), StepAction.Run("seed_company")),
                            setupStep("prepare", employees(), StepAction.Run("read_email_code")),
                            setupStep("login", employees("IT"), StepAction.Run("login")),
                            setupStep("suspended", employees("HR"), StepAction.Run("login", mapOf("expect" to "refused"))),
                        ),
                )

            val summary = f.runner().run(campaign)

            val statuses = f.identities.findByRun(summary.runId).associate { it.agentId.value to it.status }
            statuses shouldBe
                mapOf(
                    "a01" to IdentityStatus.PLANNED,
                    "a02" to IdentityStatus.PLANNED,
                    "a03" to IdentityStatus.PLANNED,
                    "a04" to IdentityStatus.ACTIVE,
                    "a05" to IdentityStatus.PLANNED,
                    "a06" to IdentityStatus.ACTIVE,
                    "a07" to IdentityStatus.PLANNED,
                )
        }

    @Test
    fun `on_fail abort on a step stops the run after that step`() =
        runTest {
            val f = fixture()
            f.agents.script = { call, _ ->
                if (call.scenarioStep == "announce") mailTimeout else ActionOutcome(ActionStatus.SUCCEEDED, "ok")
            }
            val campaign =
                campaign(
                    steps =
                        listOf(
                            step("announce", admin(), onFail = OnFail.ABORT),
                            step("read", employees()),
                        ),
                )

            val summary = f.runner().run(campaign)

            summary.outcome shouldBe RunOutcome.ABORTED
            f.agents.callsFor("read").shouldBeEmpty()
            f.system("abort").single().detail!! shouldContain "step 'announce' failed and on_fail is abort"
        }

    @Test
    fun `on_fail abort at campaign level applies to every step`() =
        runTest {
            val f = fixture()
            f.verify.oracleVerdict = { _, _ -> Verdict.FAILED }
            val campaign =
                campaign(
                    onFail = OnFail.ABORT,
                    steps =
                        listOf(
                            step("announce", admin(), assertions = listOf(AssertionSpec.Oracle("/test/x", null, null, null))),
                            step("read", employees()),
                        ),
                )

            val summary = f.runner().run(campaign)

            summary.outcome shouldBe RunOutcome.ABORTED
            summary.assertionsFailed shouldBe 1
            f.agents.callsFor("read").shouldBeEmpty()
        }

    @Test
    fun `a step can override a campaign-level abort with continue`() =
        runTest {
            val f = fixture()
            f.agents.script = { call, _ ->
                if (call.scenarioStep == "announce") mailTimeout else ActionOutcome(ActionStatus.SUCCEEDED, "ok")
            }
            val campaign =
                campaign(
                    onFail = OnFail.ABORT,
                    steps = listOf(step("announce", admin(), onFail = OnFail.CONTINUE), step("read", employees())),
                )

            val summary = f.runner().run(campaign)

            summary.outcome shouldBe RunOutcome.FAILED
            f.agents.callsFor("read").size shouldBe 4
        }

    @Test
    fun `a step whose expression matches nobody is done by nobody, which fails the run without blaming anyone`() =
        runTest {
            val f = fixture()

            val summary = f.runner().run(campaign(steps = listOf(step("finance", employees("Maliyyə")))))

            val (skipped, uncovered) = f.steps("finance")
            skipped.kind shouldBe StepKind.SYSTEM
            skipped.agentId shouldBe null
            skipped.status shouldBe StepStatus.SKIPPED
            uncovered.action shouldBe UNCOVERED_ACTION
            uncovered.agentId shouldBe null
            uncovered.status shouldBe StepStatus.FAILED
            uncovered.detail shouldBe "not_covered: no tester matched '${employees("Maliyyə").raw}' in the run; nobody ran this step"
            summary.outcome shouldBe RunOutcome.FAILED
            summary.stepsFailed shouldBe 1
            summary.failedAgents shouldBe 0
        }

    @Test
    fun `the shared company id is registered as a run resource exactly once`() =
        runTest {
            val f = fixture()
            f.agents.script = { call, runtime ->
                if (call.scenarioStep == "seed") runtime.shared.put(SharedRunState.COMPANY_ID, "c7")
                ActionOutcome(ActionStatus.SUCCEEDED, "ok")
            }
            val campaign =
                campaign(
                    setup = listOf(setupStep("seed", admin(), StepAction.Run("seed_company")), setupStep("join", everyoneButAdmin())),
                    steps = listOf(step("work", employees())),
                )

            val summary = f.runner().run(campaign, RunOptions(keepData = true))

            f.evidence.resourceList.map { it.runId to it.externalId } shouldContainExactly listOf(summary.runId to "c7")
            f.evidence.resourceList
                .single()
                .kind shouldBe "company"
            f.oracle.deleted.shouldBeEmpty()
        }

    @Test
    fun `a company the owner created without sharing its id is found by owner and torn down`() =
        runTest {
            val f = fixture()
            f.agents.script = { call, runtime ->
                if (call.scenarioStep == "owner_signup") {
                    f.oracle.companies["c9"] = TestCompany("c9", "Pətək Test MMC", null, isTest = true)
                    f.oracle.owners[runtime.identity.email] = "c9"
                    ActionOutcome(ActionStatus.SUCCEEDED, "signed up")
                } else {
                    throw IllegalStateException("crash before the company id was shared")
                }
            }

            val summary = f.runner().run(campaign(setup = setup()))

            f.oracle.deleted shouldContainExactly listOf("c9")
            summary.outcome shouldBe RunOutcome.FAILED
        }

    @Test
    fun `a company that is not flagged is_test is never registered for teardown`() =
        runTest {
            val f = fixture()
            f.agents.script = { _, runtime ->
                f.oracle.companies["prod"] = TestCompany("prod", "Real Company", null, isTest = false)
                f.oracle.owners[runtime.identity.email] = "prod"
                ActionOutcome(ActionStatus.SUCCEEDED, "ok")
            }

            f.runner().run(campaign(setup = listOf(setupStep("owner_signup", admin(), StepAction.Do("sign up")))))

            f.evidence.resourceList.shouldBeEmpty()
            f.oracle.deleted.shouldBeEmpty()
        }

    @Test
    fun `a sign-in tried once more is checked after the second try only`() =
        runTest {
            val f = fixture()
            var tries = 0
            var checks = 0
            f.agents.script = { call, _ ->
                if (call.scenarioStep == "login" && call.agentId == AgentId("a03") && ++tries == 1) lostSignIn else ok
            }
            // Signed in, the page shows what the login page of the first try did not.
            f.verify.oracleVerdict = { _, input ->
                if (input.agentId == AgentId("a03") && ++checks == 1 && tries == 1) Verdict.FAILED else Verdict.PASSED
            }
            val login =
                setupStep("login", everyoneButAdmin(), StepAction.Run("login"))
                    .copy(assertions = listOf(AssertionSpec.Oracle("/test/users/{self.email}", null, null, null)))

            val summary = f.runner().run(campaign(setup = listOf(login), steps = listOf(step("work", everyoneButAdmin()))))

            summary.outcome shouldBe RunOutcome.PASSED
            f.evidence.assertionList
                .filter { it.agentId == AgentId("a03") }
                .map { it.verdict } shouldBe listOf(Verdict.SKIPPED, Verdict.PASSED)
        }

    @Test
    fun `a sign-in that is broken for everyone is not tried again by all of them one after another`() =
        runTest {
            val f = fixture()
            f.agents.script = { call, _ ->
                if (call.scenarioStep == "login") {
                    delay(60.seconds)
                    lostSignIn
                } else {
                    ok
                }
            }
            val login = setupStep("login", employees(), StepAction.Run("login"))

            f.runner().run(campaign(setup = listOf(login), managers = 0, employees = 29))

            f.agents.callsFor("login").size shouldBe 29 + 3
            // The others end with the failure of their first try, and say why it stayed at that.
            val ends = f.steps("login", StepKind.RUN).filter { it.status == StepStatus.FAILED }
            ends.map { it.agentId }.distinct().size shouldBe 29
            ends.size shouldBe 29
            ends.count { "not tried once more" in it.detail.orEmpty() } shouldBe 26
            ends.all { it.detail!!.startsWith("login_failed: ") } shouldBe true
            // Nothing recorded of a first try promises a second one that may not come.
            f.evidence.stepList.none { "is tried once more" in it.detail.orEmpty() } shouldBe true
        }

    @Test
    fun `everyone tries again while the second tries get in or fail in different ways`() {
        SignInAgain.isHopeless(listOf("login_failed", "login_failed")) shouldBe false
        SignInAgain.isHopeless(listOf("login_failed", "login_failed", "login_failed")) shouldBe true
        SignInAgain.isHopeless(listOf("login_failed", "timeout", "login_failed")) shouldBe false
        SignInAgain.isHopeless(listOf(null, "login_failed", "login_failed", "login_failed")) shouldBe false
    }
}
