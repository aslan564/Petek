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

import az.petek.browser.domain.PageHealth
import az.petek.core.security.TargetPolicy
import az.petek.core.testing.SequentialIdGenerator
import az.petek.evidence.testing.InMemoryArtifactStore
import az.petek.explorer.domain.ExplorationBudget
import az.petek.explorer.domain.ExplorationEvent
import az.petek.explorer.domain.ExplorationObserver
import az.petek.explorer.domain.ExplorationPhase
import az.petek.explorer.domain.ExplorationRequest
import az.petek.explorer.domain.FindingKind
import az.petek.explorer.domain.Severity
import az.petek.explorer.support.FakeSite
import az.petek.explorer.testing.InMemoryExplorationRepository
import az.petek.llm.testing.ScriptedLlmClient
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.jupiter.api.Test
import java.net.URI

/** What a whole exploration counts once: a message many pages share, and a page within the limit of one command. */
class WholeExplorationTest {
    private val target = URI("https://portal.test")
    private val site = FakeSite(target)
    private val repository = InMemoryExplorationRepository()
    private val events = mutableListOf<ExplorationEvent>()
    private val llm =
        ScriptedLlmClient {
            buildJsonObject {
                put("purpose", "A page")
                putJsonArray("actions") {}
                putJsonArray("unknowns") {}
            }
        }
    private val useCase =
        ExploreSiteUseCase(
            site.factory(),
            llm,
            InMemoryArtifactStore(),
            repository,
            site.clock,
            SequentialIdGenerator(),
            TargetPolicy(emptySet(), allowProduction = false),
        )

    private suspend fun explore(
        budget: ExplorationBudget = ExplorationBudget(),
        roles: List<String> = emptyList(),
        path: String = "",
        asks: String? = null,
    ) = useCase.execute(
        ExplorationRequest(
            URI("$target$path"),
            budget = budget,
            instructions = asks,
            phases = setOf(ExplorationPhase.ANONYMOUS, ExplorationPhase.ROLE_BASED),
        ),
        roles.associateWith { site.session(it) },
        observer = ExplorationObserver { events += it },
    )

    private fun limit(pages: Int) = ExplorationBudget(maxPages = pages, wholeRun = true)

    private fun health(
        console: List<String> = emptyList(),
        failed: List<String> = emptyList(),
    ) = PageHealth(console, failed, emptyList())

    @Test
    fun `a message every page repeats is one finding that names all its pages, whoever saw it`() =
        runTest {
            fun version(at: Int) =
                health(
                    listOf("Refused to run an inline handler (https://portal.test/app.js?v=$at:$at:7)"),
                    listOf("GET /api/setting/version-info -> 403"),
                )
            site.page("/", "Home", health = version(1)) {
                link("A", "/a")
                link("B", "/b")
            }
            site.page("/a", "A", health = version(2))
            site.page("/b", "B", health = version(3))

            val result = explore(roles = listOf("admin"))

            val told = result.findings.filter { it.kind == FindingKind.CONSOLE_ERROR || it.kind == FindingKind.FAILED_REQUEST }
            told.map { it.kind } shouldContainExactly listOf(FindingKind.CONSOLE_ERROR, FindingKind.FAILED_REQUEST)
            told.forEach { it.pages shouldContainExactly listOf("", "/a", "/b").map { path -> "$target${path.ifEmpty { "/" }}" } }
            repository.findings(result.record.id) shouldBe result.findings
            result.record.summary!!
                .counts.findings shouldBe result.findings.size
            // Whoever follows the exploration live hears the message at once, and at the end on how many pages it was.
            events.filterIsInstance<ExplorationEvent.FindingRecorded>().last { it.finding.id == told[0].id }.finding shouldBe told[0]
        }

    @Test
    fun `different messages of one page are different findings, each as grave as it is`() =
        runTest {
            site.page("/", "Home", health = health(failed = listOf("GET /api/news -> 500", "GET /img/a.png -> 404")))

            val told = explore().findings.filter { it.kind == FindingKind.FAILED_REQUEST }

            told.map { it.severity } shouldContainExactly listOf(Severity.HIGH, Severity.MEDIUM)
            told.forEach { it.otherPages shouldBe emptyList() }
        }

    /** A home page with [open] pages for everyone and [closed] ones only `admin` sees linked. */
    private fun portal(
        open: Int,
        closed: Int,
    ) {
        fun FakeSite.PageBuilder.links(
            kind: String,
            count: Int,
        ) = (1..count).forEach { link("$kind $it", "/$kind-${'a' + it}") }
        site.page("/", "Home") { links("open", open) }
        site.page("/", "Home", view = "admin") {
            links("open", open)
            links("closed", closed)
        }
        (1..open).forEach { site.page("/open-${'a' + it}", "Open $it") }
        (1..closed).forEach { site.page("/closed-${'a' + it}", "Closed $it") }
    }

