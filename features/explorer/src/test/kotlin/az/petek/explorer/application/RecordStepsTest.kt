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

import az.petek.campaign.domain.DefaultCampaignValidator
import az.petek.campaign.domain.DefaultTemplateRenderer
import az.petek.campaign.domain.StepAction
import az.petek.core.testing.FakeHarnessClock
import az.petek.core.testing.SequentialIdGenerator
import az.petek.explorer.domain.ActionKind
import az.petek.explorer.domain.ActionModel
import az.petek.explorer.domain.ExplorationId
import az.petek.explorer.domain.PageModel
import az.petek.explorer.support.Models
import az.petek.explorer.testing.InMemoryExplorationRepository
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.net.URI

/** `record_checks` in a draft: one step per kind of record a tester may make. */
class RecordStepsTest {
    private val known =
        setOf("login", "register_owner", "seed_company", "register_and_login", "site_health", "page_checks", "direct_url") +
            setOf("empty_form", "search_form", "double_click", "edit_form", "wrong_login", "form_trials", "record_checks")
    private val manager = setOf("manager")

    private fun records(
        pages: List<PageModel>,
        readOnly: Boolean = false,
        actions: List<ActionModel> = emptyList(),
        target: String = "https://portal.test",
    ): List<StepAction.Run> {
        val validator = DefaultCampaignValidator(DefaultTemplateRenderer())
        val useCase =
            GenerateScenarioUseCase(
                validator,
                DefaultTemplateRenderer(),
                known,
                InMemoryExplorationRepository(),
                FakeHarnessClock(),
                SequentialIdGenerator(),
            )
        val model = Models.model(pages = listOf(Models.page("/")) + pages, actions = actions).copy(target = URI(target))
        val request = ScenarioRequest(ExplorationId("exp_1"), null, 8, false).copy(readOnly = readOnly)
        val campaign = useCase.compose(model, request).campaign
        validator.validate(campaign, known).shouldBeEmpty()
        return campaign.steps.mapNotNull { it.action as? StepAction.Run }.filter { it.function == "record_checks" }
    }

    private fun create(
        button: String,
        path: String?,
        field: String = "name",
    ) = Models.form(ActionKind.CREATE, button, path, Models.field(field))

    @Test
    fun `a form for a new record gets one step, however many pages show it, with the page that lists such records`() {
        val made = create("save", "/items")
        val steps =
            records(
                listOf(
                    Models.page("/items/new", made, reachableBy = manager),
                    Models.page("/start", made, reachableBy = manager),
                    Models.page("/items", reachableBy = manager),
                ),
            )

        steps.map { it.args } shouldContainExactly
            listOf(mapOf("page" to "/items/new", "submit" to "[data-testid=\"save\"]", "list" to "/items"))
    }

    @Test
    fun `a form behind a button is opened by it`() {
        val form = create("save", null).copy(opener = "#add")

        records(listOf(Models.page("/notes", form, reachableBy = manager))).single().args["page"] shouldBe "/notes press #add"
    }

    @Test
    fun `forms that change something, sign in, search, or are about people, money and connections get none`() {
        val pages =
            listOf(
                Models.page("/brands/oak", Models.form(ActionKind.UPDATE, "save", "/brands", Models.field("name")), reachableBy = manager),
                Models.page("/users/new", create("user", "/users"), reachableBy = manager),
                Models.page("/payments/new", create("pay", "/payments"), reachableBy = manager),
                Models.page("/hooks/new", create("hook", "/hooks"), reachableBy = manager),
                Models.page("/admin/items", create("adm", "/admin/items"), reachableBy = manager),
                Models.page("/contacts", create("mail", "/contacts", field = "email"), reachableBy = manager),
                Models.page(
                    "/keys/new",
                    Models.form(ActionKind.CREATE, "key", "/keys", Models.field("name"), Models.field("secret", "password")),
                    reachableBy = manager,
                ),
            )

        records(pages).shouldBeEmpty()
    }

    @Test
    fun `at most five kinds of records are followed, and none on a site that is only looked at`() {
        val pages = (1..9).map { Models.page("/kind$it/new", create("save$it", "/kind$it"), reachableBy = manager) }

        records(pages).size shouldBe 5
        records(pages, readOnly = true).shouldBeEmpty()
    }

    @Test
    fun `a page or a button that sends money, a message or an invitation gets none, in four languages`() {
        val forms =
            listOf("/transfer", "/pay", "/contact-us", "/pul-kocurme", "/приглашения/new").map { it to "Go" } +
                listOf("Send money", "Pay", "Buy now", "Send message", "Send invitation", "Contact us").map { "/team" to it } +
                listOf("Pul köçür", "Dəvət et", "Mesaj yaz", "Пригласить", "Оплатить", "Написать сообщение", "Davet et", "Satın al")
                    .map { "/team" to it }

        forms.forEach { (path, name) ->
            val page = Models.page(path, create("go", path), reachableBy = manager)
            withClue("$path: $name") {
                records(listOf(page), actions = listOf(Models.action("go", ActionKind.CREATE, path, name = name))).shouldBeEmpty()
            }
        }
    }

    @Test
    fun `forms of an app whose addresses are all alike are told apart by their fields`() {
        val pages =
            listOf(
                Models.page("/#/projects", create("add-project", "/", "project"), reachableBy = manager),
                Models.page("/#/labels", create("add-label", "/", "label"), reachableBy = manager),
            )

        records(pages).size shouldBe 2
    }

    @Test
    fun `one form in many places takes one step, and a record with a list of its own comes first`() {
        val fields = listOf("path", "content", "note", "branch").map { Models.field(it) }.toTypedArray()

        fun file(place: String) =
            Models.page(
                "/x/y/$place",
                Models.form(ActionKind.CREATE, "commit", "/x/y/$place", *fields),
                reachableBy = manager,
            )
        val pages =
            listOf("_new/main", "_new/docs/owners", "_new/main/docs/list.md", "_put/main").map(::file) +
                Models.page("/x/y/releases", reachableBy = manager) +
                Models.page("/x/y/releases/new", create("release", "/x/y/releases", "title"), reachableBy = manager)

        records(pages, target = "https://portal.test/x/y").map { it.args["page"] } shouldContainExactly
            listOf("/x/y/releases/new", "/x/y/_new/main", "/x/y/_put/main")
    }

    @Test
    fun `a form whose fields are mixed up with another's gets none`() {
        fun plain(button: String) =
            create(button, "/$button").let { form -> form.copy(fields = form.fields.map { it.copy(selector = "input[type=\"text\"]") }) }

        records(listOf(Models.page("/items/new", plain("one"), plain("two"), reachableBy = manager))).shouldBeEmpty()
    }
}
