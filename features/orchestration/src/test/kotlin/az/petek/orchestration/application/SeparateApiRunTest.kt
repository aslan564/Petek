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
import az.petek.browser.domain.NetworkObservation
import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.Campaign
import az.petek.campaign.domain.RequestPattern
import az.petek.campaign.domain.StepAction
import az.petek.evidence.domain.OTHER_ORIGINS_ACTION
import az.petek.evidence.domain.OtherOriginsDetail
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepStatus
import az.petek.evidence.domain.Verdict
import az.petek.orchestration.domain.RunOutcome
import az.petek.orchestration.testing.RunnerFixture
import az.petek.orchestration.testing.VirtualClock
import az.petek.orchestration.testing.campaign
import az.petek.orchestration.testing.employees
import az.petek.orchestration.testing.managers
import az.petek.orchestration.testing.step
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.net.URI

/** Runs against a site whose API is on its own host (a full `api_prefix`), and against one that does not say so. */
@OptIn(ExperimentalCoroutinesApi::class)
class SeparateApiRunTest {
    private val api = "https://api.example.test"

    private fun TestScope.fixture() = RunnerFixture(VirtualClock(testScheduler))

    private fun Campaign.withApi() = copy(target = target.copy(apiPrefix = "$api/v1"))

    private fun looking() = campaign(managers = 0, employees = 2, steps = listOf(step("look", employees())))

    private fun approving(path: String) =
        campaign(
            managers = 0,
            employees = 1,
            steps =
                listOf(
                    step(
                        "forbidden",
                        employees(),
                        StepAction.Do("Try to approve"),
                        assertions = listOf(AssertionSpec.HttpStatus(path, "POST", 403)),
                    ),
                ),
        ).withApi()

    private fun RunnerFixture.sending(
        path: String,
        origin: String?,
    ) {
        agents.script = { call, _ ->
            browser.session(call.agentId.value).mutated("POST", path, 200, origin)
            ActionOutcome(ActionStatus.SUCCEEDED, "ok")
        }
    }

    private fun RunnerFixture.breaches() =
        evidence.stepList.count { it.kind == StepKind.DO && it.detail?.startsWith("forbidden_accepted") == true }

    @Test
    fun `the declared API is watched by every session, but a check of it alone lets the tester's credentials go there`() =
        runTest {
            val f = fixture()

            f.runner().run(looking().withApi())

            f.browser.opened
                .map { it.observedApi }
                .toSet() shouldBe setOf(URI(api))
            f.browser.opened
                .map { it.apiOrigin }
                .toSet() shouldBe setOf(null)
        }

    @Test
    fun `a forbidden write the API on its own host accepts is caught`() =
        runTest {
            val f = fixture()
            f.sending("/v1/tickets/7/approve", api)

            f.runner().run(approving("$api/v1/tickets/7/approve"))

            f.breaches() shouldBe 1
        }

    @Test
    fun `the same path on the site itself is not the API's forbidden write`() =
        runTest {
            val f = fixture()
            f.sending("/v1/tickets/7/approve", null)

            f.runner().run(approving("$api/v1/tickets/7/approve"))

            f.breaches() shouldBe 0
        }

    /** Two managers race to approve on the API, which answers the first with 200 and the second with [second]. */
    private suspend fun TestScope.raceVerdict(second: Int): Verdict {
        val f = fixture()
        val answers = ArrayDeque(listOf(200, second))
        f.agents.script = { call, _ ->
            f.browser.session(call.agentId.value).mutated("POST", "/v1/tickets/7/approve", answers.removeFirst(), api)
            ActionOutcome(ActionStatus.SUCCEEDED, "ok")
        }
        val approve = AssertionSpec.OnlyOneSucceeds(RequestPattern("POST", ".*/approve"))
        f.runner().run(
            campaign(managers = 2, employees = 1, steps = listOf(step("race", managers(), parallel = true, assertions = listOf(approve))))
                .withApi(),
        )
        return f.evidence.assertionList
            .single()
            .verdict
    }

    @Test
    fun `a race on the API is decided by what the API answered`() =
        runTest {
            raceVerdict(second = 409) shouldBe Verdict.PASSED
            raceVerdict(second = 200) shouldBe Verdict.FAILED
        }

    @Test
    fun `addresses the pages call and nobody declared are noted once, without touching the verdict`() =
        runTest {
            val f = fixture()
            f.browser.configure = { it.observation = NetworkObservation(emptySet(), emptyList(), listOf(api, "https://stats.example")) }

            val result = f.runner().run(looking())

            val note = f.system(OTHER_ORIGINS_ACTION).single()
            note.agentId shouldBe null
            note.status shouldBe StepStatus.SKIPPED
            OtherOriginsDetail.origins(note.detail) shouldContainExactly listOf(api, "https://stats.example")
            result.outcome shouldBe RunOutcome.PASSED
        }

    @Test
    fun `a campaign that declares its API gets no note about analytics`() =
        runTest {
            val f = fixture()
            f.browser.configure = { it.observation = NetworkObservation(emptySet(), emptyList(), listOf("https://stats.example")) }

            f.runner().run(looking().withApi())

            f.system(OTHER_ORIGINS_ACTION).shouldBeEmpty()
        }
}
