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
import az.petek.agent.domain.FailureReason
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.LayerFact
import az.petek.browser.domain.OverlapFact
import az.petek.browser.domain.PageFacts
import az.petek.browser.domain.PageHealth
import az.petek.evidence.domain.ArtifactType
import az.petek.evidence.domain.PageMessage
import az.petek.evidence.domain.StepStatus
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** `site_health` over many pages: what every page repeats is one problem; a control under another one on a phone. */
class SiteHealthMessagesTest {
    private val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)
    private val browser = fixture.browser
    private val pages = listOf("/a", "/b", "/c", "/d")

    @Test
    fun `a message four pages repeat is one problem that counts them, after what only one page has`() =
        runTest {
            browser.pageHealth =
                PageHealth(listOf("Bad handler (https://site.test/x.js?v=1:3:4)"), listOf("GET /api/info -> 403"), emptyList())
            browser.overflow = 40

            val outcome =
                fixture.run("site_health", mapOf("checks" to "console,mobile", "pages" to pages.joinToString(",")))

            outcome.failureReason shouldBe FailureReason.UNHEALTHY_PAGE
            outcome.summary shouldBe "6 problem(s): " + pages.joinToString("; ") { "$it is 40 px wider than a 375px screen" } +
                "; console error on 4 pages (/a, /b, /c and 1 more): Bad handler (https://site.test/x.js?v=1:3:4)" +
                "; request failed on 4 pages (/a, /b, /c and 1 more): GET /api/info -> 403"
            val kept = fixture.steps.filter { it.action == "site_health: page message" }
            kept.map { it.status }.toSet() shouldBe setOf(StepStatus.SKIPPED)
            kept.map { it.detail } shouldBe
                listOf("console error: Bad handler (https://site.test/x.js?v=1:3:4)", "request failed: GET /api/info -> 403")
                    .map { "$it\n  /a\n  /b\n  /c\n  /d" }
        }

    @Test
    fun `problems the outcome has no room for are all in a file beside it, and few ones are not`() =
        runTest {
            val many = (1..40).map { "/page-$it" }
            browser.overflow = 40

            val outcome = fixture.run("site_health", mapOf("checks" to "mobile", "pages" to many.joinToString(",")))

            outcome.summary shouldNotContain "/page-40 "
            val file = fixture.artifactsOf(ArtifactType.LOG).single()
            file.stepId shouldBe fixture.steps.last().stepId
            val text =
                fixture.artifacts.contents
                    .getValue(file.artifactId)
                    .decodeToString()
            many.forEach { text shouldContain "$it is 40 px wider than a 375px screen\n" }

            fixture.run("site_health", mapOf("checks" to "mobile", "pages" to "/a"))
            fixture.artifactsOf(ArtifactType.LOG) shouldBe listOf(file)
        }

    @Test
    fun `texts cut off on one page and screen are one problem that names each`() =
        runTest {
            val cut = facts().copy(clippedTexts = listOf("Weekly report", "Accounts"))
            browser.factsInTurn += listOf(cut, cut)

            fixture.run("site_health", mapOf("checks" to "mobile", "pages" to "/")).summary shouldContain
                "1 problem(s): /: 'Weekly report' and 1 more text(s) are cut off on a 375px screen"
            fixture.steps.single { "texts cut off" in it.action }.detail shouldBe "'Weekly report'; 'Accounts'"
        }

    @Test
    fun `a text cut off is told shortly enough for every report, however long it and its address are`() =
        runTest {
            val cut = facts().copy(clippedTexts = List(10) { "$it Choose which messages we send you about your account and orders" })
            val one = cut.copy(clippedTexts = cut.clippedTexts.take(1))
            // Each run looks, looks again, and asks whether the page is laid out for phones.
            browser.factsInTurn += listOf(cut, cut, cut, one, one, one)
            val page = "/settings/account/notifications-by-mail"
            val args = mapOf("checks" to "mobile", "pages" to page)

            // The judge cuts what a step says at 200 characters, and a problem that was cut is left out of the summary.
            repeat(2) {
                val outcome = fixture.run("site_health", args)
                outcome.summary shouldContain "1 problem(s): $page: '0 Choose which messages we sen"
                ("unhealthy_page: " + outcome.summary).length shouldBeLessThanOrEqual 200
            }
        }

    @Test
    fun `no page of a message is lost, however many there are`() =
        runTest {
            val many = (1..150).map { "/section-with-a-long-name/page-${"x".repeat(it % 7)}-$it-of-many" }
            browser.pageHealth = PageHealth(emptyList(), listOf("GET /api/info -> 403"), emptyList())

            fixture.run("site_health", mapOf("checks" to "console", "pages" to many.joinToString(",")))

            PageMessage
                .read(fixture.steps.filter { it.action == "site_health: page message" }.map { it.detail.orEmpty() })
                .single()
                .pages shouldBe many
        }

    @Test
    fun `a page that sends a tester who signed in to the sign-in page is not judged as itself`(
        @TempDir folder: Path,
    ) = runTest {
        val saved = Files.writeString(folder.resolve("session.json"), "{}")
        val signedIn =
            RunFunctionFixture(
                AgentTestData.itEmployee,
                contractSite = false,
                savedSession = saved,
                session = { page ->
                    object : BrowserSession by page {
                        override suspend fun navigate(pathOrUrl: String) = page.navigate("https://site.test/auth/login")
                    }
                },
            )
        signedIn.browser.pageHealth = PageHealth(emptyList(), listOf("GET /api/user -> 401"), emptyList())

        val outcome = signedIn.run("site_health", mapOf("checks" to "console", "pages" to "/admin"))

        outcome.judged shouldBe false
        outcome.summary shouldContain "led to the sign-in page"
    }

    private fun facts(vararg overlaps: OverlapFact) =
        PageFacts("Shop", listOf("Shop"), "A shop", "en", emptyList(), emptyList(), emptyList(), overlaps = overlaps.toList())

    @Test
    fun `a control under another one is told only when it still lies there a moment later`() =
        runTest {
            val buy = OverlapFact("Buy", "Search")
            val args = mapOf("checks" to "mobile", "pages" to "/")

            browser.factsInTurn += listOf(facts(buy, OverlapFact("Menu", "Logo")), facts(buy))
            fixture.run("site_health", args).summary shouldBe
                "1 problem(s): /: 'Buy' lies under 'Search' on a 375px screen and cannot be pressed"

            browser.factsInTurn += listOf(facts(buy), facts())
            fixture.run("site_health", args).summary shouldBe "Checked 1 page(s) for mobile: nothing wrong."
        }

    @Test
    fun `what a page says while its menus are opened with its writes held back is not blamed on the site`() =
        runTest {
            val held =
                RunFunctionFixture(
                    AgentTestData.itEmployee,
                    contractSite = false,
                    session = { page ->
                        object : BrowserSession by page {
                            override suspend fun holdWrites(asked: Set<String>): Boolean {
                                page.pageHealth =
                                    PageHealth(
                                        listOf("uncaught: Error: Failed to fetch"),
                                        listOf("POST /graphql -> net::ERR_BLOCKED_BY_CLIENT"),
                                        emptyList(),
                                    )
                                return true
                            }

                            override suspend fun layersOutside() = listOf(LayerFact("Sort", "left", 40))
                        }
                    },
                )

            held.browser.factsInTurn += listOf(facts())

            held.run("site_health", mapOf("checks" to "console,mobile", "pages" to "/")).summary shouldBe
                "1 problem(s): /: what 'Sort' opens begins 40 px outside a 375px screen (left)"
        }

    @Test
    fun `a site that gives phones no width is told once for that, not for what only a narrow window shows`() =
        runTest {
            browser.overflow = 61
            browser.facts = facts().copy(sizedForPhones = false, textOverlaps = listOf(OverlapFact("Powered by", "Help")))

            fixture.run("site_health", mapOf("checks" to "mobile", "pages" to "/a,/b")).summary shouldBe
                "1 problem(s): /a has no viewport tag, so a phone shows it as wide as on a desktop and shrunk"

            browser.overflow = 0
            browser.facts = facts().copy(sizedForPhones = false)
            fixture.run("site_health", mapOf("checks" to "mobile", "pages" to "/a,/b")).status shouldBe ActionStatus.SUCCEEDED
        }

    @Test
    fun `names that lie over the same text in every row of a list are one problem`() =
        runTest {
            val rows =
                facts().copy(
                    textOverlaps =
                        listOf("One", "Two", "Three").map { OverlapFact(it, "0 orders") } + OverlapFact("Tax", "Sum"),
                )
            browser.factsInTurn += listOf(rows, rows)

            fixture.run("site_health", mapOf("checks" to "mobile", "pages" to "/")).summary shouldBe
                "2 problem(s): /: the texts 'One' and '0 orders' lie over each other on a 375px screen, and so in 2 more places; " +
                "/: the texts 'Tax' and 'Sum' lie over each other on a 375px screen"
        }
}
