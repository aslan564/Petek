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

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class LineNumbersTest {
    @Test
    fun `a long row of numbers on the page is passed over and the others are still read`() {
        val long = "1,".repeat(20_000) + "1"
        val before = LineNumbers.of(listOf(long, "Balance: 100"))

        LineNumbers.of(listOf(long, "Balance: 90")).movedBy(BigDecimal.TEN, before) shouldBe listOf("Balance")
    }
}
