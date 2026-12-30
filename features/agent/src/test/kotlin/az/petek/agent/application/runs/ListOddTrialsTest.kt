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

import az.petek.browser.domain.ListCell
import az.petek.browser.domain.ListRow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Which text of a row `list_checks` takes for all of its name. */
class ListOddTrialsTest {
    private fun nameOf(
        cell: String,
        vararg leaves: String,
    ) = ListOddTrials.wholeNameOf(ListRow(key = "", text = cell, cells = listOf(ListCell("12"), ListCell(cell)), leaves = leaves.toList()))

    @Test
    fun `the name is all the first cell with letters says, without the initials of a picture`() {
        nameOf("Oak table", "12", "Oak table") shouldBe "Oak table"
        nameOf("AS\nAnna Smith", "AS", "Anna Smith") shouldBe "Anna Smith"
    }

    @Test
    fun `a name in pieces, with more words around it, cut, of one word or with signs a search obeys is none`() {
        nameOf("Oak table new", "Oak table", "new") shouldBe null
        nameOf("Large Oak table", "Large", "Oak table") shouldBe null
        nameOf("Oak table with…", "Oak table with…") shouldBe null
        nameOf("Oaktable", "Oaktable") shouldBe null
        nameOf("1. Oak table", "1. Oak table") shouldBe null
        nameOf("TCK-12 Fix login", "TCK-12 Fix login") shouldBe null
        nameOf("Oak -table", "Oak -table") shouldBe null
        nameOf("is:open oak", "is:open oak") shouldBe null
    }
}
