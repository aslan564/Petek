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

package az.petek.agent.application.runs

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.FailureReason
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.FormField
import az.petek.browser.domain.PageSnapshot
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/** `edit_form`: a change the site says it saved and forgets (2026-12-29). */
class EditFormRunFunctionTest {
    private val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)
    private val browser = fixture.browser
    private var stored = "2"
    private var typed = ""
    private var shown = ""

    private fun page(value: String) {
        shown = "Orders\nTea x $value"
        browser.forms[SAVE] =
            listOf(
                FormField("#mail", "email", "E-mail", optional = false, value = "a@b.az"),
                FormField("#n", "number", "Pieces", optional = false, value = value),
            )
    }

    private suspend fun edit(
        status: Int = 200,
        save: (String) -> Unit,
    ): ActionOutcome {
        stored = "2"
        browser.visibleSelectors += SAVE
        browser.snapshotProvider = { PageSnapshot(browser.url, "", emptyList(), shown) }
        browser.onAction = { action ->
            when {
                action.startsWith("navigate") -> {
                    fixture.clock.advance(1.seconds)
                    page(stored)
                }

                action.startsWith("fillSelector #n=") -> {
                    typed = action.substringAfter('=')
                }

                action == "clickSelector $SAVE" -> {
                    browser.mutated("PATCH", "/orders/1", status)
                    if (status < 400) page(typed).also { save(typed) }
                }
            }
        }
        return fixture.run("edit_form", mapOf("page" to "/orders", "submit" to SAVE))
    }

    @Test
    fun `a change that is gone when the page is opened again is a defect of the site`() =
        runTest {
            val outcome = edit { }

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.EDIT_LOST
            outcome.summary shouldContain "/orders took '3' for 'Pieces' (PATCH /orders/1 -> 200), but shows '2' again"
        }

    @Test
    fun `a change that is kept passes and is changed back`() =
        runTest {
            val outcome = edit { stored = it }

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "kept '3' in 'Pieces'"
            stored shouldBe "2"
        }

    @Test
    fun `a change the site turns down is not judged`() =
        runTest {
            val outcome = edit(status = 422) { }

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "could not judge the change: the site did not take '3'"
        }

    private companion object {
        const val SAVE = "#save"
    }
}
