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

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** The summary of an order: only what its own lines contradict is told. */
class OrderSumsTest {
    private fun problems(text: String) = OrderSums.of(text.replace(" / ", "\n"))?.problems().orEmpty()

    @Test
    fun `a summary whose lines add up in any usual way has nothing wrong`() {
        listOf(
            "Subtotal / $100.00 / Tax (8%) / $8.00 / Shipping / Free / Total / $108.00",
            "Subtotal: $100.00 / Discount (10%): -$10.00 / Tax (8%): $7.20 / Shipping: $5.00 / Total: $102.20",
            // The tax is in the prices already.
            "Subtotal: $120.00 / VAT 20%: $20.00 / Delivery: $5.00 / Total: $125.00",
            "Subtotal: $50.00 / Total savings: $5.00 / Estimated total: $45.00",
            "Subtotal: $30.00 / Delivery: $5.00 / Total: $35.00 / Delivery is free from $100.00",
            "Subtotal: $50.00 / Total: $60.00 / Total to pay today: $45.00",
            // Lines that say more than this check understands, outside of those it knows.
            "Subtotal: $100.00 / Total: $90.00 / Discount SAVE10: -$10.00",
            "Shipping to Germany: $10.00 / Subtotal: $100.00 / Total: $110.00",
            "Shipping to Germany / $10.00 / Subtotal: $100.00 / Total: $110.00",
            "Shipping to Germany / 10,00 AZN / Subtotal: 100,00 AZN / Total: 110,00 AZN",
            "Total tax: $4.00 / Subtotal: $50.00 / Total: $54.00",
            "Aralıq cəm: 40,00 AZN / Çatdırılma: 5,00 AZN / Cəmi: 45,00 AZN",
        ).forEach { withClue(it) { problems(it).shouldBeEmpty() } }
    }

    @Test
    fun `a total or a tax that is another number than its lines make is told`() {
        mapOf(
            "Subtotal: $100.00 / Tax (8%): $8.00 / Shipping: $5.00 / Total: $108.00" to
                "shows 'Total: $108.00', but 'Subtotal: $100.00', 'Tax (8%): $8.00', 'Shipping: $5.00' make 113",
            "Subtotal: $100.00 / Tax (8%): $9.00 / Total: $109.00" to
                "shows 'Tax (8%): $9.00', but 8% of 100 is 8",
            // Numbers that are no money leave nothing open.
            "Total items: 3 / Subtotal: $100.00 / Total: $90.00 / Delivery in 2 days / Promo code SAVE10" to
                "shows 'Total: $90.00', but 'Subtotal: $100.00' make 100",
        ).forEach { (text, said) -> withClue(text) { problems(text) shouldBe listOf(said) } }
    }
}
