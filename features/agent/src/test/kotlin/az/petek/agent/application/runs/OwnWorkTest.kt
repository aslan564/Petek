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

import az.petek.browser.domain.StoppedWrite
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Which address and which request belong to one thing alone. */
class OwnWorkTest {
    private val long = "3f2504e0-4f89-41d3-9a0c-0305e82c3301"

    private fun stopped(
        name: String,
        ids: Set<String> = emptySet(),
        byBody: Boolean = false,
    ) = StoppedWrite(name, ids, known = true, byBody = byBody)

    @Test
    fun `a change sent to the thing itself that names something else is not its own`() {
        val view = "https://portal.example/views/3"
        val address = "PATCH https://portal.example/api/views/3"

        fun changes(
            ids: Set<String>,
            besides: Set<Set<String>> = emptySet(),
            vararg typed: String,
        ) = OwnWork.changes(view, stopped(address, ids), besides = besides, typed = typed.toList())
        changes(setOf("3")) shouldBe true
        changes(setOf("77"), emptySet(), "417") shouldBe false
        changes(setOf("3", "9", "12"), besides = setOf(setOf("9", "12"))) shouldBe true
        changes(setOf("3", "12"), besides = setOf(setOf("9", "12"))) shouldBe false
        changes(setOf("3", "9", "12", "77"), besides = setOf(setOf("9", "12"))) shouldBe false
        changes(setOf("3", "417000000"), emptySet(), "417") shouldBe true
        changes(setOf("1417"), emptySet(), "417") shouldBe false
        changes(setOf("7"), emptySet(), "https://gnrv7swb.example.com") shouldBe false
        changes(setOf("gnrv7swb.example.com"), emptySet(), "https://gnrv7swb.example.com") shouldBe true
        OwnWork.changes(view, StoppedWrite("WEBSOCKET https://portal.example/views/3", known = true)) shouldBe false
    }

    @Test
    fun `the last part of an address that names one thing is its id`() {
        OwnWork.idIn("https://portal.example/dashboard/3-my-board") shouldBe "3"
        OwnWork.idIn("https://portal.example/dashboard/3/edit?tab=9#7") shouldBe "3"
        OwnWork.idIn("https://portal.example/record/company/$long") shouldBe long
        OwnWork.idIn("https://portal.example/dashboard/my-board") shouldBe null
        OwnWork.idIn("https://portal.example:8080/") shouldBe null
    }

    @Test
    fun `an address that ends in a part of a thing, or in something without an id, names none`() {
        OwnWork.idIn("https://portal.example/projects/12/boards/my-board") shouldBe null
        OwnWork.idIn("https://portal.example/projects/12/tasks") shouldBe null
        OwnWork.idIn("https://portal.example/w/$long/tasks") shouldBe null
        OwnWork.thingsIn("https://portal.example/projects/12/tasks/7") shouldBe setOf("project 12", "task 7")
        OwnWork.thingsIn("https://portal.example/projects/12/tasks/7", within = true) shouldBe setOf("project 12")
    }

    @Test
    fun `a request takes away a thing alone only when nothing else is named in it`() {
        val work = "https://portal.example/board/3"
        OwnWork.takesAwayAlone(work, stopped("DELETE https://portal.example/api/board/3")) shouldBe true
        OwnWork.takesAwayAlone(work, stopped("DELETE https://portal.example/api/board/3", setOf("3"))) shouldBe true
        OwnWork.takesAwayAlone(work, stopped("DELETE https://portal.example/api/board/3", setOf("4", "5"))) shouldBe false
        OwnWork.takesAwayAlone(work, stopped("DELETE https://elsewhere.test/api/board/3")) shouldBe false
        OwnWork.isAbout("https://app.portal.example/board/3", "DELETE https://api.portal.example/board/3") shouldBe true
        OwnWork.takesAwayAlone(work, StoppedWrite("DELETE https://portal.example/api/board/3", known = false)) shouldBe false
    }

    @Test
    fun `two sites under one ending are not the same site`() {
        for (other in listOf("https://other.example", "https://shop.co.uk", "https://10.0.0.7")) {
            OwnWork.isAbout("https://portal.example/board/3", "DELETE $other/board/3") shouldBe false
        }
        OwnWork.isAbout("https://portal.co.uk/board/3", "DELETE https://shop.co.uk/board/3") shouldBe false
        OwnWork.isAbout("https://portal.co.uk/board/3", "DELETE https://api.portal.co.uk/board/3") shouldBe true
    }

    @Test
    fun `what sends or makes something besides changes more than the thing`() {
        val work = "https://portal.example/record/company/$long"
        val write = stopped("POST https://portal.example/graphql", setOf(long), byBody = true)
        OwnWork.changes(work, write) shouldBe true
        OwnWork.changes(work, write.copy(makes = true)) shouldBe false
        OwnWork.changes(work, write.copy(known = false)) shouldBe false
        OwnWork.changes(work, write.copy(name = "POST https://elsewhere.test/graphql")) shouldBe false
    }

