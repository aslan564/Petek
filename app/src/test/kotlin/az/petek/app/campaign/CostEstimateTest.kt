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

package az.petek.app.campaign

import az.petek.campaign.domain.Campaign
import az.petek.campaign.infrastructure.YamlCampaignSource
import az.petek.core.ids.AgentId
import az.petek.core.ids.RunId
import az.petek.core.ids.RunTags
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.UsageRecord
import az.petek.identity.domain.AzerbaijaniNameCatalog
import az.petek.identity.domain.DefaultIdentityRegistryGenerator
import az.petek.identity.domain.HmacPasswordDeriver
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

class CostEstimateTest {
    @TempDir
    lateinit var dir: Path

    private val run = RunId("run-1")

    private fun campaign(): Campaign {
        val file =
            dir.resolve("campaign.yaml").also {
                Files.writeString(
                    it,
                    """
                    campaign:
                      name: portal-core
                      testers: 5
                      seed: 42
                      departments: [IT, HR]
                      roles: {admin: 1, manager: 1, employee: 3}
                      registration: {invite: 2, company_code: 2}
                      budget: {max_steps_per_agent: 30, max_minutes: 20, max_cost_usd: 2}
                    setup:
                      - id: owner_signup
                        actor: admin
                        do: "Sign up"
                    steps:
                      - id: read
                        actor: employee[*]
                        do: "Read the announcement"
                    """.trimIndent(),
                )
            }
        return YamlCampaignSource(URI("https://staging.portal.test")).load(file)
    }

    @Test
    fun `every tester a do step selects counts once`() {
        val campaign = campaign()
        val identities =
            DefaultIdentityRegistryGenerator(AzerbaijaniNameCatalog, HmacPasswordDeriver("secret".toByteArray()))
                .generate(IdentitySpecs.of(campaign.settings, "test.portal.example"), RunTags.forPlan(campaign.sourceHash, 42))
                .identities

        CostEstimate.doExecutions(campaign, identities) shouldBe 4
    }

    @Test
    fun `a run's cost is shared over the do steps its testers performed`() {
        val usage = listOf(usage("a01", 0.30), usage("a02", 0.50))
        val doSteps =
            listOf(
                StepKind.DO to ("a01" to "read"),
                StepKind.DO to ("a01" to "read"),
                StepKind.DO to ("a02" to "read"),
                StepKind.WAIT to ("a02" to "wait"),
            )

        val history =
            CostEstimate.fromRun(
                usage,
                doSteps.map { (kind, step) -> CostEstimate.Performed(kind, AgentId(step.first), step.second) },
            )

        history?.costUsd shouldBe (0.80 plusOrMinus 1e-9)
        history?.doSteps shouldBe 2
    }

    @Test
    fun `a run whose provider reported no cost is not history`() {
        CostEstimate.fromRun(listOf(usage("a01", null)), listOf(CostEstimate.Performed(StepKind.DO, AgentId("a01"), "read"))).shouldBeNull()
        CostEstimate.fromRun(emptyList(), emptyList()).shouldBeNull()
    }

    @Test
    fun `the estimate is the do steps times the recent average, beside the cap`() {
        val perStep = CostEstimate.perStep(listOf(CostEstimate.History(0.80, 2), CostEstimate.History(0.40, 2)))

        perStep shouldBe (0.30 plusOrMinus 1e-9)
        CostEstimate.line(5, perStep, cap = 2.0) shouldBe
            "Cost estimate: about 1.50 USD for 5 AI do steps (0.30 USD each, the average of earlier runs); the cap is 2.00 USD."
    }

    @Test
    fun `with no history the line says so instead of guessing`() {
        CostEstimate.perStep(emptyList()).shouldBeNull()
        CostEstimate.line(5, null, cap = null) shouldContain "no estimate: no earlier run reported a cost"
    }

    private fun usage(
        agent: String,
        cost: Double?,
    ) = UsageRecord(run, AgentId(agent), 1_000, 100, 0, cost, 3)
}
