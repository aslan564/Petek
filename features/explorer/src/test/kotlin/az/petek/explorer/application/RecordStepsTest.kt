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
import az.petek.explorer.domain.FieldModel
import az.petek.explorer.domain.NewRecordForms
import az.petek.explorer.domain.PageModel
import az.petek.explorer.support.Models
import az.petek.explorer.testing.InMemoryExplorationRepository
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.net.URI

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
                "control_checks",
                "markup_form",
            )
    private val manager = setOf("manager")

    private fun records(
        pages: List<PageModel>,
        readOnly: Boolean = false,
        asks: String? = null,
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
        val request = ScenarioRequest(ExplorationId("exp_1"), null, 8, false).copy(readOnly = readOnly, instructions = asks)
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
        val pattern = Models.field("pattern", required = true)
        // Whether the button of the form was taken for one that makes ("Protect tag") or for one that saves ("Save rule").
        listOf(ActionKind.UPDATE, ActionKind.CREATE).forEach { kind ->
            fun rule(
                path: String,
                vararg fields: FieldModel,
            ) = Models.page(path, Models.form(kind, "save", path, *fields), reachableBy = manager)
            val pages =
                listOf(
                    rule("/shop/settings/tags", pattern),
                    rule("/shop/settings/general", pattern, Models.field("motto").copy(prefilled = true)),
                    rule("/shop/settings/keys", pattern),
                    rule("/shop/settings", pattern),
                )

            withClue(kind) {
                records(pages).shouldBeEmpty()
                records(pages, asks = "Test /shop/settings").map { it.args["page"] } shouldContainExactly listOf("/shop/settings/tags")
            }
        }
    }

    @Test
    fun `a form of the settings that makes a key, takes an account, decides or sets something gets no record, whatever its kind`() {
        listOf(
            Triple("/shop/settings/api", "Create token", "Name"),
            Triple("/shop/settings/integrity", "Generate API key", "Label"),
            Triple("/shop/settings/integrity", "Token yarat", "Etiket"),
            Triple("/shop/settings/developer", "Save", "Tag"),
            Triple("/shop/settings/bank-accounts", "Add account", "Account holder name"),
            Triple("/shop/settings/payouts", "Save", "Holder name"),
            Triple("/shop/settings/cards", "Add card", "Name on card"),
            Triple("/shop/settings/tags", "Approve", "Tag"),
            Triple("/shop/settings/saml", "Save", "Issuer"),
            Triple("/shop/settings/authentication", "Save rule", "Issuer"),
            Triple("/shop/settings/apikeys", "Generate", "Label"),
            Triple("/shop/settings/deployKeys", "Save", "Title pattern"),
            Triple("/shop/settings/app-passwords/new", "Create", "Label"),
            Triple("/shop/settings/integrity", "Generate key", "Label"),
            Triple("/shop/settings/integrity", "Connect", "Name"),
            Triple("/shop/settings/integrity", "Save", "Name"),
            Triple("/shop/settings/labels", "Generate key", "Label"),
            Triple("/shop/settings/firewall", "Add rule", "Rule name"),
            Triple("/shop/settings/ip-allowlist", "Add rule", "Name"),
            Triple("/shop/settings/accessRules", "Save rule", "Name"),
            Triple("/shop/settings/allow-list", "Add rule", "Name"),
            Triple("/shop/settings/blockList", "Add rule", "Name"),
            Triple("/shop/settings/automations", "Add rule", "Name"),
            Triple("/shop/settings/tag-manager", "Save", "Container"),
        ).forEach { (path, button, label) ->
            listOf(ActionKind.UPDATE, ActionKind.CREATE).forEach { kind ->
                withClue("$path, $button, $kind") { settingsForm(kind, path, button, label).shouldBeEmpty() }
            }
        }
        settingsForm(ActionKind.CREATE, "/shop/settings/general", "Save", "Site title").shouldBeEmpty()
        listOf("Save rule" to "Name", "Создать метку" to "Name", "Save" to "Name pattern").forEach { (button, label) ->
            withClue(button) { settingsForm(ActionKind.CREATE, "/shop/settings/branches/edit", button, label).size shouldBe 1 }
        }
        settingsForm(ActionKind.UPDATE, "/shop/settings/labels", "Save", "Name").size shouldBe 1
        settingsForm(ActionKind.CREATE, "/shop/settings/rules", "Save", "Name").size shouldBe 1
    }

    private fun settingsForm(
        kind: ActionKind,
        path: String,
        button: String,
        label: String,
    ) = records(
        listOf(
            Models.page(
                path,
                Models.form(kind, "save", path, Models.field("name", required = true).copy(label = label)),
                reachableBy = manager,
            ),
        ),
        asks = "Test /shop/settings",
        actions = listOf(Models.action("save", kind, path, name = button)),
    )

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

    private fun one(
        path: String,
        button: String,
        vararg fields: String,
        action: String? = "/api/things",
    ) = records(
        listOf(
            Models.page(
                path,
                Models.form(ActionKind.CREATE, "go", action, *fields.map { Models.field(it) }.toTypedArray()),
                reachableBy = manager,
            ),
        ),
        actions = listOf(Models.action("go", ActionKind.CREATE, path, name = button)),
    )

    @Test
    fun `a form that writes to somebody gets none, wherever it stands and whatever its button says, in four languages`() {
        val sends = listOf("Göndər", "Отправить", "Gönder", "Send", "Submit", "Save")
        for (button in sends) {
            for (message in listOf("message", "mesajınız", "сообщение", "ileti")) {
                withClue("$button $message") { one("/", button, "ad", message).shouldBeEmpty() }
            }
            withClue(button) {
                one("/", button, "ad", "email", "mövzu", action = "/").shouldBeEmpty()
                one("/about", button, "comment").shouldBeEmpty()
                one("/", button, "name", action = "/api/leads").shouldBeEmpty()
            }
        }
        val reaches =
            listOf("Send SMS", "SMS göndər", "Bildiriş göndər", "Müraciət göndər", "Отправить заявку", "Отправить отзыв", "Email göndər") +
                listOf(
                    "Donate",
                    "Place order",
                    "Sifariş ver",
                    "Оформить заказ",
                    "Create appeal",
                    "Add review",
                    "Yorum ekle",
                    "Bildirim oluştur",
                )
        reaches.forEach { withClue(it) { one("/items/new", it, "name").shouldBeEmpty() } }
        val visitors = listOf("Записаться", "Make an appointment", "Save my seat", "Yer saxla", "Новая запись", "Randevu oluştur", "Add")
        visitors.forEach { withClue(it) { one("/", it, "name", "phone", action = "/").shouldBeEmpty() } }
        listOf("Add member", "Add administrator").forEach { withClue(it) { one("/crew/new", it, "name").shouldBeEmpty() } }
        val pages =
            listOf(
                "/support",
                "/request-demo",
                "/appointments/new",
                "/team/new",
                "/notifications/new",
                "/sms",
                "/geri-bildirim",
                "/contact.php",
                "/contactUs",
            ) +
                listOf("/sendMessage", "/pay.php", "/payments.aspx", "/feedback.html", "/users.php")
        pages.forEach { withClue(it) { one(it, "Save", "name").shouldBeEmpty() } }
    }

    @Test
    fun `a button that only sends needs a list or an address that says a record is made, and the draft names the others`() {
        for (button in listOf("Göndər", "Отправить", "Gönder", "Submit")) {
            withClue(button) {
                one("/", button, "name").shouldBeEmpty()
                one("/things", button, "name").shouldBeEmpty()
                one("/things/new", button, "name").size shouldBe 1
            }
        }
        one("/things", "Yadda saxla", "name").size shouldBe 1
        val model =
            Models.model(
                listOf(
                    Models.page(
                        "/",
                        Models.form(ActionKind.CREATE, "go", "/", Models.field("name"), Models.field("message")),
                        reachableBy = manager,
                    ),
                ),
                emptyList(),
            )
        NewRecordForms.of(model).shouldBeEmpty()
        NewRecordForms.leftAlone(model).single().second shouldBe "its form writes to somebody"
    }

    @Test
    fun `a page that lists what its form makes says so to the run`() {
        val form = Models.form(ActionKind.CREATE, "go", "/things", Models.field("name"))
        val pages = listOf(Models.page("/things", form, reachableBy = manager), Models.page("/things/{id}", reachableBy = manager))

        records(pages, actions = listOf(Models.action("go", ActionKind.CREATE, "/things", name = "Göndər")))
            .single()
            .args["list"] shouldBe "/things"
    }

    @Test
    fun `forms with an address that says nothing are told apart by the things of their pages`() {
        fun two(
            first: String,
            second: String,
            action: String?,
            vararg more: String,
        ) = records(
            listOf(
                Models.page(first, Models.form(ActionKind.CREATE, "save", action, Models.field("name")), reachableBy = manager),
                Models.page(
                    second,
                    Models.form(ActionKind.CREATE, "save", action, Models.field("name"), *more.map { Models.field(it) }.toTypedArray()),
                    reachableBy = manager,
                ),
            ),
        ).size

        two("/#/categories/new", "/#/products/new", "/", "colour") shouldBe 2
        two("/categories/new", "/tags/new", null) shouldBe 2
        // A small form in the head of every page is one.
        two("/start", "/about", null) shouldBe 1
    }

    @Test
    fun `a form behind a button of the list comes first, and one form of every area before a second of any`() {
        val pages =
            listOf(
                Models.page("/x/files/new/one", create("save-one", "/x/files/one", "one"), reachableBy = manager),
                Models.page("/x/files/new", create("save-two", "/x/files/two", "two"), reachableBy = manager),
                Models.page("/x/plans/new", create("save-plan", "/x/plans", "plan"), reachableBy = manager),
                Models.page(
                    "/x/labels",
                    create("save-label", "/x/labels/make", "label").copy(opener = "#new-label"),
                    reachableBy = manager,
                ),
            )

        records(pages, target = "https://portal.test/x").map { it.args["page"] } shouldContainExactly
            listOf("/x/labels press #new-label", "/x/files/new", "/x/plans/new", "/x/files/new/one")
    }
}
