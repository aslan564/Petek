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
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

class TestPatternLibraryTest {
    private val library = TestPatternLibrary()

    /** The ideas about [action] itself; the site-wide ones every model gets are tested on their own. */
    private fun ideasFor(action: ActionModel): List<TestIdea> =
        library
            .ideas(Models.model(listOf(Models.page("/p", reachableBy = setOf("manager"))), listOf(action)))
            .filter { it.actionId != TestPatternLibrary.SITE }

    @Test
    fun `every site gets the blind site-wide checks, even with an empty model, each naming its evidence tier`() {
        val ideas = library.ideas(Models.model(emptyList(), emptyList()))

        // The empty list check needs a list the visitor saw.
        ideas.map { it.pattern }.toSet() shouldBe TestPattern.entries.filter { it.siteWide }.toSet() - TestPattern.EMPTY_LISTS
        ideas.all { it.actionId == TestPatternLibrary.SITE } shouldBe true
        ideas.single { it.pattern == TestPattern.CONSOLE_ERRORS }.rationale shouldContain "(ui_network)"
    }

    @Test
    fun `a site where nobody signs in gets no expired-session idea, one with a sign-in form does`() {
        val visitorsOnly = Models.model(listOf(Models.page("/docs")), emptyList(), roles = listOf("anonymous"))
        val withLogin =
            Models.model(
                listOf(Models.page("/login", Models.form(ActionKind.LOGIN, "login-submit", "/login", Models.field("email", "email")))),
                emptyList(),
                roles = listOf("anonymous"),
            )

        library.ideas(visitorsOnly).map { it.pattern } shouldNotContain TestPattern.SESSION_EXPIRY
        library.ideas(visitorsOnly).map { it.pattern } shouldContain TestPattern.MOBILE_VIEWPORT
        library.ideas(withLogin).map { it.pattern } shouldContain TestPattern.SESSION_EXPIRY
    }

