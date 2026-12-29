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
import az.petek.browser.domain.LinkFact
import az.petek.browser.domain.PageFacts
import az.petek.browser.domain.PageSnapshot
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** `search_form`: a search that changes nothing, which no drafted step found (2026-12-29). */
class SearchFormRunFunctionTest {
    private val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)
    private val browser = fixture.browser
    private val all = listOf("Printer jam", "Door stuck")
    private var items = all
    private var note = ""
    private var word = ""

    init {
        browser.visibleSelectors += FIND
        browser.forms[FIND] = listOf(FormField("#q", "text", "Search", optional = true))
        browser.snapshotProvider = { PageSnapshot(browser.url, "", emptyList(), (listOf("Requests", note) + items).joinToString("\n")) }
        facts()
    }

    private fun facts() {
        val links = items.map { LinkFact(it, "https://site.test/requests/${all.indexOf(it) + 1}") } + LinkFact("Home", "https://site.test/")
        browser.facts = FACTS.copy(links = links)
    }

    /** A site: [answer] changes what the page shows for the searched word. */
    private fun site(
        address: (String) -> String = { "/requests?q=$it" },
        answer: (String) -> Unit,
    ) {
        browser.onAction = { action ->
            when {
                action.startsWith("navigate") -> {
                    items = all
                    note = ""
                    facts()
                }

                action.startsWith("fillSelector #q=") -> {
                    word = action.substringAfter('=')
                }

                action == "clickSelector $FIND" -> {
                    browser.url = browser.url.substringBefore("/requests") + address(word)
                    answer(word)
                    facts()
                }
            }
        }
    }

    private suspend fun run(): ActionOutcome = fixture.run("search_form", mapOf("page" to "/requests", "submit" to FIND))

    @Test
    fun `a search that shows the same list whatever is asked is a defect of the site`() =
        runTest {
            site { }

            val outcome = run()

            outcome.summary shouldContain "'Printer'"
            outcome.failureReason shouldBe FailureReason.SEARCH_IGNORED
            outcome.status shouldBe ActionStatus.FAILED
        }

    @Test
    fun `a search that narrows the list, or says that nothing was found, passes`() =
        runTest {
            site { asked -> items = all.filter { asked in it } }
            run().summary shouldContain "answers"

            site { note = "Nothing found, but see these" }
            run().summary shouldContain "answers"

            // Finds nothing for an unknown word only by keeping the list, but narrows it for a known one.
            site { asked -> items = all.filter { asked in it }.ifEmpty { all } }
            run().summary shouldContain "answers"
        }

    @Test
    fun `without a list, on another page or without a request nothing is judged`() =
        runTest {
            site(address = { "/found?q=$it" }) { }
            run().summary shouldContain "opens another page"

            site(address = { "/requests" }) { }
            run().summary shouldContain "asked the site for nothing"

            browser.onAction = { }
            browser.facts = FACTS
            run().let {
                it.status shouldBe ActionStatus.SUCCEEDED
                it.summary shouldContain "no list of objects"
            }
        }

    private companion object {
        const val FIND = "#find"
        val FACTS =
            PageFacts(
                title = "Requests",
                headings = listOf("Requests"),
                description = null,
                language = "en",
                images = emptyList(),
                links = emptyList(),
                missingAnchors = emptyList(),
            )
    }
}
