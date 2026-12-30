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

package az.petek.evidence.domain

import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** What a page check writes is what the reports read. */
class PageProblemsTest {
    @Test
    fun `what is written is read back, also over several lines and when fewer are named than found`() {
        val listed = listOf("/a is 12 px wider than a 375px screen", "/b: console error: one\ntwo")

        val read = PageProblems.read(PageProblems.detail(12, listed)).shouldNotBeNull()

        read.count shouldBe 12
        read.listed.split(PageProblems.SEPARATOR) shouldBe listed
        PageProblems.detail(12, listed) shouldBe "unhealthy_page: ${PageProblems.said(12, listed)}"
        PageProblems.read(PageProblems.said(12, listed)) shouldBe null
        PageProblems.read("unhealthy_page: The site broke instead of refusing") shouldBe null
        PageProblems.read(null) shouldBe null
    }

    @Test
    fun `a message has the same key however many pages and testers met it`() {
        val text = "GET /api/me (x): y -> 403"
        val key = PageMessage("request failed", text, listOf("/a")).key
        for (pages in listOf(listOf("/a"), listOf("/a (phone)"), listOf("/a", "/b (phone)"), listOf("/a", "/b", "/c", "/d (tablet)"))) {
            for (testers in listOf(1, 3)) {
                PageMessage.keyOf(PageMessage("request failed", text, pages).said(testers)) shouldBe key
            }
        }
        PageMessage.keyOf("/a is 12 px wider than a 375px screen") shouldBe null
    }
}
