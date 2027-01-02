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
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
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
    fun `an object's page is opened through no list that is closed to its testers`() {
        val order = Models.page("/orders/{id}", reachableBy = setOf("employee")).copy(table = true)

        fun list(
            address: String,
            role: String,
        ) = Models.page(address, reachableBy = setOf(role)).copy(lists = mapOf("/orders/{id}" to 9))

        of(list("/admin/orders", "employee"), order).shouldBeEmpty()
        of(list("/orders", "manager"), order) shouldContainExactly listOf("/orders")
        of(list("/orders", "manager"), list("/mine", "employee"), order) shouldContainExactly
            listOf("/mine>/orders/*", "/orders", "/mine")
        val asked = Models.model(listOf(list("/admin/orders", "employee"), order), emptyList())
        ListPages.of(asked, AskedArea.of("Test /admin/orders", Models.TARGET)).map { it.open } shouldContain "/admin/orders>/orders/*"
    }

    @Test
    fun `an object's page listed for everyone is opened by those who signed in`() {
        val product = Models.page("/products/{id}", reachableBy = setOf("anonymous", "employee")).copy(table = true)

        fun list(
            address: String,
            vararg roles: String,
        ) = Models.page(address, reachableBy = roles.toSet()).copy(lists = mapOf("/products/{id}" to 9))

        fun product(vararg pages: PageModel) =
            ListPages.of(Models.model(pages.toList(), emptyList())).single { it.urlPattern == "/products/{id}" }
        product(list("/catalog", "anonymous"), product).reachableBy shouldBe setOf("anonymous", "employee")
        // The first page may send them elsewhere: nobody saw them there.
        val seen = product(list("/", "anonymous"), list("/products", "anonymous", "employee"), product)
        seen.open shouldBe "/products>/products/*"
        seen.reachableBy shouldBe setOf("anonymous", "employee")
    }

    @Test
    fun `rows without a table are a list, and the page the owner asked about comes first`() {
        val model = Models.model(listOf(Models.page("/users").copy(table = true), Models.page("/labels").copy(rows = true)), emptyList())

        ListPages.of(model).map { it.open } shouldContainExactly listOf("/users", "/labels")
        ListPages.of(model, AskedArea.of("Test /labels", Models.TARGET)).map { it.open } shouldContainExactly listOf("/labels", "/users")
    }

    @Test
    fun `a page the owner asked about is taken without a recognised list, a page that makes one thing never`() {
        val pages = listOf("/releases", "/about", "/releases/new").map { Models.page(it) }
        val search = Models.page("/tickets/new").copy(table = true)
        val model = Models.model(pages + search, emptyList())

        ListPages.of(model).shouldBeEmpty()
        ListPages.of(model, AskedArea.of("Test /releases", Models.TARGET)).map { it.open } shouldContainExactly listOf("/releases")
    }

    @Test
    fun `of the pages asked about, one with a search goes before a table without anything to choose`() {
        val search = Models.form(ActionKind.SUBMIT, "search", "/admin/repos", Models.field("q", "search"), method = "GET")
        val pages =
            listOf(Models.page("/admin/queues").copy(table = true), Models.page("/admin/repos", search), Models.page("/admin/stats"))

        ListPages.of(Models.model(pages, emptyList()), AskedArea.of("Test /admin", Models.TARGET)).map { it.open } shouldContainExactly
            listOf("/admin/repos", "/admin/queues", "/admin/stats")
    }

    @Test
    fun `a list that was empty is worked where the draft itself fills it`() {
        val model = Models.model(listOf("/plans", "/shop/plans", "/plans/{id}/edit", "/about").map { Models.page(it) }, emptyList())

        ListPages.of(model).shouldBeEmpty()
        ListPages.of(model, filled = setOf("plans")).map { it.open } shouldContainExactly listOf("/plans", "/shop/plans")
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

    @Test
    fun `a list for those who run the site is worked only where the owner gave its address`() {
        val model = Models.model(listOf(Models.page("/admin/users").copy(table = true)), emptyList())

        ListPages.of(model).shouldBeEmpty()
        ListPages.of(model, AskedArea.of("Test the users", Models.TARGET)).shouldBeEmpty()
        ListPages.of(model, AskedArea.of("Test /admin/users", Models.TARGET)).map { it.open } shouldContainExactly listOf("/admin/users")
    }
}
