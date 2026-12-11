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
import az.petek.campaign.domain.StepAction
import az.petek.core.ids.AgentId
import az.petek.evidence.domain.EvidenceQuery
import az.petek.evidence.domain.RunRepository
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.UsageRecord
import az.petek.identity.domain.Identity
import az.petek.orchestration.domain.ActorResolver
import az.petek.orchestration.domain.DefaultActorResolver
import java.util.Locale

/**
 * A rough cost for `petek plan`, before anything runs: the AI `do` steps the run will perform (each `do` step once for
 * every tester it selects) times the average cost of one such step in recent runs whose AI reported a cost. Only the
 * AI's own reported cost counts; with none recorded the line says so rather than guess a price.
 */
object CostEstimate {
    /** How many recent runs the average is taken over. */
    const val RECENT_RUNS = 10

    /** One earlier run: what its AI calls cost and how many `do` steps its testers performed. */
    data class History(
        val costUsd: Double,
        val doSteps: Int,
    )

    /** One recorded step of an earlier run, as much of it as the estimate needs. */
    data class Performed(
        val kind: StepKind,
        val agentId: AgentId?,
        val scenarioStep: String,
    )

    fun doExecutions(
        campaign: Campaign,
        identities: List<Identity>,
        resolver: ActorResolver = DefaultActorResolver(),
    ): Int =
        (campaign.setup + campaign.steps)
            .filter { it.action is StepAction.Do }
            .sumOf { resolver.resolve(it.actors, identities).size }

    /**
     * The history of one run, or null when it cannot inform the estimate: no AI call, a call whose cost the provider
     * did not report (a part of the cost would be missing), or no `do` step. A `do` step records a row per turn, so
     * a tester's step counts once.
     */
    fun fromRun(
        usage: List<UsageRecord>,
        steps: List<Performed>,
    ): History? {
        if (usage.isEmpty() || usage.any { it.costUsd == null }) return null
        val doSteps =
            steps
                .filter { it.kind == StepKind.DO && it.agentId != null }
                .map { it.agentId to it.scenarioStep }
                .distinct()
                .size
        if (doSteps == 0) return null
        return History(usage.sumOf { it.costUsd ?: 0.0 }, doSteps)
    }

    /** The average cost of one `do` step over [history], or null with nothing to average. */
    fun perStep(history: List<History>): Double? {
        val steps = history.sumOf { it.doSteps }
        if (steps == 0) return null
        return history.sumOf { it.costUsd } / steps
    }

    fun line(
        executions: Int,
        perStep: Double?,
        cap: Double?,
    ): String {
        val capText = cap?.let { "; the cap is ${usd(it)} USD" }.orEmpty()
        if (perStep == null) return "Cost estimate: no estimate: no earlier run reported a cost ($executions AI do steps)$capText."
        return "Cost estimate: about ${usd(executions * perStep)} USD for $executions AI do steps " +
            "(${usd(perStep)} USD each, the average of earlier runs)$capText."
    }

    /** The recent runs' history from the evidence store; a run that cannot inform the estimate is left out. */
    suspend fun history(
        runs: RunRepository,
        evidence: EvidenceQuery,
        limit: Int = RECENT_RUNS,
    ): List<History> =
        runs.list(limit).mapNotNull { run ->
            fromRun(
                evidence.usage(run.runId),
                evidence.steps(run.runId).map { Performed(it.kind, it.agentId, it.scenarioStep) },
            )
        }

    private fun usd(value: Double): String = String.format(Locale.ROOT, "%.2f", value)
}
