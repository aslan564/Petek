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

import az.petek.campaign.domain.ActorExpression
import az.petek.campaign.domain.ScenarioStep
import az.petek.campaign.domain.StepAction
import az.petek.campaign.domain.StepPhase
import az.petek.explorer.domain.AskedArea
import az.petek.explorer.support.Models
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Which lists a drafted `list_checks` step may go on to. */
class SpareListsTest {
    private fun table(
        address: String,
        vararg roles: String,
    ) = Models.page(address, reachableBy = roles.toSet()).copy(table = true)

    private fun step(
        page: String,
        role: String,
    ) = ScenarioStep(
        id = "list" + page.replace('/', '-'),
        phase = StepPhase.MAIN,
        actors = ActorExpression(emptyList(), "$role[n=1]"),
        action = StepAction.Run("list_checks", mapOf("page" to page)),
        emits = null,
        waitFor = null,
        parallel = false,
        assertions = emptyList(),
        onFail = null,
        line = 1,
    )

    @Test
    fun `a step gets only lists its tester can open, no list twice and none another step or the draft's own records work`() {
        val pages =
            listOf(
                table("/a", "manager"),
                table("/b", "employee"),
                table("/managers", "manager"),
                table("/everyone", "manager", "employee"),
                table("/made", "manager"),
                table("/with,comma", "manager"),
            )
        val first = mutableListOf(step("/a", "manager"))
        val second = mutableListOf(step("/b", "employee"))

        SpareLists("list_checks", Models.model(pages, emptyList()), AskedArea.of(null, Models.TARGET), setOf("made")).give(first, second)

        fun insteadOf(step: ScenarioStep) = (step.action as StepAction.Run).args["instead"]
        insteadOf(first.single()) shouldBe "/managers"
        insteadOf(second.single()) shouldBe "/everyone"
    }
}
