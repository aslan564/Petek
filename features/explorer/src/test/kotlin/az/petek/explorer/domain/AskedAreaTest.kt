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

package az.petek.explorer.domain

import az.petek.explorer.support.Models
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.net.URI

/** What the owner's instructions ask about, and how surely a page or an action is part of it. */
class AskedAreaTest {
    private fun area(instructions: String) = AskedArea.of(instructions, Models.TARGET)

    @Test
    fun `addresses are read as paths and as links, on this site only`() {
        area(
            "Test /team/board/labels, https://portal.test/help and https://other.test/tasks (see /groups/7).",
        ).links shouldContainExactlyInAnyOrder
            listOf("/team/board/labels", "/help", "/groups/7").map { URI("https://portal.test$it") }
    }

    @Test
    fun `an address covers itself and what is below it, an object's page by its pattern, the first page alone`() {
        val area = area("Look at /tasks and at /groups/7")

        listOf("/tasks", "/tasks/{id}", "/groups/{id}", "/groups/{id}/members").forEach { withClue(it) { area.covers(it) shouldBe true } }
        listOf("/", "/tasksheet", "/groups").forEach { withClue(it) { area.covers(it) shouldBe false } }
        area("Begin at https://portal.test/").let {
            it.covers("/") shouldBe true
            it.covers("/tasks") shouldBe false
        }
    }

    @Test
    fun `what is to be left alone is no part of it, in every language a brief is written in`() {
        listOf(
            "Test the labels. Invoices are outside this area.",
            "Test the labels. Do not touch the invoices at /invoices!",
            "Test the labels except invoices",
            "Labels yoxla. Invoices bölməsinə toxunma.",
            "Проверь labels, кроме invoices",
        ).forEach {
            withClue(it) {
                area(it).run {
                    words shouldContain "labels"
                    words shouldNotContain "invoices"
                    links.size shouldBe 0
                }
            }
        }
    }

    @Test
    fun `a word on most pages, or one that only says what is done, counts only when there is no better one`() {
        val pages = listOf("/portal/labels", "/portal/tasks", "/portal/invoices", "/portal/groups", "/portal/edit").map { Models.page(it) }
        val model = Models.model(pages, emptyList())

        area("In portal create and edit labels").within(model).words shouldContainExactly setOf("labels")
        area("In portal create and edit").within(model).words shouldContain "portal"
    }

    @Test
    fun `an address says more than a name, a name more than the page's words`() {
        val form = Models.form(ActionKind.CREATE, "add", "/labels", Models.field("name"))
        val labels = Models.page("/labels", form)
        val tasks = Models.page("/tasks", title = "Labels of tasks")
        val add = Models.action("add", ActionKind.CREATE, "/labels")

        area("/labels").of(add, labels) shouldBe Asked.BY_ADDRESS
        area("labels").of(add, labels) shouldBe Asked.BY_WORD
        area("labels").of(Models.action("add-labels", ActionKind.CREATE, "/tasks"), Models.page("/tasks")) shouldBe Asked.BY_NAME
        area("labels").of(tasks) shouldBe Asked.BY_WORD
        area("invoices").of(form, labels) shouldBe Asked.NO
    }
}
