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
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** How `list_checks` reads numbers and dates and tells whether a column is in order. */
class ListOrderTest {
    private fun ways(
        vararg texts: String,
        name: String = "",
    ) = ListOrder.ways(texts.map { ListCell(it) }, name)

    private fun numbers(vararg texts: String) =
        ListValues.numbers(texts.toList()).map { all ->
            all.map {
                it.stripTrailingZeros().toPlainString()
            }
        }

    @Test
    fun `numbers are read with their separators, currencies, units and signs`() {
        numbers("1,234.50", "12", "1,000,000") shouldBe listOf(listOf("1234.5", "12", "1000000"))
        numbers("1.234,50 AZN", "7 AZN") shouldBe listOf(listOf("1234.5", "7"))
        numbers("1 234", "$5".drop(1)) shouldContain listOf("1234", "5")
        numbers("-3%", "10%") shouldContain listOf("-3", "10")
        numbers("1 day", "12 days") shouldContain listOf("1", "12")
        numbers("900 KB", "2 MB") shouldContain listOf("900000", "2000000")
        // Thousands or a fraction: both ways are kept.
        numbers("1.234", "2.500") shouldBe listOf(listOf("1.234", "2.5"), listOf("1234", "2500"))
        numbers("$5", "€7").shouldBeEmpty()
        numbers("ABC-12", "ABC-9").shouldBeEmpty()
        numbers("$5 $7").shouldBeEmpty()
    }

    @Test
    fun `dates are read as people write them`() {
        fun days(vararg texts: String) = ListValues.dates(texts.toList()).map { all -> all.map { it / 86_400 } }
        val day = days("2025-03-04").single().single()
        for (text in listOf(
            "4 March 2025",
            "Mar 4, 2025",
            "4 mart 2025",
            "4 марта 2025",
            "Tue, Mar 4, 2025, 10:15 PM",
            "2025-03-04T10:15:00Z",
            "2025/03/04",
        )) {
            days(text) shouldBe listOf(listOf(day))
        }
        // The day or the month first: both ways while the column allows them.
        days("03/04/2025").size shouldBe 2
        days("03/04/2025", "25/04/2025").size shouldBe 1
        days("31.02.2025").shouldBeEmpty()
        days("Mar 4").shouldBeEmpty()
        days("2 days ago").shouldBeEmpty()
    }

    @Test
    fun `ties, blanks, capitals, accents and numbers in words are in order`() {
        ways("1", "2", "2", "10") shouldBe setOf(Way.UP)
        ways("$1,200.00", "", "$90.00", "-", "$90.00") shouldBe setOf(Way.DOWN)
        // Without a fraction it may be a little more than one, or a thousand: both are let pass.
        ways("$1,200", "$90", "$95") shouldBe setOf(Way.UP)
        ways("quiet hours", "Office", "Door of the day") shouldBe setOf(Way.DOWN)
        ways("apple", "Banana", "éclair", "fig") shouldBe setOf(Way.UP)
        ways("Banana", "Fig", "apple", "cart") shouldBe setOf(Way.UP)
        ways("Lamp 9", "Lamp 10", "Mouse") shouldBe setOf(Way.UP)
        ways("Lamp 10", "Lamp 9", "Mouse") shouldBe setOf(Way.UP)
        ways("Zoe Adams", "Adam Brown", "Mia Clark") shouldBe setOf(Way.UP)
        ways("13.04.2025", "13.04.2025", "01.05.2025") shouldBe setOf(Way.UP)
    }

    @Test
    fun `a column in no order is told`() {
        ways("1", "10", "2", "30")!!.shouldBeEmpty()
        ways("Printer", "apple", "zebra", "door")!!.shouldBeEmpty()
        ways("01.05.2025", "12.04.2025", "20.06.2025")!!.shouldBeEmpty()
        ways("Open", "Closed", "Open", "Closed", name = "Status")!!.shouldBeEmpty()
    }

    @Test
    fun `what cannot be put in order for sure is not judged`() {
        ways("2 days ago", "an hour ago", "last week").shouldBeNull()
        ways("Mar 4", "Jan 2", "Dec 30").shouldBeNull()
        ways("5", "5", "5").shouldBeNull()
        ways("1", "2").shouldBeNull()
        ways("Low", "High", "Medium", "Critical").shouldBeNull()
        ways("Open", "Open", "Closed", "In progress", name = "Status").shouldBeNull()
        ways("1.10", "1.9", "1.2", name = "Version").shouldBeNull()
        // The first rows stay on top whatever the order.
        ways("40", "1", "2", "3", "4", "5", "6").shouldBeNull()
    }

