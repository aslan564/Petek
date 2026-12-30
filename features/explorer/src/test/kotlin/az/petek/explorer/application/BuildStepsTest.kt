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
import az.petek.explorer.domain.Makers
import az.petek.explorer.domain.PageModel
import az.petek.explorer.support.Models
import az.petek.explorer.testing.InMemoryExplorationRepository
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** `build_checks` in a draft: a step for each button that starts something new and shows no form of its own. */
class BuildStepsTest {
    private val manager = setOf("manager")
    private val home = Models.page("/start", reachableBy = manager)

    private fun builds(
        pages: List<PageModel>,
        actions: List<ActionModel>,
        asks: String? = null,
        readOnly: Boolean = false,
    ): List<Map<String, String>> {
        val validator = DefaultCampaignValidator(DefaultTemplateRenderer())
        val setup = SetupFunctions()
        val known =
            setOf(setup.registerOwner, setup.seedCompany, setup.join, setup.siteHealth, setup.pageChecks, setup.directUrl, "login") +
                setOf(setup.emptyForm, setup.searchForm, setup.listChecks, setup.doubleClick, setup.editForm, setup.wrongLogin) +
                setOf(setup.formTrials, setup.recordChecks, setup.basketChecks, setup.formParts, setup.buildChecks)
        val useCase =
            GenerateScenarioUseCase(
                validator,
                DefaultTemplateRenderer(),
                known,
                InMemoryExplorationRepository(),
                FakeHarnessClock(),
                SequentialIdGenerator(),
            )
        val model = Models.model(pages = listOf(Models.page("/")) + pages, actions = actions)
        val request = ScenarioRequest(ExplorationId("exp_1"), null, 8, false).copy(readOnly = readOnly, instructions = asks)
        val campaign = useCase.compose(model, request).campaign
        validator.validate(campaign, known).shouldBeEmpty()
        return campaign.steps
            .mapNotNull { it.action as? StepAction.Run }
            .filter { it.function == "build_checks" }
            .map { it.args }
    }

    private fun new(
        name: String = "New",
        page: String = "/start",
        id: String = "new",
        allowed: Set<String> = manager,
    ) = Models.action(id, ActionKind.CREATE, page, name = name, allowed = allowed)

    @Test
    fun `a button that starts something new gets one step, however many pages show it`() {
        val pages = listOf(home, Models.page("/boards", reachableBy = manager))

        builds(pages, listOf(new(), new(page = "/boards"))) shouldContainExactly
            listOf(mapOf("page" to "/start", "button" to "[data-testid=\"new\"]"))
    }

    @Test
    fun `the page the owner asked about comes first, and the step says what was asked about`() {
        val pages = listOf(home, Models.page("/things/boards", reachableBy = manager))
        val asked = builds(pages, listOf(new(), new(page = "/things/boards")), asks = "Test the boards.").single()

        asked["page"] shouldBe "/things/boards"
        asked["about"] shouldBe "boards"
    }

    @Test
    fun `a button with a form behind it, or that sends one, is left to the checks of records`() {
        val behind = Models.form(ActionKind.CREATE, "keep", null, Models.field("name")).copy(opener = "[data-testid=\"new\"]")
        val own = Models.form(ActionKind.CREATE, "send", "/things", Models.field("name"))
        val pages = listOf(Models.page("/start", behind, own, reachableBy = manager))

        builds(pages, listOf(new(), new(name = "Create", id = "send"))).shouldBeEmpty()
    }

    @Test
    fun `nothing is built by a visitor, on a page the owner closed, for other people or in a draft that only reads`() {
        val open = listOf(Models.page("/start", reachableBy = setOf("anonymous", "manager")))
        builds(open, listOf(new())).shouldBeEmpty()
        builds(listOf(home), listOf(new()), asks = "Do not touch /start.").shouldBeEmpty()
        builds(listOf(Models.page("/users", reachableBy = manager)), listOf(new(page = "/users"))).shouldBeEmpty()
        builds(listOf(home), listOf(new(name = "Create member"))).shouldBeEmpty()
        builds(listOf(home), listOf(new(name = "New group"))).shouldBeEmpty()
        builds(listOf(Models.page("/toplantilar", reachableBy = manager)), listOf(new(page = "/toplantilar"))).shouldBeEmpty()
        builds(listOf(Models.page("/meetings", reachableBy = manager)), listOf(new(page = "/meetings"))).shouldBeEmpty()
        builds(listOf(home), listOf(new()), readOnly = true).shouldBeEmpty()
    }

    @Test
    fun `a button that is left alone is named with the reason`() {
        val model = Models.model(pages = listOf(home), actions = listOf(new(), new(name = "Create member", id = "member")))

        Makers.of(model).map { it.action.name } shouldContainExactly listOf("New")
        Makers.leftAlone(model).map { (maker, why) -> maker.action.name to why } shouldContainExactly
            listOf("Create member" to "it lets somebody in")
    }

    @Test
    fun `a name says whether something new is started, in four languages`() {
        val starts =
            listOf("New", "+ New", "New question", "Create new Company", "Create a board", "Add view", "Yeni panel", "Panel yarat") +
                listOf("Yeni gösterge paneli", "Pano oluştur", "Создать", "Создать отчёт", "Новая доска")
        val others =
            listOf(
                "New messages (3)",
                "What's new",
                "Add to favorites",
                "New version",
                "Create new version",
                "Yeni versiya",
                "Новая версия",
                "New deployment",
                "Add filter",
                "Add column",
                "Create account",
                "Newsletter",
            ) +
                listOf("Yeni mesajlar", "Süzgəc əlavə et", "Добавить фильтр", "Save", "Settings", "Add your data")
        for (name in starts) withClue(name) { Makers.startsSomethingNew(name) shouldBe true }
        for (name in others) withClue(name) { Makers.startsSomethingNew(name) shouldBe false }
    }
}
