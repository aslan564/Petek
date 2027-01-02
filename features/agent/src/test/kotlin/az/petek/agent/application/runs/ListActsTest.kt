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

import az.petek.browser.domain.ListFacts
import az.petek.browser.domain.ListLink
import az.petek.browser.domain.ListRow
import az.petek.browser.domain.ListWay
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ListActsTest {
    private fun opened(
        here: String,
        vararg links: Pair<String, String>,
    ): String? {
        val rows =
            links.map { (text, address) ->
                ListRow(address, "$text Night job", leaves = listOf(text), links = listOf(ListLink("a", text, address)))
            }
        return ListActs.opening(rows, here)?.second?.address
    }

    @Test
    fun `a link that may do something to its row is never opened`() {
        val acting =
            listOf(
                "/jobs/trigger?id=7",
                "/jobs/trigger/7",
                "/jobs/7/trigger",
                "/jobs/promote?id=7",
                "/jobs/approve?job_id=7",
                "/jobs?trigger=7",
            )
        for (address in acting) {
            withClue(address) {
                opened(
                    "/jobs",
                    address.substringAfterLast("jobs").trim('/', '?').substringBefore('?') to address,
                ) shouldBe
                    null
            }
        }
        opened("/jobs", "Trigger" to "/jobs/trigger?id=7", "Trigger" to "/jobs/trigger?id=8", "Promote" to "/jobs/promote?id=9") shouldBe
            null
    }

    @Test
    fun `the page of a thing is opened`() {
        for (address in listOf("/jobs/7", "/job/7", "/jobs/view?id=7", "/jobs/nightly", "/jobs/7/details")) {
            withClue(address) { opened("/jobs", "Nightly" to address) shouldBe address }
        }
    }

    private fun left(vararg ways: ListWay): List<String> =
        ListActs.without(ListFacts("list", emptyList(), chips = ways.toList()), "/tasks?state=open").chips.map { it.address }

    @Test
    fun `a link in a row that does something to its thing is no filter`() {
        val deeds =
            listOf("Complete" to "?complete=12", "x" to "?toggle=7", "Refund" to "?refund=9", "Star" to "?mark=5", "Done" to "?id=3")
        left(*deeds.map { (label, query) -> ListWay(label, "/tasks$query") }.toTypedArray()) shouldBe emptyList()
        left(ListWay("urgent", "/tasks?labels=3"), ListWay("Done", "/tasks?state=done")) shouldBe
            listOf("/tasks?labels=3", "/tasks?state=done")
    }

    @Test
    fun `a sorting that does something besides is a deed`() {
        for (deed in listOf("/tasks?sort=name&archive=1", "/tasks?order_id=55&cancel=1", "/tasks?sort=name&toggle=3")) {
            withClue(deed) { ListActs.leadsToDeed(deed, "/tasks") shouldBe true }
        }
        ListActs.leadsToDeed("/tasks?q=&type=all&sort=oldest&state=open", "/tasks") shouldBe false
    }

    @Test
    fun `an address that may do something by only being opened is known by its parts`() {
        val acting =
            listOf(
                "/tasks/5/complete",
                "/tasks/5/refund",
                "/tasks/5/save",
                "/tasks/5/frobnicate",
                "/tasks/trigger/5",
                "/tasks/delete",
                "/tasks/archive/5",
                "/tasks?do=complete",
                "/tasks?toggle=7",
                "/tasks?delete=7",
                "/tasks?sort=name&archive=1",
            )
        for (address in acting) withClue(address) { ListActs.asksForDeed(address, "/tasks") shouldBe true }
        ListActs.asksForDeed("/tasks/5/archive", "/tasks/archive") shouldBe true
        ListActs.asksForDeed("/tasks/archive/5", "/tasks/archive") shouldBe true
        ListActs.asksForDeed("/jobs/trigger/5", "/jobs/trigger") shouldBe true
        ListActs.asksForDeed("/tasks/promote?id=5", "/tasks") shouldBe true
        ListActs.asksForDeed("/r?to=%2Ftasks%2F5%2Fcomplete", "/tasks") shouldBe true
        ListActs.asksForDeed("/tasks/5/complete?next=a|b", "/tasks") shouldBe true
        withClue("a chain of addresses ends") { ListActs.asksForDeed("/x" + "?a=/".repeat(20_000), "/tasks") shouldBe true }
        ListActs.asksForDeed("/orders/5/delete", "/orders/delete") shouldBe true
        ListActs.asksForDeed("http://site.test/tasks/5/complete", "http://site.test/tasks/5") shouldBe true
    }

    @Test
    fun `an address that shows the page otherwise, or another page, is opened`() {
        val showing =
            listOf(
                "/tasks",
                "/tasks?status=done",
                "/tasks?state=archived&page=2",
                "/tasks?q=delete",
                "/tasks/5",
                "/tasks/5/details",
                "/tasks?id=5",
                "/tasks?price_min=100",
                "/login?next=/tasks",
                "/search?q=anna",
                "/reports",
                "/",
            )
        for (address in showing) withClue(address) { ListActs.asksForDeed(address, "/tasks") shouldBe false }
        ListActs.asksForDeed("/tasks/archive?page=2", "/tasks/archive") shouldBe false
    }
}
