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

package az.petek.app.cli

import az.petek.core.ids.AgentId
import az.petek.core.ids.CorrelationId
import az.petek.core.ids.FindingId
import az.petek.core.ids.RunId
import az.petek.core.ids.StepId
import az.petek.evidence.domain.ArtifactType
import az.petek.evidence.domain.EvidenceTier
import az.petek.evidence.domain.FindingClass
import az.petek.evidence.domain.FindingRecord
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepRecord
import az.petek.evidence.domain.StepStatus
import az.petek.reporting.domain.BundleEvidence
import az.petek.reporting.domain.FindingBundle
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant

class FindingsTextTest {
    private val run = RunId("run_1")
    private val at = Instant.parse("2026-12-21T10:00:00Z")

    @Test
    fun `a finding names its step, what the agent reported and where its screenshot is`() {
        val bundle =
            FindingBundle(
                finding =
                    FindingRecord(
                        findingId = FindingId("fnd_1"),
                        runId = run,
                        stepId = StepId("stp_9"),
                        scenarioStep = "checkout",
                        agentId = AgentId("a03"),
                        findingClass = FindingClass.AGENT_FAILURE,
                        a = "report_problem element_missing",
                        b = "The pay button is missing on the cart page",
                        c = null,
                        note = "Agent failure: problem_reported.",
                        artifactIds = emptyList(),
                        evidenceTier = EvidenceTier.LLM_JUDGED,
                    ),
                target = "https://portal.example",
                step =
                    StepRecord(
                        stepId = StepId("stp_9"),
                        runId = run,
                        agentId = AgentId("a03"),
                        scenarioStep = "checkout",
                        kind = StepKind.DO,
                        action = "report_problem element_missing",
                        llmReason = null,
                        startedAt = at,
                        endedAt = at,
                        durationMs = 0,
                        status = StepStatus.FAILED,
                        detail = "The pay button is missing on the cart page",
                        correlationId = CorrelationId("cor_9"),
                    ),
                evidence = listOf(BundleEvidence("art_1", ArtifactType.SCREENSHOT, "/e/run_1/a03/0007-screenshot.png", null)),
            )

        FindingsCommand.text(bundle) shouldBe
            listOf(
                "fnd_1 AGENT_FAILURE [LLM_JUDGED] checkout a03: Agent failure: problem_reported.",
                "  step: report_problem element_missing (failed)",
                "  agent: The pay button is missing on the cart page",
                "  screenshot: /e/run_1/a03/0007-screenshot.png",
            )
    }
}
