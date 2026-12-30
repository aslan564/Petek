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
import az.petek.explorer.domain.ExplorationId
import az.petek.explorer.domain.FieldModel
import az.petek.explorer.domain.PageModel
import az.petek.explorer.support.Models
import az.petek.explorer.testing.InMemoryExplorationRepository
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** `record_checks` in a draft: one step per kind of record a tester may make. */
class RecordStepsTest {
    private val known =
        setOf("login", "register_owner", "seed_company", "register_and_login", "site_health", "page_checks", "direct_url") +
            setOf(
                "empty_form",
                "search_form",
                "double_click",
                "edit_form",
                "wrong_login",
                "form_trials",
                "record_checks",
                "list_checks",
                "basket_checks",
                "form_parts",
            )
    private val manager = setOf("manager")

    private fun records(
        pages: List<PageModel>,
        readOnly: Boolean = false,
        asks: String? = null,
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
        val request = ScenarioRequest(ExplorationId("exp_1"), null, 8, false).copy(readOnly = readOnly, instructions = asks)
        val campaign = useCase.compose(Models.model(pages = listOf(Models.page("/")) + pages, actions = emptyList()), request).campaign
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
    fun `one form that makes the same thing in many places gets one step, a form of another thing its own`() {
        val made = listOf("/files/_new/main", "/files/_new/draft/docs", "/notes/new", "/labels/new")

        records(
            made.map { Models.page(it, create("save", it), reachableBy = manager) },
        ).map { it.args["page"] } shouldContainExactlyInAnyOrder
            listOf("/files/_new/main", "/notes/new", "/labels/new")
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
    fun `a record of the pages for those who run the site is made only where the owner asked for them, and never by a visitor`() {
        val groups = Models.page("/admin/groups", create("add", "/admin/groups"), reachableBy = manager)
        val open = Models.page("/admin/tags", create("tag", "/admin/tags"), reachableBy = setOf("anonymous"))

        records(listOf(groups, open)).shouldBeEmpty()
        records(listOf(groups, open), asks = "Test /admin").map { it.args["page"] } shouldContainExactly listOf("/admin/groups")
    }

    @Test
    fun `a rule kept in the settings is a record where the owner asked for that address, what is set already is not`() {
        fun rule(
            path: String,
            vararg fields: FieldModel,
        ) = Models.page(path, Models.form(ActionKind.UPDATE, "save", path, *fields), reachableBy = manager)
        val pattern = Models.field("pattern", required = true)
        val pages =
            listOf(
                rule("/shop/settings/tags", pattern),
                rule("/shop/settings/general", pattern, Models.field("motto").copy(prefilled = true)),
                rule("/shop/settings/keys", pattern),
                rule("/shop/settings", pattern),
            )

        records(pages).shouldBeEmpty()
        records(pages, asks = "Test /shop/settings").map { it.args["page"] } shouldContainExactly listOf("/shop/settings/tags")
    }

    @Test
    fun `at most five kinds of records are followed, and none on a site that is only looked at`() {
        val pages = (1..9).map { Models.page("/kind$it/new", create("save$it", "/kind$it"), reachableBy = manager) }

        records(pages).size shouldBe 5
        records(pages, readOnly = true).shouldBeEmpty()
    }
}
