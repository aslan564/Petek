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

import az.petek.agent.testing.AgentTestData
import az.petek.browser.domain.FormField
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class OwnTextsTest {
    private val tester = AgentTestData.identity(1)

    private fun isOwn(beside: String) =
        OwnTexts.isOwn(FormField("#a", "number", "Pieces", optional = false, value = "4", beside = beside), tester)

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Pətək yoxlaması note-save x7k2-1 Pieces 4",
            "Pətək təkrar note-save x7k2-12",
            "Pətək sınaq a1b2c3-4",
            "Pətək iki klik x7k2-1 1y0uxq",
            "Pətək & x7k2-1",
            "Pətək Test MMC",
        ],
    )
    fun `every text a run types is known again`(text: String) {
        isOwn(text) shouldBe true
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Pətək balı 500 q",
            "Pətək",
            "Təbii Pətək qutusu 4",
            "Pətək & Bal MMC",
            "Pətək yoxlaması 2026",
            "Pətək çərçivəsi 10-15 mm",
        ],
    )
    fun `a honeycomb somebody sells is not ours`(text: String) {
        isOwn(text) shouldBe false
    }

    @Test
    fun `the texts of a followed record are ours, and so is what stands beside the tester's address`() {
        val code = RecordText.code(1_234_567_890_123L)

        listOf(RecordText.plain(code), RecordText.awkward(code), RecordText.lines(code), RecordText.long(code, 300)).forEach {
            isOwn(it.whole) shouldBe true
        }
        isOwn("Order of ${tester.email}") shouldBe true
    }
}
