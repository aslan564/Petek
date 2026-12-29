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

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class PageTotalsTest {
    @Test
    fun `a total that is not the sum of its lines is told with the sum`() {
        PageTotals.problem("Səbət\nÇay\t2 x 3 AZN\nQənd\t1 x 4 AZN\nCəmi: 11 AZN") shouldBe
            "shows \"Cəmi: 11 AZN\", but its 2 line(s) add up to 10 (Çay\t2 x 3 AZN; Qənd\t1 x 4 AZN)"
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Tea 2 x 3 AZN\nSugar 1 x 4 AZN\nTotal: 10 AZN",
            "Desk $1,250.50 × 2\nTotal $2,501.00",
            "Стол 2 x 1.250,50 €\nИтого: 2 501,00 €",
        ],
    )
    fun `a right total is fine in every way of writing it`(text: String) {
        PageTotals.problem(text).shouldBeNull()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Tea 2 x 3 AZN\nDelivery 5 AZN\nTotal: 11 AZN",
            "Tea 2 x 3 AZN\nDiscount -1 AZN\nTotal: 5 AZN",
            "Tea 3 AZN\nTotal: 6 AZN",
            "Tea 2 x 3 AZN 6 AZN\nTotal: 7 AZN",
            "Tea 2 x 3 AZN\nTotal: 6 AZN\nTotal: 7 AZN",
            "Total: 7 AZN",
            "Screen 2 x 4 cm\nTotal: 9 AZN",
            "Tea 2 x 3 AZN",
        ],
    )
    fun `a page whose sum cannot be read in full is not judged`(text: String) {
        PageTotals.problem(text).shouldBeNull()
    }

    @Test
    fun `each of several orders has its own total`() {
        val fine = "Tea 2 x 3 AZN\nTotal: 6 AZN\nSugar 4 AZN x 2\nTotal: 8 AZN"

        PageTotals.problem(fine).shouldBeNull()
        PageTotals.problem(fine.replace("8 AZN", "4 AZN")) shouldBe
            "shows \"Total: 4 AZN\", but its 1 line(s) add up to 8 (Sugar 4 AZN x 2)"
        // One that cannot be read, or lines after the last of several totals: nobody can say what belongs where.
        PageTotals.problem("Tea 3 AZN\nTotal: 6 AZN\nSugar 4 AZN x 2\nTotal: 4 AZN").shouldBeNull()
        PageTotals.problem("Total: 6 AZN\nTea 2 x 3 AZN\nTotal: 4 AZN\nSugar 4 AZN x 1").shouldBeNull()
    }
}
