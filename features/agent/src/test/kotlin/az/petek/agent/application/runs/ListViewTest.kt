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

import az.petek.browser.domain.ListRow
import io.kotest.matchers.collections.shouldContainOnly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** What tells the rows of a list apart, and what the page says about their number. */
class ListViewTest {
    @Test
    fun `a row without an address of its own is the same row however long ago it was seen`() {
        val ages =
            listOf(
                "a few seconds ago",
                "an hour ago",
                "6 minutes ago",
                "3 days ago",
                "just now",
                "2 dəqiqə əvvəl",
                "5 dakika önce",
                "2 минуты назад",
            )

        ages.map { ListView.idOf(ListRow(key = "", text = "Maya\nDefault\n$it")).trim() } shouldContainOnly listOf("Maya Default")
        ListView.idOf(ListRow(key = "", text = "Maya 3")) shouldBe "Maya 3"
    }

    @Test
    fun `the number of what was found is the number of rows, whatever they are called`() {
        ListView.statedIn(listOf("3 people found"))?.total shouldBe 3
        ListView.statedIn(listOf("12 results"))?.total shouldBe 12
        ListView.statedIn(listOf("3 people wait")) shouldBe null
    }
}
