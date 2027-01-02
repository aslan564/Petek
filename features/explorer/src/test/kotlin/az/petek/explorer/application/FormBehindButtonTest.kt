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

package az.petek.explorer.application

import az.petek.campaign.domain.DefaultCampaignValidator
import az.petek.campaign.domain.DefaultTemplateRenderer
import az.petek.campaign.domain.StepAction
import az.petek.core.testing.FakeHarnessClock
import az.petek.core.testing.SequentialIdGenerator
import az.petek.explorer.domain.ActionKind
import az.petek.explorer.domain.ExplorationId
import az.petek.explorer.domain.FormTrial
import az.petek.explorer.domain.FormTrials
import az.petek.explorer.domain.TrialExpectation
import az.petek.explorer.support.Models
import az.petek.explorer.testing.InMemoryExplorationRepository
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import org.junit.jupiter.api.Test

/** A form that stands behind a button is opened by that button in every step that is drafted for it. */
class FormBehindButtonTest {
    private val renderer = DefaultTemplateRenderer()
    private val useCase =
        GenerateScenarioUseCase(
            DefaultCampaignValidator(renderer),
            renderer,
            setOf(
                "register_and_login",
                "register_owner",
                "seed_company",
                "site_health",
                "page_checks",
                "direct_url",
                "wrong_login",
                "empty_form",
                "form_trials",
                "list_checks",
                "basket_checks",
                "form_parts",
                "control_checks",
                "markup_form",
                "record_checks",
            ),
            InMemoryExplorationRepository(),
            FakeHarnessClock(),
            SequentialIdGenerator(),
        )

    @Test
    fun `the empty form and its trials press the same button first`() {
        val button = "[data-testid=\"add-payment\"]"
        val trials = FormTrials(emptyMap(), listOf(FormTrial(TrialExpectation.REFUSED, mapOf("#amount" to "0"))))
        val form =
            Models
                .form(ActionKind.SUBMIT, "confirm-payment", null, Models.field("amount", "number"))
                .copy(trials = trials, opener = button)
        val portal = Models.portal()
        val pages = portal.pages.map { if (it.urlPattern == "/tickets") it.copy(forms = it.forms + form) else it }

        val steps = useCase.compose(portal.copy(pages = pages), ScenarioRequest(ExplorationId("exp_1"), null, 50, false)).campaign.steps

        steps
            .mapNotNull { it.action as? StepAction.Run }
            .filter { it.args["submit"] == form.submitSelector }
            .map { it.function to it.args["page"] } shouldContainExactlyInAnyOrder
            listOf("empty_form" to "/tickets press $button", "form_trials" to "/tickets press $button")
    }
}
