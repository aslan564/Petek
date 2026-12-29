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
import az.petek.browser.domain.TextRows
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** `double_click`: one double click that saves two things (2026-12-29). */
class DoubleClickRunFunctionTest {
    private val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)
    private val browser = fixture.browser
    private var text = ""

    init {
        browser.visibleSelectors += SEND
        browser.forms[SEND] =
            listOf(FormField("#title", "text", "Title", optional = false), FormField("#mail", "text", "E-mail", optional = false))
    }

    /** A site whose list, on the page [at], shows what was sent as [saved]. */
    private fun site(
        saved: TextRows?,
        at: String = "/requests",
    ) {
        var sent = false
        browser.rows.clear()
        browser.onAction = { action ->
            if (action.startsWith("fillSelector #title=")) text = action.substringAfter('=')
            if (action == "doubleClickSelector $SEND") {
                sent = true
                browser.url = "https://site.test/requests"
            }
            if (sent && saved != null && (at == "/requests" || action == "navigate $at")) browser.rows[text] = saved
        }
    }

    private suspend fun run(vararg more: Pair<String, String>): ActionOutcome =
        fixture.run("double_click", mapOf("page" to "/requests", "submit" to SEND) + more)

    @Test
    fun `a double click that saves the same thing twice is a defect of the site`() =
        runTest {
            site(TextRows(rows = 2, alike = 2, view = ""))

            val outcome = run()

            outcome.summary shouldContain "saved the same thing 2 times"
            outcome.failureReason shouldBe FailureReason.SAVED_TWICE
            outcome.status shouldBe ActionStatus.FAILED
            browser.actions shouldContain "doubleClickSelector $SEND"
        }

    @Test
    fun `one saved thing passes, and one no list shows is not judged`() =
        runTest {
            site(TextRows(rows = 1, alike = 1, view = ""))
            run().summary shouldContain "saved one thing"

            site(null)
            run().let {
                it.status shouldBe ActionStatus.SUCCEEDED
                it.summary shouldContain "no list shows what was sent"
            }
        }

    @Test
    fun `the list may be on another page`() =
        runTest {
            site(TextRows(rows = 2, alike = 2, view = ""), at = "/all")

            run("list" to "/all").failureReason shouldBe FailureReason.SAVED_TWICE
        }

    @Test
    fun `a form without a text of its own cannot be told in a list`() =
        runTest {
            site(TextRows(rows = 2, alike = 2, view = ""))
            browser.forms[SEND] = listOf(FormField("#mail", "text", "E-mail", optional = false))

            run().summary shouldContain "no text field to tell its objects by"
            browser.actions.none { it.startsWith("doubleClick") } shouldBe true
        }

    private companion object {
        const val SEND = "#send"
    }
}
