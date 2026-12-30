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

class ValueFormatsTest {
    @Test
    fun `a value as the program holds it, and one currency written in two ways, are told`() {
        mapOf(
            "Balance: \$8506.788016184606" to "shows a number nobody rounded: \"\$8506.788016184606\"",
            "Average price 104.33333333333333" to "shows a number nobody rounded: \"104.33333333333333\"",
            "Saved for later: 12.345678 AZN" to "shows a number nobody rounded: \"12.345678 AZN\"",
            "Ordered 2026-01-05T10:00:00.000Z" to "shows a time as programs write it: \"2026-01-05T10:00:00.000Z\"",
            "Total 1,234.50 EUR\nFee 99,90 EUR" to "writes sums of EUR in two ways: \"1,234.50\" and \"99,90\"",
            "€5.00 and €4,50" to "writes sums of € in two ways: \"5.00\" and \"4,50\"",
        ).forEach { (text, said) -> withClue(text) { ValueFormats.problems(text) shouldBe listOf(said) } }
    }

    @Test
    fun `rates, places, versions, codes and two currencies are no problem`() {
        listOf(
            "1 EUR = 4.9765 RON, 0.00012345 BTC",
            "40.7128001, 49.8671234",
            "1 USD = 1.08345 EUR",
            "\$0.00002345",
            "\$0.01512 / token",
            "\$0.01512 per token",
            "Version 12.4.1234567890, order 2026.0000000001.4",
            "Paid on 2026-01-05 10:00",
            "Total 1,234.50 USD, that is 2.099,10 AZN",
            "1,234.50 EUR and 12 EUR and 7,000 EUR",
            "The API answers {\"at\": 2026-01-05T10:00:00Z}",
            "",
        ).forEach { withClue(it) { ValueFormats.problems(it).shouldBeEmpty() } }
    }
}
