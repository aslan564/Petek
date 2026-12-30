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

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.FailureReason
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.FormField
import az.petek.browser.domain.LinkFact
import az.petek.browser.domain.PageFacts
import az.petek.browser.domain.PageSnapshot
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** `edit_form`: a change the site says it saved and forgets (2026-12-29). */
class EditFormRunFunctionTest {
    private val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)
    private val browser = fixture.browser
    private var stored = "2"

    /** How many times the page is opened without its fields being filled. */
    private var hidden = 0
    private var typed = ""
    private var shown = ""

    private fun page(value: String) {
        shown = "Orders\nTea x $value"
        browser.forms[SAVE] =
            listOf(
                FormField("#mail", "email", "E-mail", optional = false, value = "a@b.az"),
                FormField("#n", "number", "Pieces", optional = false, value = value),
            )
    }

    private suspend fun edit(
        status: Int = 200,
        save: (String) -> Unit,
    ): ActionOutcome {
        stored = "2"
        browser.visibleSelectors += SAVE
        browser.snapshotProvider = { PageSnapshot(browser.url, "", emptyList(), shown) }
        browser.onAction = { action ->
            when {
                action.startsWith("navigate") -> {
                    fixture.clock.advance(1.seconds)
                    if (hidden-- > 0) browser.forms[SAVE] = emptyList() else page(stored)
                }

                action.startsWith("fillSelector #n=") -> {
                    typed = action.substringAfter('=')
                }

                action == "clickSelector $SAVE" -> {
                    browser.mutated("PATCH", "/orders/1", status)
                    if (status < 400) page(typed).also { save(typed) }
                }
            }
        }
        return fixture.run("edit_form", mapOf("page" to "/orders", "submit" to SAVE))
    }

    @Test
    fun `a change that is gone when the page is opened again is a defect of the site`() =
        runTest {
            val outcome = edit { }

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.EDIT_LOST
            outcome.summary shouldContain "/orders took '3' for 'Pieces' (PATCH /orders/1 -> 200), but shows '2' again"
        }

    @Test
    fun `a change that is kept passes and is changed back`() =
        runTest {
            val outcome = edit { stored = it }

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "kept '3' in 'Pieces'"
            stored shouldBe "2"
        }

    @Test
    fun `a change the site turns down is not judged`() =
        runTest {
            val outcome = edit(status = 422) { }

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "could not judge the change: the site did not take '3'"
        }

    @Test
    fun `a value that cannot be put back is told, not passed over`() =
        runTest {
            val outcome = edit { if (it == "3") stored = it }

            outcome.summary shouldContain "could not judge the change: 'Pieces' on /orders was '2' and got '3'"
            outcome.summary shouldContain "please look at it by hand"
        }

    @Test
    fun `a change that shows late is put back all the same`() =
        runTest {
            var saves = 0
            // The page opened right after the change does not show its fields yet.
            val outcome =
                edit {
                    stored = it
                    saves++
                    if (saves == 1) hidden = 1
                }

            outcome.status shouldBe ActionStatus.SUCCEEDED
            stored shouldBe "2"
        }

    @Test
    fun `a step that is cancelled or runs out of time after the save puts the old value back`() =
        runTest {
            var saved = CompletableDeferred<Unit>()
            val save: (String) -> Unit = {
                stored = it
                saved.complete(Unit)
            }
            val cancelled = launch { edit(save = save) }
            saved.await()
            stored shouldBe "3"
            cancelled.cancelAndJoin()
            stored shouldBe "2"

            // The first moment at which the change is on the site already and nothing after it was done.
            var outOfTime = Duration.ZERO
            saved = CompletableDeferred()
            while (!saved.isCompleted) {
                outOfTime += 100.milliseconds
                withTimeoutOrNull(outOfTime) { edit(save = save) } shouldBe null
            }
            stored shouldBe "2"
        }

    @Test
    fun `a value the page shows only a part of is never edited`() =
        runTest {
            browser.visibleSelectors += SAVE
            browser.forms[SAVE] = listOf(FormField("#about", "textarea", "Words", optional = false, value = "Oak", exact = false))

            val outcome = fixture.run("edit_form", mapOf("page" to "/brands/oak", "submit" to SAVE))

            outcome.summary shouldContain "could not judge"
            browser.actions.none { it.startsWith("fill") } shouldBe true
        }

    @Test
    fun `with numbers only a text is never touched`() =
        runTest {
            browser.visibleSelectors += SAVE
            browser.forms[SAVE] = listOf(FormField("#name", "text", "Name", optional = false, value = "Oak"))

            val outcome = fixture.run("edit_form", mapOf("page" to "/brands/oak", "submit" to SAVE, "fields" to "numbers"))

            outcome.summary shouldContain "shows no field with a number beside"
            browser.actions.none { it.startsWith("fill") } shouldBe true
        }

    @Test
    fun `with own only what the run wrote is changed`() =
        runTest {
            val args = mapOf("page" to "/orders", "submit" to SAVE, "fields" to "own")
            val theirs = FormField("#a", "number", "Pieces", optional = false, value = "4", beside = "Mary's order Pieces 4")
            val ours = theirs.copy(selector = "#b", beside = "Pətək yoxlaması order-add x7k2-1 Pieces 4")
            browser.visibleSelectors += SAVE
            browser.forms[SAVE] = listOf(theirs)

            val left = fixture.run("edit_form", args)

            left.summary shouldContain "could not judge the change: /orders shows no field with something this run wrote beside"
            browser.actions.none { it.startsWith("fill") } shouldBe true

            browser.forms[SAVE] = listOf(theirs, ours)
            fixture.run("edit_form", args)

            browser.actions.filter { it.startsWith("fill") }.all { it.startsWith("fillSelector #b=") } shouldBe true
            browser.actions.any { it.startsWith("fillSelector #b=") } shouldBe true
        }

    /** A wiki whose pages stand at addresses made of their titles; [form] is where one is edited. */
    private suspend fun wiki(
        form: (String) -> String,
        linked: Boolean,
        refusesOld: Boolean = false,
    ): Pair<ActionOutcome, String> {
        var title = "Second Page"

        fun slug() = title.replace(' ', '-').replace("ə", "%C9%99")
        var filled = ""
        browser.snapshotProvider = {
            // A real browser says the whole address, wherever a path led it.
            if (browser.url.startsWith("/")) browser.url = HOST + browser.url
            PageSnapshot(browser.url, "", emptyList(), browser.url)
        }
        browser.onAction = onAction@{ action ->
            when {
                action.startsWith("navigate") -> {
                    fixture.clock.advance(1.seconds)
                    val at = action.substringAfter("navigate ")
                    // Where the page stood, a site may offer to write it anew.
                    val stub = refusesOld && at.removePrefix(HOST) == form("Second-Page") && title != "Second Page"
                    val open = stub || at.removePrefix(HOST) == form(slug())
                    if (open) browser.visibleSelectors += SAVE else browser.visibleSelectors -= SAVE
                    browser.forms[SAVE] =
                        if (open) {
                            listOf(
                                FormField("#title", "text", "Title", optional = false, value = if (stub) "Second Page" else title),
                            )
                        } else {
                            emptyList()
                        }
                    browser.facts =
                        PageFacts("", emptyList(), null, "en", emptyList(), links(linked, "$HOST${form(slug())}"), emptyList())
                }

                action.startsWith("fillSelector #title=") -> {
                    filled = action.substringAfter('=')
                }

                action == "clickSelector $SAVE" -> {
                    if (refusesOld && filled == "Second Page") {
                        browser.mutated("POST", "/wiki/${slug()}", 409)
                        return@onAction
                    }
                    browser.mutated("POST", "/wiki/${slug()}", 303)
                    title = filled
                    browser.url = "$HOST/wiki/${slug()}"
                }
            }
        }
        val outcome = fixture.run("edit_form", mapOf("page" to form("Second-Page"), "submit" to SAVE))
        return outcome to title
    }

    private fun links(
        shown: Boolean,
        address: String,
    ) = if (shown) listOf(LinkFact("Edit", address)) else emptyList()

    @Test
    fun `a page whose address is made of its title gets the old title back`() =
        runTest {
            for ((form, linked) in listOf<Pair<(String) -> String, Boolean>>(
                { slug: String -> "/wiki/$slug/edit" } to false,
                { slug: String -> "/wiki/$slug?action=_edit" } to false,
                { slug: String -> "/pages/edit?title=$slug" } to true,
            )) {
                val (outcome, title) = wiki(form, linked)

                withClue(outcome.summary) {
                    title shouldBe "Second Page"
                    outcome.status shouldBe ActionStatus.SUCCEEDED
                    outcome.summary shouldContain "kept 'Second Page Pətək' in 'Title'"
                }
            }
        }

    @Test
    fun `a title the site does not take back is told, whatever stands at the old address`() =
        runTest {
            val (outcome, title) = wiki({ slug -> "/wiki/$slug/edit" }, linked = false, refusesOld = true)

            title shouldBe "Second Page Pətək"
            outcome.summary shouldContain "please look at it by hand"
        }

    private companion object {
        const val SAVE = "#save"
        const val HOST = "https://portal.test"
    }
}
