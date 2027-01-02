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
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.FormField
import az.petek.browser.domain.PageSnapshot
import az.petek.browser.domain.TextRows
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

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
    fun `an open list of choices that lies over the button is closed before the double click`() =
        runTest {
            site(TextRows(rows = 2, alike = 2, view = ""))
            val answers = browser.onAction
            var open = false
            browser.onAction = { action ->
                if (action.startsWith("fillSelector #mail")) open = true
                if (action == "pressSelector #mail=Escape") open = false
                if (action == "doubleClickSelector $SEND" && open) throw BrowserActionException("failed: <ul> intercepts pointer events")
                answers(action)
            }
            browser.visibleSelectors += "#mail"

            run().failureReason shouldBe FailureReason.SAVED_TWICE
        }

    @Test
    fun `a button something lies over is not judged`() =
        runTest {
            browser.onAction = { action ->
                if (action == "doubleClickSelector $SEND") throw BrowserActionException("failed: <div> intercepts pointer events")
            }

            val outcome = run()

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.judged shouldBe false
            outcome.summary shouldContain "could not judge the double click"
        }

    @Test
    fun `a field something lies over is not judged either`() =
        runTest {
            browser.onAction = { action ->
                if (action.startsWith("fillSelector #title")) throw BrowserActionException("failed: <div> intercepts pointer events")
            }

            run().judged shouldBe false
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
            browser.forms[SEND] = listOf(FormField("#count", "number", "Count", optional = false))

            run().summary shouldContain "no text field to tell its objects by"
            browser.actions.none { it.startsWith("doubleClick") } shouldBe true
        }

    @Test
    fun `the page's own example, typed back, tells no object`() =
        runTest {
            browser.forms[SEND] = listOf(FormField("#title", "text", "Loan", optional = false, example = "e.g. 1001-2002"))
            site(TextRows(rows = 2, alike = 2, view = ""))

            run().summary shouldContain "has no text field to tell its objects by"
        }

    @Test
    fun `a form without a free text is told by the address typed into it, less the rows that showed it before`() =
        runTest {
            browser.forms[SEND] = listOf(FormField("#mail", "email", "To", optional = false))
            var rows = 1
            browser.onAction = { action ->
                if (action.startsWith("fillSelector #mail=")) text = action.substringAfter('=')
                if (action == "doubleClickSelector $SEND") rows += 2
                browser.rows[AgentTestData.itEmployee.email] = TextRows(rows, alike = rows, view = "")
            }

            run().failureReason shouldBe FailureReason.SAVED_TWICE
        }

    @Test
    fun `rows of another page that nobody looked at before are not taken for saved ones`() =
        runTest {
            browser.forms[SEND] = listOf(FormField("#mail", "email", "To", optional = false))
            browser.onAction = { action ->
                if (action == "doubleClickSelector $SEND") browser.url = "https://site.test/people"
                val there = "people" in browser.url && !action.startsWith("navigate")
                browser.rows[AgentTestData.itEmployee.email] = TextRows(if (there) 3 else 0, alike = 3, view = "")
            }

            val outcome = run()

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "no list shows what was sent"
        }

    @Test
    fun `every step types a text of its own`() =
        runTest {
            site(TextRows(rows = 1, alike = 1, view = ""))
            run()
            val first = text
            fixture.clock.advance(1.seconds)
            run()

            (first == text) shouldBe false
            text shouldContain "Pətək iki klik"
        }

    @Test
    fun `a button that stays disabled is not pressed for its whole timeout`() =
        runTest {
            site(TextRows(rows = 1, alike = 1, view = ""))
            browser.attributes[SEND to "disabled"] = ""

            run().summary shouldContain "stays disabled"
            browser.actions.none { it.startsWith("doubleClick") } shouldBe true
        }

    @Test
    fun `a button that goes away while the form is filled in is not waited for`() =
        runTest {
            site(TextRows(rows = 1, alike = 1, view = ""))
            val before = browser.onAction
            browser.onAction = { action ->
                before(action)
                if (action.startsWith("fillSelector #title=")) browser.visibleSelectors -= SEND
            }

            run().summary shouldContain "went away when the form was filled in"
            browser.actions.none { it.startsWith("doubleClick") } shouldBe true
        }

    @Test
    fun `an amount gets a number the field takes, and a slider is left alone`() =
        runTest {
            site(TextRows(rows = 2, alike = 2, view = ""))
            browser.forms[SEND] =
                listOf(
                    FormField("#title", "text", "Title", optional = false),
                    FormField("#rate", "text", "Rata", optional = false, numeric = true),
                    FormField("#sum", "text", "Suma", optional = false, value = "1 000,00", numeric = true),
                    FormField("#loan", "number", "Loan", optional = false, min = "500", max = "9000"),
                    FormField("#part", "number", "Part", optional = false, max = "0.5"),
                    FormField("#slider", "range", "Loan", optional = false, value = "700", min = "500", max = "9000"),
                )

            run().failureReason shouldBe FailureReason.SAVED_TWICE

            browser.actions.filter { it.startsWith("fillSelector #") && "#title" !in it } shouldContainExactly
                listOf(
                    "fillSelector #rate=1",
                    "fillSelector #sum=1 000,00",
                    "fillSelector #loan=500",
                    "fillSelector #part=0.5",
                )
        }

    /** A payment page that takes the sum [times] times on a double click and says what is left on [told]. */
    private suspend fun pay(
        times: Int,
        told: String = "/requests",
    ): ActionOutcome {
        var money = 5000
        var at = ""
        browser.forms[SEND] = listOf(FormField("#sum", "number", "Amount", optional = false))
        browser.onAction = { action ->
            if (action.startsWith("navigate ")) at = action.removePrefix("navigate ")
            if (action == "doubleClickSelector $SEND") {
                money -= times * 17
                at = "/thanks"
            }
        }
        browser.snapshotProvider = {
            val shown = if (at == told) "Balance\n$ %,d.50".format(Locale.ROOT, money) else "Thank you"
            PageSnapshot(browser.url, "", emptyList(), "Pay 1 bill\n$shown\n3 cards")
        }
        return run()
    }

    @Test
    fun `an amount taken twice is told by the balance, one taken once is not`() =
        runTest {
            pay(times = 2).let {
                it.failureReason shouldBe FailureReason.SAVED_TWICE
                it.summary shouldContain "took 17 twice: 'Balance' moved by 34"
            }
            pay(times = 1).status shouldBe ActionStatus.SUCCEEDED
        }

    @Test
    fun `a list the page forgets when it is opened again is read before that, beside an amount too`() =
        runTest {
            for ((rows, reason) in listOf(2 to FailureReason.SAVED_TWICE, 1 to null)) {
                browser.forms[SEND] =
                    listOf(FormField("#title", "text", "Reason", optional = false), FormField("#sum", "number", "Amount", optional = false))
                browser.onAction = { action ->
                    if (action.startsWith("fillSelector #title=")) text = action.substringAfter('=')
                    if (action == "doubleClickSelector $SEND") browser.rows[text] = TextRows(rows, alike = rows, view = "")
                    if (action.startsWith("navigate ")) browser.rows.clear()
                }

                val outcome = run()

                outcome.failureReason shouldBe reason
                outcome.summary shouldContain if (rows == 2) "saved the same thing 2 times" else "saved one thing"
            }
        }

    @Test
    fun `beside an amount the list is read again once the page is opened anew, where a second row may show`() =
        runTest {
            // One entry, or a message that names it beside the entry; the list comes a moment after the page.
            for (first in listOf(TextRows(1, alike = 1, view = ""), TextRows(2, alike = 1, view = ""))) {
                var saved = false
                var looks = 0
                browser.rows.clear()
                browser.forms[SEND] =
                    listOf(FormField("#title", "text", "Reason", optional = false), FormField("#sum", "number", "Amount", optional = false))
                browser.onAction = { action ->
                    if (action.startsWith("fillSelector #title=")) text = action.substringAfter('=')
                    if (action == "doubleClickSelector $SEND") {
                        saved = true
                        browser.rows[text] = first
                    }
                    if (saved && action.startsWith("navigate ")) {
                        looks = 1
                        browser.rows.clear()
                    }
                }
                browser.snapshotProvider = {
                    if (looks > 0 && looks++ == 2) browser.rows[text] = TextRows(2, alike = 2, view = "")
                    PageSnapshot(browser.url, "", emptyList(), "Expenses")
                }

                run().failureReason shouldBe FailureReason.SAVED_TWICE
            }
        }

    @Test
    fun `an amount taken twice is told although the list shows one entry`() =
        runTest {
            var money = 5000
            browser.forms[SEND] =
                listOf(FormField("#title", "text", "Reason", optional = false), FormField("#sum", "number", "Amount", optional = false))
            var drawn = money
            browser.onAction = { action ->
                if (action.startsWith("fillSelector #title=")) text = action.substringAfter('=')
                if (action.startsWith("navigate ")) drawn = money
                if (action == "doubleClickSelector $SEND") {
                    money -= 34
                    browser.rows[text] = TextRows(1, alike = 1, view = "")
                }
            }
            browser.snapshotProvider = {
                PageSnapshot(browser.url, "", emptyList(), "Balance\n$ %,d.50".format(Locale.ROOT, drawn))
            }

            run().summary shouldContain "took 17 twice"
        }

    private companion object {
        const val SEND = "#send"
    }
}
