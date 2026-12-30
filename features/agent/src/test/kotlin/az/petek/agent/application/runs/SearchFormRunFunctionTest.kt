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

    private val prices = mapOf("Lamp" to 100, "Door" to 15, "Desk" to 8, "Mat" to 20)
    private val kinds = mapOf("Lamp" to "Light", "Door" to "Wood", "Desk" to "Wood", "Mat" to "Cloth")

    /** A shop whose form has nothing but choices: [answer] gets the chosen values and says what is listed. */
    private suspend fun choices(
        sorting: String = "Price: low to high",
        answer: (kind: String, sort: String) -> List<String>,
    ): ActionOutcome {
        browser.forms[FIND] =
            listOf(
                FormField(
                    "#kind",
                    "select",
                    "Kind",
                    optional = false,
                    options = listOf("light", "wood"),
                    optionLabels = listOf("Light", "Wood"),
                ),
                FormField(
                    "#sort",
                    "select",
                    "Sort",
                    optional = false,
                    options = listOf("new", "price"),
                    optionLabels = listOf("Newest", sorting),
                    value = "new",
                ),
            )
        var kind = ""
        var sort = "new"

        fun show(names: List<String>) {
            val links =
                names.map {
                    LinkFact(it, "https://site.test/things/${prices.keys.indexOf(it) + 1}", "$it\n${kinds[it]}\n${prices[it]} AZN")
                }
            browser.facts = FACTS.copy(links = links)
        }
        browser.onAction = { action ->
            when {
                action.startsWith("navigate") -> {
                    kind = ""
                    sort = "new"
                    show(prices.keys.toList())
                }

                action.startsWith("selectSelector #kind=") -> {
                    kind = action.substringAfter('=')
                }

                action.startsWith("selectSelector #sort=") -> {
                    sort = action.substringAfter('=')
                }

                action == "clickSelector $FIND" -> {
                    browser.url = "/requests?kind=$kind&sort=$sort"
                    show(answer(kind, sort))
                }
            }
        }
        return run()
    }

    @Test
    fun `a filter that leaves the list as it was and prices in the wrong order are defects of the site`() =
        runTest {
            val names = prices.keys.toList()
            choices { _, _ -> names }.let {
                it.failureReason shouldBe FailureReason.FILTER_IGNORED
                it.summary shouldContain "the same 4 objects after choosing 'Light' in 'Kind'"
            }
            choices { kind, sort ->
                names.filter { kind.isEmpty() || kinds[it].equals(kind, ignoreCase = true) }.let { shown ->
                    if (sort == "price") shown.sortedBy { prices[it].toString() } else shown
                }
            }.let {
                it.failureReason shouldBe FailureReason.WRONG_SORTING
                it.summary shouldContain "shows the prices in the order 100, 15, 20, 8"
            }
        }

    @Test
    fun `a filter and a sorting that work pass, each named`() =
        runTest {
            val outcome =
                choices { kind, sort ->
                    prices.keys.filter { kind.isEmpty() || kinds[it].equals(kind, ignoreCase = true) }.let { shown ->
                        if (sort == "price") shown.sortedBy { prices[it] } else shown
                    }
                }

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "follows 'Light', 'Price: low to high'"
        }

    @Test
    fun `a sorting by rating is not held to the prices, and the least expensive first rises`() =
        runTest {
            val filtered = { kind: String -> prices.keys.filter { kind.isEmpty() || kinds[it].equals(kind, ignoreCase = true) } }

            choices("Rating: high to low") { kind, _ -> filtered(kind) }.status shouldBe ActionStatus.SUCCEEDED
            choices("Least expensive first") { kind, sort ->
                filtered(kind).let { shown -> if (sort == "price") shown.sortedBy { prices[it] } else shown }
            }.let {
                it.status shouldBe ActionStatus.SUCCEEDED
                it.summary shouldContain "'Least expensive first'"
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
