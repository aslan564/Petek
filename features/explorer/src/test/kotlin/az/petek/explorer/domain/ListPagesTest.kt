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
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import org.junit.jupiter.api.Test

/** Which pages get a `list_checks` step in a draft. */
class ListPagesTest {
    private fun of(vararg pages: PageModel) = ListPages.of(Models.model(pages.toList(), emptyList())).map { it.open }

    @Test
    fun `a page that lists objects, has a table or whose objects have pages of their own is a list`() {
        val filter = Models.form(ActionKind.SUBMIT, "show", "/orders", Models.field("status", "select"), method = "GET")
        of(
            Models.page("/about"),
            Models.page("/news").copy(lists = mapOf("/news/{id}" to 4)),
            Models.page("/tickets"),
            Models.page("/tickets/{id}"),
            Models.page("/orders", filter).copy(table = true),
            Models.page("/users").copy(table = true),
        ) shouldContainExactly listOf("/orders", "/users", "/news", "/tickets")
    }

    @Test
    fun `a page with a button that sorts is a list, whatever its entries are built of`() {
        val pages = listOf(Models.page("/about"), Models.page("/milestones"), Models.page("/users").copy(table = true))
        val sort = Models.action("sort", ActionKind.OTHER, "/milestones", name = "Sort")

        ListPages.of(Models.model(pages, listOf(sort))).map { it.open } shouldContainExactly listOf("/milestones", "/users")
    }

    @Test
    fun `an object's page is taken through the list that leads to it, once for all objects`() {
        val project = Models.page("/projects/{id}").copy(table = true)

        of(project).shouldBeEmpty()
        of(Models.page("/projects").copy(lists = mapOf("/projects/{id}" to 9)), project) shouldContainExactly
            listOf("/projects>/projects/*", "/projects")
    }

    @Test
    fun `a big site gets a few of them`() {
        of(*Array(30) { Models.page("/list$it").copy(table = true) }) shouldHaveSize ListPages.MAX
    }

    @Test
    fun `words that only hold a word of sorting make no list`() {
        listOf("Order now", "My orders", "Pre-order", "Border colour", "Resort map").forEach { name ->
            withButton(name) shouldHaveSize 0
        }
        listOf("Order by price", "Sort order", "Sorted by date", "Filters", "Sırala", "Сортировка", "Filtrele").forEach { name ->
            withButton(name) shouldHaveSize 1
        }
    }

    private fun withButton(name: String) =
        ListPages.of(Models.model(listOf(Models.page("/about")), listOf(Models.action("go", ActionKind.OTHER, "/about", name = name))))
}
