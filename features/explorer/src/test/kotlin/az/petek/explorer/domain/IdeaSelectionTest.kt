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
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class IdeaSelectionTest {
    private val model = Models.portal()
    private val ideas = TestPatternLibrary().ideas(model, "ticket").filterNot { it.pattern.siteWide }

    private fun subject(
        idea: TestIdea,
        model: SiteModel = this.model,
    ): String =
        model
            .page(model.action(idea.actionId)!!.pageId)!!
            .urlPattern
            .substringBefore("/{id}")

    @Test
    fun `every idea is kept, in its order, when there are places for all`() {
        IdeaSelection.pick(ideas, model, ideas.size) shouldContainExactly ideas
    }

    @Test
    fun `one subject's many ideas do not take every place`() {
        // The instruction names tickets, so by priority alone the ticket ideas would come first and fill the places.
        val byPriority = ideas.take(6)
        byPriority.map(::subject).distinct() shouldContainExactly listOf("/tickets")

        val picked = IdeaSelection.pick(ideas, model, 6)

        picked shouldHaveSize 6
        picked.map(::subject).distinct() shouldContain "/announcements"
        // In the order the ideas came in, so the draft's steps keep their order.
        picked shouldContainExactly ideas.filter { it in picked }
    }

    @Test
    fun `what the owner asked about gets two places of three, however many other parts the site has`() {
        val parts = (1..10).map { "/part-$it" } + "/labels"
        val model =
            Models.model(
                parts.map { Models.page(it) },
                parts.map { Models.action("send${it.replace('/', '-')}", ActionKind.CREATE, it) },
            )
        val ideas = TestPatternLibrary().ideas(model, "labels").filterNot { it.pattern.siteWide }

        val picked = IdeaSelection.pick(ideas, model, 6)

        picked.count { subject(it, model) == "/labels" } shouldBe 4
        picked shouldHaveSize 6
        // Without a word from the owner every part gets its turn.
        IdeaSelection
            .pick(
                TestPatternLibrary().ideas(model).filterNot {
                    it.pattern.siteWide
                },
                model,
                6,
            ).map { subject(it, model) }
            .toSet() shouldHaveSize
            6
    }

    @Test
    fun `a page whose address the owner gave comes before the pages that only name it`() {
        val parts = (1..10).map { "/board-$it" } + "/team/labels"
        val model =
            Models.model(
                parts.map { Models.page(it, title = if (it == "/team/labels") "Team" else "Board with labels") } + Models.page("/a") +
                    Models.page("/b"),
                parts.map { Models.action("send${it.replace('/', '-')}", ActionKind.CREATE, it) },
            )
        val ideas = TestPatternLibrary().ideas(model, "Test the labels at /team/labels").filterNot { it.pattern.siteWide }

        IdeaSelection.pick(ideas, model, 3).count { subject(it, model) == "/team/labels" } shouldBe 3
    }

    @Test
    fun `a subject is checked in different ways before the same way twice`() {
        val picked = IdeaSelection.pick(ideas, model, 6).filter { subject(it) == "/tickets" }

        picked.map { it.pattern }.distinct().size shouldBe picked.size
    }
}