    @Test
    fun `an age is told in every language, and a word that only begins like one is none`() {
        for (age in listOf("5 минут", "2 дня", "3 часа", "1 час", "7 мин.", "3 gün", "indicə")) {
            withClue(age) { ListValues.speaksOfTime(age) shouldBe true }
        }
        for (word in listOf("Минск", "Частота", "Днепр")) withClue(word) { ListValues.speaksOfTime(word) shouldBe false }
    }

    @Test
    fun `the exact time behind a relative one settles the order`() {
        fun ages(vararg exact: String) = ListOrder.ways(exact.map { ListCell("some time ago", it) })
        ages("2025-03-01T10:00:00Z", "2025-02-01T10:00:00Z", "2024-02-01T10:00:00Z") shouldBe setOf(Way.DOWN)
        ages("2025-03-01T10:00:00Z", "2025-04-01T10:00:00Z", "2024-02-01T10:00:00Z")!!.shouldBeEmpty()
    }

    @Test
    fun `an option says by what and which way it sorts`() {
        fun wish(
            label: String,
            vararg headings: String,
        ) = SortWish.of(label, headings.toList())?.let { it.by to it.way }
        wish("Newest first") shouldBe (SortWish.By.DATE to Way.DOWN)
        wish("Ən köhnə") shouldBe (SortWish.By.DATE to Way.UP)
        wish("Name (Z–A)") shouldBe (SortWish.By.NAME to Way.DOWN)
        wish("Price: low to high") shouldBe (SortWish.By.PRICE to Way.UP)
        wish("Stock: low to high", "Title", "Stock") shouldBe (SortWish.By.COLUMN to Way.UP)
        wish("Comments", "Title", "Comments") shouldBe (SortWish.By.COLUMN to null)
        wish("Relevance", "Title").shouldBeNull()
        wish("Most popular", "Title").shouldBeNull()
    }

    @Test
    fun `a sentence about the number of rows is read, and nothing else is`() {
        fun said(vararg lines: String) = ListView.statedIn(lines.toList())?.let { it.shown to it.total }
        said("Showing 1–20 of 57") shouldBe (20 to 57)
        said("Showing 21 to 40 of 1,057 entries") shouldBe (20 to 1057)
        said("57 nəticədən 21–40 göstərilir") shouldBe (20 to 57)
        said("12 results") shouldBe (null to 12)
        said("Found 12 items") shouldBe (null to 12)
        said("Showing 20 of 57 results") shouldBe (20 to 57)
        said("Page 1 of 3").shouldBeNull()
        said("2 open items").shouldBeNull()
        said("12 results", "3 results").shouldBeNull()
        said("Updated 01-02 / 2025").shouldBeNull()
    }

    @Test
    fun `only a price is sorted by price, and the least expensive first rises`() {
        fun wish(
            label: String,
            vararg headings: String,
        ) = SortWish.of(label, headings.toList())?.let { it.by to it.way }
        wish("Rating: high to low").shouldBeNull()
        wish("Rating: high to low", "Title", "Rating") shouldBe (SortWish.By.COLUMN to Way.DOWN)
        val rising =
            listOf(
                "Least expensive first",
                "Cheapest first",
                "Price: low to high",
                "Low price to high price",
                "Qiymət: aşağıdan yuxarı",
                "Əvvəlcə ucuz",
                "Сначала недорогие",
                "Цена: по возрастанию",
                "Fiyat: düşükten yükseğe",
                "En ucuz",
            )
        for (label in rising) withClue(label) { SortWish.priceWay(label) shouldBe Way.UP }
        val falling =
            listOf(
                "Most expensive first",
                "Price: high to low",
                "Qiymət: yuxarıdan aşağı",
                "Əvvəlcə baha",
                "Сначала дорогие",
                "Цена: по убыванию",
                "Fiyat: yüksekten düşüğe",
                "En pahalı",
            )
        for (label in falling) withClue(label) { SortWish.priceWay(label) shouldBe Way.DOWN }
        val neither =
            listOf(
                "Rating: high to low",
                "Reytinq: yüksəkdən aşağı",
                "Рейтинг: по убыванию",
                "High to low",
                "Discount price: high to low",
                "Price drop: high to low",
                "Least cheap",
                "Newest",
            )
        for (label in neither) withClue(label) { SortWish.priceWay(label).shouldBeNull() }
        // The name of the list says what "Low to high" is about.
        SortWish.priceWay("Low to high", "Sort by price") shouldBe Way.UP
        SortWish.priceWay("Low to high", "Sort by rating").shouldBeNull()
        SortWish.priceWay("Rating: low to high", "Sort by price").shouldBeNull()
    }
}
