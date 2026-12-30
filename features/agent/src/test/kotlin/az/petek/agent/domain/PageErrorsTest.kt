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

package az.petek.agent.domain

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test

class PageErrorsTest {
    private fun shown(text: String) = PageErrors.shown(text, expected = "the order is placed")

    @Test
    fun `a line that starts with the word for an error and says more is a message`() {
        shown("Orders\n⚠ Ошибка: нет связи\nXəta! Ödəniş alınmadı") shouldContainExactly
            listOf("the page shows \"⚠ Ошибка: нет связи\"", "the page shows \"Xəta! Ödəniş alınmadı\"")
    }

    @Test
    fun `other letters before the word are words, not signs`() {
        shown("не ошибка: всё в порядке").shouldBeEmpty()
        shown("ən xəta: yoxdur").shouldBeEmpty()
    }
}
