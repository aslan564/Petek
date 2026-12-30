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
import az.petek.browser.domain.FormField
import az.petek.browser.domain.NetworkObservation
import az.petek.browser.domain.RealtimeTransport
import az.petek.campaign.domain.StepAction
import az.petek.orchestration.testing.RunnerFixture
import az.petek.orchestration.testing.VirtualClock
import az.petek.orchestration.testing.campaign
import az.petek.orchestration.testing.employees
import az.petek.orchestration.testing.step
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** An agent that says it sent a form, while its browser sent nothing: the harness says so, whatever the agent believes. */
class RunnerNothingSentTest {
    private fun detailOf(
        said: ActionOutcome,
        action: StepAction = StepAction.Do("Create a label"),
        wrote: Boolean = false,
        invalid: Int = 0,
        unreadable: Boolean = false,
        network: NetworkObservation = QUIET,
    ): String? {
        var detail: String? = null
        runTest {
            val f = RunnerFixture(VirtualClock(testScheduler))
            f.agents.script = { _, runtime ->
                val session = f.browser.session(runtime.identity.agentId.value)
                if (wrote) session.mutated("POST", "/labels", 201)
                if (invalid > 0) session.counts[FormField.INVALID] = invalid
                if (unreadable) session.mutationsFailure = IllegalStateException("gone")
                session.observation = network
                said
            }
            f.runner().run(campaign(managers = 0, employees = 1, steps = listOf(step("label", employees(), action))))
            detail =
                f.evidence.stepList
                    .first { it.scenarioStep == "label" && it.agentId != null }
                    .detail
        }
        return detail
    }

    private val sent = ActionOutcome(ActionStatus.SUCCEEDED, "The label was created")

    @Test
    fun `a form said to be sent without a request is told, with the fields the browser holds it back for`() {
        detailOf(sent) shouldBe "The label was created The browser saw no request to the site that saves something during this step."
        detailOf(sent, invalid = 2) shouldBe
            "The label was created The browser saw no request to the site that saves something during this step; " +
            "2 field(s) of the page are empty or wrong by the page's own rules."
    }

    @Test
    fun `a failure that rests on something sent says it too, in any of the four languages`() {
        val texts =
            listOf(
                "I submitted the form, the list does not show it",
                "Message sent successfully",
                "Form submitted.",
                "I've sent 3 messages",
                "Forma göndərildi, amma görünmür",
                "Форма отправлена",
                "Form gönderildi",
            )
        texts.forEach { text ->
            val failed = ActionOutcome(ActionStatus.FAILED, text, failureReason = FailureReason.PROBLEM_REPORTED)
            detailOf(failed) shouldBe
                "problem_reported: $text The browser saw no request to the site that saves something during this step."
        }
    }

    @Test
    fun `nothing is added when a request went out, nothing was said to be sent, or the browser cannot say`() {
        detailOf(sent, wrote = true) shouldBe "The label was created"
        detailOf(sent, unreadable = true) shouldBe "The label was created"
    }

    @Test
    fun `a text that only speaks of saved or created things says nothing was sent by nobody`() {
        val texts =
            listOf(
                "The list shows three labels",
                "The list shows 3 saved items and their created date",
                "12 registered users are listed",
                "Есть кнопка «Создание» и «Сохранение»",
                "Siyahıda üç etiket var",
                "Siyahıda 'Göndərildi' statusu görünür",
                "Kaydet düğmesi görünüyor",
            )
        texts.forEach { detailOf(ActionOutcome(ActionStatus.SUCCEEDED, it), StepAction.Do("Read the list")) shouldBe it }
    }

    @Test
    fun `nothing is added when the page may have sent it where nobody looks`() {
        listOf(
            QUIET.copy(pendingCalls = 1),
            QUIET.copy(otherOrigins = listOf("https://api.example.com")),
            QUIET.copy(transports = setOf(RealtimeTransport.WEBSOCKET)),
        ).forEach { detailOf(sent, network = it) shouldBe "The label was created" }
    }

    private companion object {
        val QUIET = NetworkObservation(emptySet(), emptyList())
    }
}
