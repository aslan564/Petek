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

import az.petek.app.campaign.CostEstimate
import az.petek.app.campaign.CoverageWarnings
import az.petek.app.campaign.UploadWarnings
import az.petek.app.di.AppContainer
import az.petek.campaign.domain.Campaign
import az.petek.campaign.domain.DefaultCampaignValidator
import az.petek.campaign.infrastructure.YamlSuiteSource
import az.petek.core.ids.RunId
import az.petek.core.ids.RunTags
import az.petek.identity.domain.Identity
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.types.path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * `petek plan <campaign.yaml>`: validates the campaign and shows who would test (docs/PLAN.md Faza 1), with the same
 * warnings `petek run` gives before it starts ([CoverageWarnings]: steps nobody would perform, per wave). The identities
 * are generated as the run generates them (its `login` testers take the owner's accounts for the target) for a plan id
 * and tag derived from the campaign's hash and seed, and all of them are printed. Only the ones Pətək generated are
 * stored, with `replaceAll`, so planning the same file again prints and stores exactly the same registry; a plan never
 * stores its `login` testers, so the owner's passwords are not kept and the e-mails of the owner's accounts stay free
 * for the runs that sign in with them (`petek run` after `petek plan`, `petek plan` after a run). Nothing touches the
 * target.
 */
class PlanCommand : PetekSubcommand("plan") {
    private val file by argument("campaign", help = "campaign YAML file, e.g. docs/examples/company-portal.yaml").path()

    override fun help(context: Context): String = "Validate a campaign and print its identity registry (nothing is executed)."

    override suspend fun execute(): Int =
        withContainer { container ->
            val path = session.resolve(file)
            if (YamlSuiteSource.isSuite(path)) {
                val suite = withContext(Dispatchers.IO) { YamlSuiteSource().load(path) }
                val campaigns = ScenarioLoader(container).checkAll(suite.scenarios)
                if (!json) echo("Suite '${suite.name}': ${campaigns.size} scenarios, in order.")
                val plans =
                    suite.scenarios.zip(campaigns).map { (scenario, campaign) ->
                        if (!json) echo("\n${scenario.file.fileName}")
                        JsonObject(mapOf("file" to JsonPrimitive(scenario.file.fileName.toString())) + plan(container, campaign))
                    }
                if (json) {
                    emitJson(
                        buildJsonObject {
                            put("suite", suite.name)
                            put("scenarios", JsonArray(plans))
                        },
                    )
                }
            } else {
                val plan = plan(container, withContext(Dispatchers.IO) { container.campaigns.execute(path, container.knownRunFunctions) })
                if (json) emitJson(plan)
            }
            ExitCodes.OK
        }

    /** Stores and prints one campaign's registry; returns the same as the JSON answer. */
    private suspend fun plan(
        container: AppContainer,
        campaign: Campaign,
    ): JsonObject {
        val runId = planRunId(campaign)
        val tag = RunTags.forPlan(campaign.sourceHash, campaign.settings.seed)
        // Planned as the run plans them, with the owner's accounts its `login` testers sign in with; those are
        // listed, never stored.
        val plan = container.planIdentities.planAhead(runId, tag, container.identitySpecFor(campaign.settings))
        val ownAccounts = plan.identities.size - plan.withoutOwnAccounts().identities.size
        // Valid, but likely not what was meant (Faza 24.15), and every step that would start with nobody to perform
        // it, wave by wave, as `petek run` says it: on stderr, so a JSON answer stays clean (it lists them too).
        val warnings =
            DefaultCampaignValidator(container.templateRenderer).warnings(campaign).map { it.toString() } +
                CoverageWarnings.of(campaign, plan.identities) +
                UploadWarnings.of(campaign, container.uploads)
        warnings.forEach { echo("Warning: $it", err = true) }
        val document =
            buildJsonObject {
                put("campaign", campaign.settings.name)
                put("seed", campaign.settings.seed)
                put("planId", runId.value)
                put("tag", plan.runTag.value)
                putJsonArray("warnings") { warnings.forEach { add(it) } }
                putJsonArray("identities") {
                    plan.identities.forEach { identity ->
                        addJsonObject {
                            put("agentId", identity.agentId.value)
                            put("name", identity.displayName)
                            put("email", identity.email)
                            put("role", identity.role.key)
                            put("department", identity.department)
                            put("registration", identity.registration.key)
                            put("phone", identity.phone)
                        }
                    }
                }
            }
        if (json) return document
        echo(
            "Campaign '${campaign.settings.name}' (seed ${campaign.settings.seed}) against ${container.config.targetLabel}: " +
                "${plan.identities.size} identities, plan $runId, tag ${plan.runTag}.",
        )
        // From the AI's reported cost of recent runs; the cap (budget.max_cost_usd) is what the run enforces.
        val cost =
            CostEstimate.line(
                CostEstimate.doExecutions(campaign, plan.identities),
                CostEstimate.perStep(CostEstimate.history(container.runs, container.evidenceQuery)),
                campaign.settings.budget.maxCostUsd,
            )
        echo(cost)
        echo(identityTable(plan.identities))
        val notStored = if (ownAccounts > 0) ", except the $ownAccounts that sign in with the owner's accounts" else ""
        echo("Stored in ${container.config.dbPath}$notStored. Nothing was executed against the target.")
        return document
    }

    private fun identityTable(identities: List<Identity>): String =
        TextTable.render(
            listOf("Agent", "Name", "E-mail", "Role", "Department", "Registration", "Phone"),
            identities.map {
                listOf(it.agentId.value, it.displayName, it.email, it.role.key, it.department ?: "-", it.registration.key, it.phone)
            },
        )

    companion object {
        /**
         * The run id under which `plan` stores a campaign's registry: the same file and seed always map to the same id
         * (so repeated planning replaces instead of adding), different files or seeds never share one.
         */
        fun planRunId(campaign: Campaign): RunId = RunId("plan_${campaign.sourceHash.take(HASH_PREFIX)}_${campaign.settings.seed}")

        private const val HASH_PREFIX = 16
    }
}
