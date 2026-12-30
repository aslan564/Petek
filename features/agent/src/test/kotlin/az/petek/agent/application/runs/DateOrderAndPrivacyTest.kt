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

import az.petek.browser.domain.ListFacts
import az.petek.browser.domain.ListRow
import az.petek.browser.domain.PageFacts
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test

class DateOrderAndPrivacyTest {
    private fun list(vararg days: String) = ListFacts("list", days.mapIndexed { at, day -> ListRow("$at", "Payment $at\n$day\n12.50 AZN") })

    private fun problem(
        heading: String,
        vararg days: String,
    ) = DateOrder.problem(list(*days), "$heading\n" + days.joinToString("\n") { "Payment\n$it" })

    @Test
    fun `dates in the order of their digits are told, by the day or in no order at all they are not`() {
        val byDigits = arrayOf("30.08.2025", "28.09.2025", "28.07.2025", "19.08.2025", "12.10.2025", "01.09.2025")
        problem("History", *byDigits)!! shouldContain "by their first digits"
        problem("History", "12.10.2025", "28.09.2025", "01.09.2025", "30.08.2025", "19.08.2025", "28.07.2025").shouldBeNull()
        problem("History", "12.10.2025", "01.09.2025", "28.09.2025", "19.08.2025", "30.08.2025", "28.07.2025").shouldBeNull()
        // One month: the digits and the days agree.
        problem("History", "30.08.2025", "28.08.2025", "22.08.2025", "19.08.2025", "12.08.2025", "01.08.2025").shouldBeNull()
        // Too few to tell from chance.
        problem("History", "30.08.2025", "28.09.2025", "28.07.2025", "19.08.2025").shouldBeNull()
        // The month first: in order for whoever reads it so.
        problem("History", "01/30/2025", "02/14/2025", "03/02/2025", "04/28/2025", "05/11/2025", "06/01/2025").shouldBeNull()
    }

    @Test
    fun `a list called the latest that starts with the oldest is told`() {
        val up = arrayOf("2025-07-01", "2025-08-12", "2025-09-30")
        for (heading in listOf("Recent payments", "Son ödənişlər", "Последние платежи", "Latest orders")) {
            problem(heading, *up)!! shouldContain "calls a list \"$heading\", but it starts with the oldest"
        }
        problem("Recent payments", *up.reversedArray()).shouldBeNull()
        for (heading in listOf("Payments", "Last name", "Son", "Upcoming payments", "The recent changes of our prices are these")) {
            problem(heading, *up).shouldBeNull()
        }
    }

    private fun told(
        text: String,
        facts: PageFacts = PageFacts("", emptyList(), null, "en", emptyList(), emptyList(), emptyList()),
    ) = PrivacyWords.problems(facts, text)

    @Test
    fun `the whole number of a card is told by its end alone`() {
        val said = told("Pay with\nCard 4539 8842 1100 4821\nTotal").single()
        said shouldContain "4821"
        said shouldNotContain "4539"
        told("Visa\n4539-8842-1100-4821").single().shouldNotBeNull()
    }

    @Test
    fun `a hidden number, an example, an account and any other number are not told`() {
        val fine =
            listOf(
                "Card **** **** **** 4821",
                "Test card: 4539 8842 1100 4821",
                "Card 4242 4242 4242 4242",
                "Gift card 5539 8842 1100 4821",
                "Order 4539 8842 1100 4821",
                "Card account AZ21 4539 8842 1100 4821 0000",
                "Card 1539 8842 1100 4821",
            )
        fine.forEach { told(it).shouldBeEmpty() }
    }

    @Test
    fun `an open secret and a consent given ahead are told with their words`() {
        val facts =
            PageFacts(
                "",
                emptyList(),
                null,
                "en",
                emptyList(),
                emptyList(),
                emptyList(),
                openSecrets = listOf("PIN"),
                givenConsents = listOf("Send me offers"),
            )
        val said = told("", facts)
        said.size shouldBe 2
        said[0] shouldContain "'PIN'"
        said[1] shouldContain "'Send me offers' ticked"
    }
}
