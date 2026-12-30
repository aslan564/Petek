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

import az.petek.agent.domain.ActionStatus
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.PageFacts
import az.petek.browser.domain.PageSnapshot
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** `page_checks`' `plural`: "1 items" where an English page should say "1 item". */
class CounterTextTest {
    private fun problem(
        vararg lines: String,
        language: String? = "en",
    ) = CounterText.problem(lines.joinToString("\n"), language)

    @Test
    fun `a plural after exactly one is told`() {
        listOf(
            "1 items",
            "(1 comments)",
            "1 results found",
            "Showing 1 results",
            "1 new messages",
            "1 items in your cart",
            "Total: 1 orders",
            "1 results for \"tea\"",
        ).forEach { withClue(it) { problem("Shop", it) shouldBe "counts one thing in the plural: \"$it\"" } }
        problem("1 items", language = "en-GB") shouldBe "counts one thing in the plural: \"1 items\""
    }

    @Test
    fun `everything that may be right is left alone`() {
        listOf(
            "1 item",
            "21 items",
            "0 items",
            "11 results",
            "1.1 items",
            "1,1 points",
            "2.1 items",
            "1 items per page",
            "1 - 10 of 50 items",
            "1 of 50 items",
            "1 – 1 items",
            "Version 1 users",
            "$1 items",
            "1 AZN",
            "1 series",
            "1 news",
            "1 address",
            "1 status",
            "1 ITEMS",
            "1/2 items",
            "Top 1 results",
            "1 items or 2 boxes of tea",
            "Buy 1 items get more",
            "-1 items",
            "1st items",
        ).forEach { withClue(it) { problem(it).shouldBeNull() } }
    }

    @Test
    fun `a counter written as a title is told, a numbered heading is not`() {
        problem("15 Commits", "1 Tags", "40 KiB") shouldBe "counts one thing in the plural: \"1 Tags\""
        problem("1 Commits", "main") shouldBe "counts one thing in the plural: \"1 Commits\""
        problem("1 Roles", "Who may do what", "2 Teams").shouldBeNull()
    }

    @Test
    fun `numbered steps and choices of a list length are no counters`() {
        problem("1 items", "2 payment", "3 done").shouldBeNull()
        problem("1 items", "5 items", "10 items").shouldBeNull()
        problem("Rows per page", "1 items").shouldBeNull()
        problem("Tea", "1 comments", "Coffee", "2 comments") shouldBe "counts one thing in the plural: \"1 comments\""
    }

    @Test
    fun `a page in another language, or in one it does not name, is not judged`() {
        listOf("az", "ru", "fr", "sv", "").forEach { problem("1 comments", language = it).shouldBeNull() }
        problem("1 comments", language = null).shouldBeNull()
        problem("The number of plurals", "1 comments").shouldBeNull()
    }

    private val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)

    private fun shows(text: String) = PageSnapshot("https://site.test/", "Shop", emptyList(), text)

    @Test
    fun `the check fails the step for a counter that stays, after graver problems, and not for one still counting`() =
        runTest {
            fixture.browser.facts = PageFacts("", listOf("Shop"), "A shop", "en", emptyList(), emptyList(), emptyList())
            val args = mapOf("checks" to "plural,meta", "pages" to "/")

            fixture.browser.snapshotProvider = { shows("Tea\n1 items") }
            fixture.run("page_checks", args).summary shouldBe
                "2 problem(s): / has no title; / counts one thing in the plural: \"1 items\""

            var reads = 0
            fixture.browser.snapshotProvider = { shows(if (++reads == 1) "Tea\n1 items" else "Tea\n12 items") }
            val counting = fixture.run("page_checks", args + ("checks" to "plural"))
            withClue(counting.summary) { counting.status shouldBe ActionStatus.SUCCEEDED }
            PageChecksRunFunction.ALL_CHECKS.joinToString() shouldContain "plural"
        }
}
