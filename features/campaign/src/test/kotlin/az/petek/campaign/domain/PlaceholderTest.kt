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

package az.petek.campaign.domain

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PlaceholderTest {
    @Test
    fun `a date is today or a number of days after or before it`() {
        Placeholder.parse("date.today") shouldBe Placeholder.Date(0)
        Placeholder.parse("date.plus_7") shouldBe Placeholder.Date(7)
        Placeholder.parse("date.minus_3") shouldBe Placeholder.Date(-3)
        Placeholder.parse("date.plus_36500") shouldBe Placeholder.Date(36500)
    }

    @Test
    fun `a date names itself the way it is written`() {
        listOf("date.today", "date.plus_7", "date.minus_3").forEach { Placeholder.parse(it)?.name shouldBe it }
    }

    @Test
    fun `any other spelling under date is not a placeholder`() {
        listOf(
            "date",
            "date.",
            "date.tomorrow",
            "date.plus_0",
            "date.minus_0",
            "date.plus_07",
            "date.plus_x",
            "date.plus_",
            "date.plus_36501",
            "date.plus_999999",
            "date.today.x",
        ).forEach {
            Placeholder.parse(it).shouldBeNull()
        }
    }
}