    @Test
    fun `the limit of a whole run holds for the visitor and the roles together, and each gets a share`() =
        runTest {
            portal(open = 9, closed = 9)

            val result = explore(limit(6), listOf("admin"))

            val pages = result.model.pages.map { it.urlPattern }
            pages.size shouldBe 6
            pages.count { it.startsWith("/open") } shouldBe 2
            pages.count { it.startsWith("/closed") } shouldBe 3
            result.record.summary!!.pageBudgetReached shouldBe true
            // Seven open and six closed ones were found and nobody read them.
            result.record.summary.pagesUnread shouldBe 13
            result.model.partial shouldBe true
            // A page the visitor read is looked at by the role too: what each is offered there is compared, at no cost.
            result.model.pageByPattern("/")!!.reachableBy shouldBe setOf("anonymous", "admin")
        }

    @Test
    fun `what one pass leaves of the limit the others read, and a site within it is read whole`() =
        runTest {
            portal(open = 9, closed = 0)

            explore(limit(8), listOf("admin")).model.pages.size shouldBe 8
            explore(limit(8)).model.pages.size shouldBe 8
            val whole = explore(limit(10), listOf("admin"))
            whole.model.pages.size shouldBe 10
            whole.model.partial shouldBe false
        }

    @Test
    fun `with a deep target every pass reads the target's own pages before the applications next to it`() =
        runTest {
            site.page("/shop", "Shop") {
                link("Apps", "/apps")
                link("Bank", "/bank")
                link("Tea", "/shop/tea")
            }
            site.page("/shop", "Shop", view = "admin") {
                link("Apps", "/apps")
                link("Tea", "/shop/tea")
                link("Stock", "/shop/stock")
                link("Staff", "/shop/staff")
            }
            listOf("/apps", "/bank", "/shop/tea", "/shop/stock", "/shop/staff").forEach { site.page(it, it) }

            explore(limit(4), listOf("admin"), "/shop").model.pages.map { it.urlPattern } shouldContainExactlyInAnyOrder
                listOf("/shop", "/shop/tea", "/shop/stock", "/shop/staff")
            explore(limit(6), listOf("admin"), "/shop").model.pages.size shouldBe 6
        }

    @Test
    fun `the pages the owner asked about are read before any other, whichever role is shown them`() =
        runTest {
            site.page("/", "Home") { (1..9).forEach { link("Open $it", "/open-${'a' + it}") } }
            site.page("/", "Home", view = "admin") {
                (1..9).forEach { link("Open $it", "/open-${'a' + it}") }
                link("Stock", "/stock")
            }
            (1..9).forEach { site.page("/open-${'a' + it}", "Open $it") }
            site.page("/stock", "Stock", view = "admin") { (1..5).forEach { link("Part $it", "/stock/part-${'a' + it}") } }
            (1..5).forEach { site.page("/stock/part-${'a' + it}", "Part $it", view = "admin") }

            val model = explore(limit(9), listOf("admin", "clerk"), asks = "Test only the stock.\n- /stock: open it").model

            model.pages.count { it.urlPattern.startsWith("/stock") } shouldBe 6
            model.pages.size shouldBe 9
        }

    @Test
    fun `a form behind a button of a page for those who run the site is learned only where the owner asked for it`() =
        runTest {
            site.page("/", "Home", view = "admin") { link("Groups", "/admin/groups") }
            site.page("/", "Home")
            site.page("/admin/groups", "Groups", view = "admin") { button("Create a group", "make") }
            site.page("/making", "Groups") {
                form("/groups") {
                    field("Name", "name", "text", testId = "name")
                    submit("Add", testId = "add")
                }
            }
            site.opens += "[data-testid=\"make\"]" to "/making"

            suspend fun forms(asks: String?) = explore(roles = listOf("admin"), asks = asks).model.pageByPattern("/admin/groups")!!.forms

            forms(null) shouldBe emptyList()
            forms("Test /admin/groups").map { it.opener } shouldContainExactly listOf("[data-testid=\"make\"]")
        }

    @Test
    fun `a page the site sends to past the limit is not learned`() =
        runTest {
            site.page("/", "Home") { link("Old", "/old") }
            site.page("/old", "Old")
            site.page("/", "Home", view = "admin") {
                link("Own", "/own")
                link("Old", "/old")
            }
            site.page("/own", "Own", view = "admin")
            site.redirect("/old", "/new", view = "admin")
            site.page("/new", "New")

            val result = explore(limit(3), listOf("admin"))

            result.model.pages.map { it.urlPattern } shouldContainExactlyInAnyOrder listOf("/", "/old", "/own")
            result.record.summary!!.pageBudgetReached shouldBe true
        }

    @Test
    fun `a form one role finds open and another behind a button keeps its trials and says who sees which`() =
        runTest {
            site.page("/", "Bills") {
                form("/pay") {
                    field("Sum", "sum", "number", testId = "sum")
                    submit("Confirm", testId = "confirm")
                }
            }
            site.page("/", "Bills", view = "admin") { button("Pay", "pay") }
            site.page("/paying", "Bills") {
                button("Pay", "pay")
                form("/pay") {
                    field("Sum", "sum", "number", testId = "sum")
                    submit("Confirm", testId = "confirm")
                }
            }
            site.opens += "[data-testid=\"pay\"]" to "/paying"

            val forms = explore(roles = listOf("admin")).model.pageByPattern("/")!!.forms

            forms.map { it.opener to it.seenBy } shouldContainExactly
                listOf(null to setOf("anonymous"), "[data-testid=\"pay\"]" to setOf("admin"))
        }
}
