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

import az.petek.browser.domain.PageSnapshot
import az.petek.browser.testing.FakeBrowserSession
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class PageLooksTest {
    private var text = ""
    private val session = FakeBrowserSession().apply { snapshotProvider = { PageSnapshot(url, "", emptyList(), text) } }

    @Test
    fun `a word of refusal that comes as another one goes is heard`() =
        runTest {
            text = "* required"
            val before = session.refusals()
            before.size shouldBe 1

            session.isRefused(before) shouldBe false
            text = "That name is invalid"
            session.isRefused(before) shouldBe true
        }

    @Test
    fun `only what the question itself says is left out, and only while it stands there`() {
        val warning = "This cannot be undone."
        val question = PageQuestion("Board. $warning", "Board. $warning Sure? $warning Yes")

        refusalsIn(question.leftOutOf("Board. $warning Sure? $warning")) shouldBe mapOf("cannot" to 1)
        refusalsIn(question.leftOutOf("Board. $warning")) shouldBe mapOf("cannot" to 1)
        refusalsIn(question.leftOutOf("Board. $warning It cannot be deleted.")) shouldBe mapOf("cannot" to 2)
        refusalsIn(question.leftOutOf("Board. It cannot be deleted.")) shouldBe mapOf("cannot" to 1)
        val silent = PageQuestion("Board\nFailed", "Board\nFailed\nSure?")
        refusalsIn(silent.leftOutOf("Board\nFailed\nFailed to delete")) shouldBe mapOf("failed" to 2)
    }
}
