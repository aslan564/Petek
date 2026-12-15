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

import az.petek.agent.domain.UploadFiles
import az.petek.campaign.domain.Campaign
import az.petek.campaign.domain.FlowStep
import az.petek.campaign.domain.StepAction

/**
 * The test files a campaign's `upload` flow steps name that are not in the test files folder (`PETEK_UPLOADS_DIR`),
 * found before anything starts instead of at the tester's upload an hour into the run. Only names known now are
 * checked: written in the flow, or given by the scenario step as the brick's `{args.<param>}`. Advice only: a file may
 * still be put there before the run.
 */
object UploadWarnings {
    fun of(
        campaign: Campaign,
        files: UploadFiles,
    ): List<String> =
        campaign.allSteps
            .flatMap { step ->
                val run = step.action as? StepAction.Run ?: return@flatMap emptyList()
                names(campaign, run.function, emptySet())
                    .map { name -> run.args.entries.fold(name) { text, (key, value) -> text.replace("{args.$key}", value) } }
                    .filterNot { '{' in it }
                    .distinct()
                    .mapNotNull { name ->
                        (files.find(name) as? UploadFiles.Lookup.Refused)?.let {
                            "step '${step.id}' (line ${step.line}) uploads '$name', but ${it.reason}; put the file into PETEK_UPLOADS_DIR."
                        }
                    }
            }

    private fun names(
        campaign: Campaign,
        flow: String,
        calling: Set<String>,
    ): List<String> {
        if (flow in calling) return emptyList()
        return campaign.target
            .flow(flow)
            ?.steps
            .orEmpty()
            .flatMap { names(campaign, it, calling + flow) }
    }

    private fun names(
        campaign: Campaign,
        step: FlowStep,
        calling: Set<String>,
    ): List<String> =
        when (step) {
            is FlowStep.Upload -> listOf(step.file)
            is FlowStep.Call -> names(campaign, step.name, calling)
            is FlowStep.IfVisible -> step.then.flatMap { names(campaign, it, calling) }
            is FlowStep.Journey -> step.pages.flatMap { it.steps }.flatMap { names(campaign, it, calling) }
            else -> emptyList()
        }
}
