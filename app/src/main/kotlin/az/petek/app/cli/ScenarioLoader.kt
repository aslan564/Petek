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

import az.petek.app.campaign.CampaignScaler
import az.petek.app.di.AppContainer
import az.petek.campaign.domain.Campaign
import az.petek.campaign.domain.CampaignValidationException
import az.petek.campaign.domain.DefaultCampaignValidator
import az.petek.campaign.domain.SuiteScenario
import az.petek.campaign.domain.ValidationIssue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Loads a scenario as `petek run` runs it: scaled to [testers] (`--testers`) and with the suite's own `before_run` in
 * front of its own. [checkAll] does it for a whole suite before anything starts, so a mistake in its fifth file is not
 * found only after the first four have run.
 */
internal class ScenarioLoader(
    private val container: AppContainer,
    private val testers: Int? = null,
) {
    suspend fun load(scenario: SuiteScenario): Campaign {
        val loaded = withContext(Dispatchers.IO) { container.campaigns.execute(scenario.file, container.knownRunFunctions) }
        val scaled = testers?.let { scaled(loaded, it) } ?: loaded
        if (scenario.beforeRun.isEmpty()) return scaled
        return scaled.copy(settings = scaled.settings.copy(beforeRun = scenario.beforeRun + scaled.settings.beforeRun)).also { merged ->
            val issues = validate(merged)
            if (issues.isNotEmpty()) throw CampaignValidationException(issues)
        }
    }

    /** Every problem of every one of [scenarios] at once, each with its file. */
    suspend fun checkAll(scenarios: List<SuiteScenario>): List<Campaign> {
        val issues = mutableListOf<ValidationIssue>()
        val campaigns =
            scenarios.mapNotNull { scenario ->
                try {
                    load(scenario)
                } catch (e: CampaignValidationException) {
                    issues += e.issues.map { ValidationIssue(null, "${scenario.file.fileName}: $it") }
                    null
                }
            }
        if (issues.isNotEmpty()) throw CampaignValidationException(issues.distinct())
        return campaigns
    }

    private fun scaled(
        campaign: Campaign,
        testers: Int,
    ): Campaign {
        val scaled = CampaignScaler.scale(campaign, testers)
        val issues = validate(scaled)
        if (issues.isNotEmpty()) {
            throw CampaignValidationException(issues + ValidationIssue(null, "--testers $testers does not fit this campaign"))
        }
        return scaled
    }

    private fun validate(campaign: Campaign): List<ValidationIssue> =
        DefaultCampaignValidator(container.templateRenderer).validate(campaign, container.knownRunFunctions)
}