    @Test
    fun `only a site whose visitor saw a list gets the empty list check`() {
        val blog =
            Models.model(
                listOf(Models.page("/blog").copy(lists = mapOf("/posts/{id}" to 12))),
                emptyList(),
                roles = listOf("anonymous"),
            )

        library.ideas(blog).single { it.pattern == TestPattern.EMPTY_LISTS }.rationale shouldContain "must not be empty"
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("table")
    fun `every action kind gets the patterns of the library table`(
        kind: ActionKind,
        expected: Set<TestPattern>,
    ) {
        ideasFor(Models.action("a", kind, "/p")).map { it.pattern }.toSet() shouldBe expected
    }

    @Test
    fun `a create whose result arrived live also gets a realtime idea naming the receivers`() {
        val ideas = ideasFor(Models.action("a", ActionKind.CREATE, "/p", realtime = true, trial = Models.trial(setOf("employee"))))

        ideas.map { it.pattern } shouldContainExactlyInAnyOrder
            listOf(TestPattern.HAPPY_PATH, TestPattern.REALTIME, TestPattern.IDEMPOTENCY, TestPattern.BOUNDARY, TestPattern.DIRECT_URL)
        ideas.single { it.pattern == TestPattern.REALTIME }.rationale shouldContain "employee receive it live"
    }

    @Test
    fun `an observed role difference adds a permission idea with a higher priority and the refused roles`() {
        val plain = ideasFor(Models.action("a", ActionKind.APPROVE, "/p")).single { it.pattern == TestPattern.PERMISSION }
        val observed =
            ideasFor(Models.action("a", ActionKind.APPROVE, "/p", forbidden = setOf("employee"))).single {
                it.pattern ==
                    TestPattern.PERMISSION
            }
        val create = ideasFor(Models.action("a", ActionKind.CREATE, "/p", forbidden = setOf("employee")))

        observed.priority shouldBe plain.priority + TestPatternLibrary.OBSERVED_DIFFERENCE_BONUS
        observed.roles shouldContainExactly listOf("employee")
        observed.rationale shouldContain "employee were not offered it"
        create.map { it.pattern } shouldContainExactlyInAnyOrder
            listOf(TestPattern.HAPPY_PATH, TestPattern.BOUNDARY, TestPattern.IDEMPOTENCY, TestPattern.PERMISSION, TestPattern.DIRECT_URL)
    }

    @ParameterizedTest
    @ValueSource(strings = ["Close", "Dismiss this message", "Close ad", "Got it", "Bağla", "Close the pop-up", "×"])
    fun `a button that only puts something out of the way gets no idea`(name: String) {
        ideasFor(Models.action("a", ActionKind.UPDATE, "/p").copy(name = name)).shouldBeEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["Close issue", "Close account", "Hide product", "Skip this week"])
    fun `a button that closes a record is a real action`(name: String) {
        ideasFor(Models.action("a", ActionKind.UPDATE, "/p").copy(name = name)).map { it.pattern } shouldContain TestPattern.HAPPY_PATH
    }

    @Test
    fun `a form that is on many pages gets its ideas once, on the page the owner asked about`() {
        val form = Models.form(ActionKind.SUBMIT, "subscribe", "/subscribe", Models.field("email", "email"))
        val paths = listOf("/news", "/pricing", "/team")
        val actions =
            paths.map {
                Models
                    .action("join${it.replace('/', '-')}", ActionKind.SUBMIT, it, name = "Join", httpPath = "/subscribe")
                    .copy(selector = form.submitSelector!!)
            }
        val model = Models.model(paths.map { Models.page(it, form) }, actions)

        fun ideas(words: String?) =
            library
                .ideas(model, words)
                .filterNot { it.pattern.siteWide }
                .map { it.actionId }
                .distinct()

        ideas(null) shouldContainExactly listOf("join-news")
        ideas("pricing") shouldContainExactly listOf("join-pricing")
        // The same button with an address of its own on every page is another form there.
        val own = model.copy(actions = model.actions.map { it.copy(httpPath = null) })
        library
            .ideas(own)
            .filterNot { it.pattern.siteWide }
            .map { it.actionId }
            .distinct() shouldHaveSize 3
    }

    @Test
    fun `navigation and other actions never get ideas, even with a role difference`() {
        ideasFor(Models.action("a", ActionKind.OTHER, "/p", forbidden = setOf("employee"))).shouldBeEmpty()
    }

    @Test
    fun `instructions lift the matching action above the others, by name more than by page`() {
        val model =
            Models.model(
                listOf(
                    Models.page("/tickets", reachableBy = setOf("employee"), purpose = "Müraciətlər"),
                    Models.page("/announcements", reachableBy = setOf("admin"), purpose = "Elanlar"),
                ),
                listOf(
                    Models.action("ticket-submit", ActionKind.CREATE, "/tickets", name = "Göndər"),
                    Models.action("announcement-submit", ActionKind.CREATE, "/announcements", name = "Dərc et"),
                ),
            )

        val byName = library.ideas(model, "Dərc etmə axını")
        val byPage = library.ideas(model, "elanlar")
        val none = library.ideas(model)

        byName.first().actionId shouldBe "announcement-submit"
        byName.first().priority shouldBe TestPatternLibrary.BASE_PRIORITY.getValue(TestPattern.HAPPY_PATH) + TestPatternLibrary.NAME_BOOST
        byName.first().rationale shouldContain "matches the owner's instructions"
        byPage.first().actionId shouldBe "announcement-submit"
        byPage.first().priority shouldBe TestPatternLibrary.BASE_PRIORITY.getValue(TestPattern.HAPPY_PATH) + TestPatternLibrary.PAGE_BOOST
        none.first().actionId shouldBe "announcement-submit"
        none.map { it.priority } shouldBe none.map { it.priority }.sortedDescending()
    }

    @Test
    fun `ideas are ordered by priority, then action id, then pattern`() {
        val ideas = library.ideas(Models.portal())

        ideas.zipWithNext().forEach { (a, b) ->
            (a.priority > b.priority || (a.priority == b.priority && a.actionId <= b.actionId)) shouldBe true
        }
        ideas.count { it.pattern == TestPattern.RACE } shouldBe 2
    }

    companion object {
        @JvmStatic
        fun table(): List<Arguments> =
            listOf(
                Arguments.of(
                    ActionKind.CREATE,
                    setOf(TestPattern.HAPPY_PATH, TestPattern.BOUNDARY, TestPattern.IDEMPOTENCY, TestPattern.DIRECT_URL),
                ),
                Arguments.of(ActionKind.APPROVE, setOf(TestPattern.RACE, TestPattern.PERMISSION)),
                Arguments.of(ActionKind.REJECT, setOf(TestPattern.RACE, TestPattern.PERMISSION)),
                Arguments.of(ActionKind.DELETE, setOf(TestPattern.PERMISSION, TestPattern.IDEMPOTENCY)),
                Arguments.of(ActionKind.UPDATE, setOf(TestPattern.HAPPY_PATH, TestPattern.PERMISSION)),
                Arguments.of(ActionKind.ASSIGN, setOf(TestPattern.HAPPY_PATH, TestPattern.PERMISSION)),
                Arguments.of(ActionKind.REGISTER, setOf(TestPattern.HAPPY_PATH, TestPattern.BOUNDARY)),
                Arguments.of(ActionKind.LOGIN, setOf(TestPattern.HAPPY_PATH, TestPattern.BOUNDARY)),
                Arguments.of(ActionKind.SUBMIT, setOf(TestPattern.HAPPY_PATH, TestPattern.BOUNDARY)),
                Arguments.of(ActionKind.NAVIGATE, emptySet<TestPattern>()),
                Arguments.of(ActionKind.OTHER, emptySet<TestPattern>()),
            )
    }
}