    @Test
    fun `a thing may be called otherwise in the site's requests`() {
        val report = "https://portal.example/report/41-my-report"
        OwnWork.calledIn("/api/sheet") shouldBe "sheet"
        OwnWork.calledIn("/api/boards/create") shouldBe "boards"
        OwnWork.calledIn("/api/board/3") shouldBe null
        OwnWork.calledIn("/") shouldBe null
        OwnWork.isAbout(report, "PUT https://portal.example/api/sheet/41") shouldBe false
        OwnWork.isAbout(report, "PUT https://portal.example/api/sheet/41", called = "sheet") shouldBe true
        OwnWork.isAbout(report, "PUT https://portal.example/api/sheet/42", called = "sheet") shouldBe false
        OwnWork.isAbout(report, "PUT https://portal.example/api/table/41", called = "sheet") shouldBe false
        OwnWork.isAbout(report, "PUT https://portal.example/api/report/41", called = "sheet") shouldBe false
    }

    @Test
    fun `a thing of the same number in another project is another one`() {
        val issue = "https://portal.example/projects/1/issues/3"
        OwnWork.isAbout(issue, "PUT https://portal.example/api/projects/1/issues/3") shouldBe true
        OwnWork.isAbout(issue, "PUT https://portal.example/api/v/2/issues/3") shouldBe true
        OwnWork.isAbout(issue, "PUT https://portal.example/api/issues/3") shouldBe true
        OwnWork.isAbout(issue, "PUT https://portal.example/api/projects/2/issues/3") shouldBe false
        OwnWork.isAbout(issue, "POST https://portal.example/api/projects/2/issues/3/trash") shouldBe false
    }

    @Test
    fun `a thing in another one of its own kind, or under a long id, is known by what it stands in`() {
        val folder = "https://portal.example/folders/1/folders/3"
        OwnWork.isAbout(folder, "PUT https://portal.example/api/folders/3") shouldBe true
        OwnWork.isAbout(folder, "PUT https://portal.example/api/folders/1/folders/3") shouldBe true
        OwnWork.isAbout(folder, "PUT https://portal.example/api/folders/2/folders/3") shouldBe false
        OwnWork.isAbout("https://portal.example/12/issues/3", "PUT https://portal.example/13/issues/3") shouldBe false
        val issue = "https://portal.example/projects/$long/issues/3"
        OwnWork.isAbout(issue, "PUT https://portal.example/api/projects/$long/issues/3") shouldBe true
        OwnWork.isAbout(issue, "PUT https://portal.example/api/projects/${long.replace('3', '4')}/issues/3") shouldBe false
    }

    @Test
    fun `where one address takes all orders a change is known by the only long id it names`() {
        val work = "https://portal.example/record/company/$long"
        val address = "POST https://portal.example/graphql"
        OwnWork.changes(work, stopped(address, setOf(long), byBody = true)) shouldBe true
        OwnWork.changes(work, stopped(address, setOf(long, long.replace('3', '4')), byBody = true)) shouldBe false
        OwnWork.changes(work, stopped(address, emptySet(), byBody = true)) shouldBe false
        OwnWork.takesAwayAlone(work, stopped(address, setOf(long), byBody = true)) shouldBe false
        OwnWork.changes("https://portal.example/board/3", stopped(address, setOf("3"), byBody = true)) shouldBe false
    }

    @Test
    fun `a request is about a thing only when its address ends in it`() {
        val board = "https://portal.example/dashboard/3-my-board"
        val own =
            listOf(
                "PUT https://portal.example/api/dashboard/3",
                "DELETE https://portal.example/api/dashboards/3",
                "POST https://portal.example/api/dashboard/3/trash",
            )
        val others =
            listOf(
                "PUT https://portal.example/api/sheet/3",
                "PUT https://portal.example/api/dashboard/31",
                "DELETE https://portal.example/api/dashboard",
            ) +
                listOf(
                    "POST https://portal.example/api/dashboard/delete",
                    "PUT https://portal.example/api/dashboard/3/cards",
                    "DELETE https://portal.example/3",
                )
        for (write in own) withClue(write) { OwnWork.isAbout(board, write) shouldBe true }
        for (write in others) withClue(write) { OwnWork.isAbout(board, write) shouldBe false }

        val company = "https://portal.example/record/company/$long"
        OwnWork.isAbout(company, "DELETE https://portal.example/rest/companies/$long") shouldBe true
        OwnWork.isAbout(company, "DELETE https://portal.example/rest/companies") shouldBe false
        OwnWork.isAbout("https://portal.example/my-board", "DELETE https://portal.example/my-board") shouldBe false
    }
}
