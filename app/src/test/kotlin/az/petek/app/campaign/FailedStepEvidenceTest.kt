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

import az.petek.app.testing.AgentAnswers
import az.petek.app.testing.AgentPrompt
import az.petek.app.testing.CliHarness
import az.petek.app.testing.FakeBrowserEngine
import az.petek.app.testing.scriptedLlm
import az.petek.evidence.domain.ArtifactType
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepStatus
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * AGENTS.md rule 5 as one invariant over every way a tester's step can go wrong: whatever made it fail (the AI
 * reported a problem, the AI gave up, a scripted step hit a missing element, a scripted check timed out), the failed
 * step keeps a screenshot and the page's accessibility tree, and an AI step also keeps the prompt the AI was given.
 * With those three the owner sees why a step failed without running the test again (the testers' 0.6.0 report,
 * P7 and P8). A new way to fail that records less is caught here without a test of its own.
 */
class FailedStepEvidenceTest {
    @TempDir
    lateinit var dir: Path

    private val browser = FakeBrowserEngine { session, _ -> session.failOn = { "#missing" in it } }

    private val llm =
        scriptedLlm { request ->
            val task = AgentPrompt.of(request).task
            when {
                "Pay for the cart" in task -> {
                    AgentAnswers.problem("element_missing", "the cart has no Pay button")
                }

                "Change the plan" in task -> {
                    AgentAnswers.answer("done", "the plan page never opened") {
                        put("summary", "could not change the plan")
                        put("success", false)
                    }
                }

                else -> {
                    AgentAnswers.done("company created")
                }
            }
        }

    @Test
    fun `every failed step of a tester keeps a screenshot and the accessibility tree, and an AI step its prompt`() =
        runBlocking<Unit> {
            val cli = CliHarness(dir, llm = llm, browser = browser)
            cli.write("failing.yaml", CAMPAIGN)

            cli.run("run", "failing.yaml").statusCode shouldBe 1

            cli.evidence { stores ->
                val run = stores.evidence.latest()!!.runId
                val artifacts = stores.evidence.artifacts(run).groupBy({ it.stepId }, { it.type })
                val failed =
                    stores.evidence
                        .steps(run)
                        .filter { it.agentId != null && it.status != StepStatus.PASSED }
                        .groupBy { it.agentId!!.value to it.scenarioStep }

                // Every way to fail took place, so the invariant below is not met by an empty run.
                failed.keys.map { it.second } shouldContainAll FAILING_STEPS

                val missing =
                    failed.flatMap { (key, records) ->
                        val kept = records.flatMap { artifacts[it.stepId].orEmpty() }.toSet()
                        val needed =
                            buildSet {
                                add(ArtifactType.SCREENSHOT)
                                add(ArtifactType.A11Y)
                                if (records.any { it.kind == StepKind.DO }) add(ArtifactType.PROMPT)
                            }
                        (needed - kept).map { "${key.first} ${key.second}: no $it (kept $kept)" }
                    }
                missing.shouldBeEmpty()
            }
        }

    private companion object {
        val FAILING_STEPS =
            listOf("ai-reports-a-problem", "ai-gives-up", "flow-element-missing", "flow-url-never-matches", "flow-text-never-shows")

        val CAMPAIGN =
            """
            campaign:
              name: failing
              testers: 2
              seed: 7
              roles: {admin: 1, manager: 0, employee: 1}
              departments: [IT]
              budget: {max_steps_per_agent: 5, max_minutes: 2}
            target_profile:
              flows:
                missing_button:
                  - goto: /cart
                  - click: "#missing"
                wrong_page:
                  - goto: /cart
                  - expect_url: {regex: "/paid$", timeout_s: 1}
                no_receipt:
                  - goto: /cart
                  - wait_for: {text: "Receipt", timeout_s: 1}
            setup:
              - id: signup
                actor: admin
                do: "Sign up and create the company"
            steps:
              - id: ai-reports-a-problem
                actor: employee[*]
                do: "Pay for the cart"
              - id: ai-gives-up
                actor: employee[*]
                do: "Change the plan"
              - id: flow-element-missing
                actor: employee[*]
                run: missing_button
              - id: flow-url-never-matches
                actor: employee[*]
                run: wrong_page
              - id: flow-text-never-shows
                actor: employee[*]
                run: no_receipt
            """.trimIndent()
    }
}
