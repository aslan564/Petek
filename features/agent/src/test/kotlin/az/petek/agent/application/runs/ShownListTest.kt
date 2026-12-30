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

import az.petek.browser.domain.LinkFact
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ShownListTest {
    private val here = "https://site.test/requests"

    private fun list(vararg ids: Int): ShownList =
        checkNotNull(ShownList.of(ids.map { LinkFact("Request no $it", "https://site.test/requests/$it") }, here))

    @Test
    fun `the largest group of the site's own object pages is the list`() {
        ShownList.of(listOf(LinkFact("Home", "https://site.test/"), LinkFact("One", "https://site.test/requests/1")), here).shouldBeNull()
        ShownList
            .of(
                listOf(LinkFact("a", "https://other.test/issues/1"), LinkFact("b", "https://other.test/issues/2")),
                here,
            ).shouldBeNull()
        ShownList
            .of(listOf(LinkFact("x", "https://site.test/requests/1/delete"), LinkFact("y", "https://site.test/requests/2/delete")), here)
            .shouldBeNull()
        list(1, 2).addresses shouldBe setOf("/requests/1", "/requests/2")
    }

    @Test
    fun `a total that is not the length of the list is told`() =
        runTest {
            val headings = listOf("Müraciətlər")
            list(1, 2).wrongCount("Cəmi 3 müraciət", headings) { it == 3 }.shouldBeNull()
            list(1, 2).wrongCount("Cəmi 3 müraciət, ən yenisi yuxarıda", headings) shouldBe "says \"Cəmi 3 müraciət\", but its list has 2"
            list(1, 2, 3).wrongCount("Total requests: 2", emptyList()) shouldBe "says \"Total requests: 2\", but its list has 3"
            list(1, 2).wrongCount("3 results found", emptyList()) shouldBe "says \"3 results found\", but its list has 2"
        }

    @Test
    fun `a number that is right, counts something else, or a list shown in part is not judged`() =
        runTest {
            val fine =
                listOf(
                    "Total 2 requests",
                    "Total open requests: 1",
                    "Total users: 3",
                    "Total: 3 AZN",
                    "Total: 3",
                    "3 requests",
                    "Showing 1-2 of 3 requests",
                    "Total 57 requests",
                    "Total 3 requests\nTotal 4 requests",
                )
            for (text in fine) list(1, 2).wrongCount(text, listOf("Requests")).shouldBeNull()
        }

    @Test
    fun `a list said to be newest first that starts with the oldest is told`() {
        list(1, 2, 3).wrongOrder("Cəmi 3 müraciət, ən yenisi yuxarıda") shouldBe
            "says \"ən yenisi yuxarıda\", but its list starts with the oldest (/requests/1 before /requests/3)"
        list(3, 2, 1).wrongOrder("Newest first").shouldBeNull()
        list(1, 2).wrongOrder("Newest first").shouldBeNull()
        list(1, 2, 3).wrongOrder("Requests").shouldBeNull()
        // A choice of orders names the ones that are not chosen too.
        list(1, 2, 3).wrongOrder("Sort by: Newest first").shouldBeNull()
        list(1, 2, 3).wrongOrder("Newest first\nOldest first").shouldBeNull()
        list(1, 3, 2).wrongOrder("Newest first").shouldBeNull()
    }

    @Test
    fun `an entry that opens another entry's page is told`() {
        val list = list(1, 2, 3)
        val second = list.entries[1]
        list.telling().map { it.path } shouldBe listOf("/requests/1", "/requests/2", "/requests/3")

        list.wrongObject(second, listOf("Request no 1"), "Request", "Request no 1\nOpen") shouldBe
            "'Request no 2' in its list opens 'Request no 1' (/requests/2)"
        list.wrongObject(second, listOf("Request no 2"), "Request", "Request no 2").shouldBeNull()
        list.wrongObject(second, listOf("Request no 1"), "Request", "Request no 1\nOf: Request no 2").shouldBeNull()
        list.wrongObject(second, listOf("Sign in"), "Sign in", "Sign in").shouldBeNull()
    }

    @Test
    fun `links that all say the same name no object`() {
        val view = listOf(LinkFact("View", "https://site.test/requests/1"), LinkFact("View", "https://site.test/requests/2"))
        checkNotNull(ShownList.of(view, here)).telling() shouldBe emptyList()
    }

    private fun entry(row: String) = ShownList.Entry("/events/1", "Jazz night", row)

    @Test
    fun `a price or a date that is another one on the object's own page is told`() {
        list(1, 2).wrongDetail(entry("Jazz night\n15 AZN"), "Jazz night\nPrice: 18 AZN") shouldBe
            "'Jazz night' (/events/1) costs 15 in its list, but 18 on its own page"
        list(1, 2).wrongDetail(entry("Jazz night\n05.02.2027"), "Jazz night\nDate: 04.02.2027") shouldBe
            "'Jazz night' (/events/1) is on 05.02.2027 in its list, but on 04.02.2027 on its own page"
    }

    @Test
    fun `a price or a date that cannot be compared without a guess is not judged`() {
        val fine =
            listOf(
                "15 AZN" to "Price: 15.00 AZN\nLike this: 20 AZN",
                "15 AZN" to "Price: 15\nFree delivery over 50 AZN",
                "15 AZN" to "Sold out",
                "from 15 AZN" to "Small 18 AZN",
                "15 AZN-dən" to "Kiçik 18 AZN",
                "15 AZN 12 AZN" to "Price: 18 AZN",
                "05.02.2027" to "2027-02-04",
                "05.02.2027" to "Updated 07.02.2027",
                "05.02.2027" to "04.02.2027 and 06.02.2027",
                "" to "18 AZN, 04.02.2027",
            )
        for ((row, page) in fine) list(1, 2).wrongDetail(entry(row), page).shouldBeNull()
    }

    private fun priced(vararg rows: String): ShownList =
        checkNotNull(
            ShownList.of(rows.mapIndexed { at, row -> LinkFact("Thing no $at", "https://site.test/requests/${at + 1}", row) }, here),
        )

    @Test
    fun `a number in a name is never taken for a part of the price`() {
        priced("Phone 15\n900 AZN", "Model 3\n1 200 AZN", "Lamp\n20 AZN").prices()?.map { it.toPlainString() } shouldBe
            listOf("900", "1200", "20")
        priced("Phone 15 900 AZN", "Phone 16 100 AZN", "Lamp 20 AZN").prices().shouldBeNull()
        priced("Model 3 $20", "Model 4 $30", "Lamp $40").prices()?.map { it.toPlainString() } shouldBe listOf("20", "30", "40")
        priced("Lamp 10-90 AZN", "Door 20 AZN", "Desk 30 AZN").prices().shouldBeNull()
    }

    @Test
    fun `a price that can be read in two ways is not held against the object's own page`() {
        val fine =
            listOf(
                "Phone 15 900 AZN" to "Phone 15\nPrice: 900 AZN",
                "Jazz night\n900 AZN" to "Phone 15 900 AZN",
                "Jazz night\n1 250 AZN" to "Price: 1 250\nDelivery 5 AZN",
                "Jazz night\n15 AZN" to "Sizes 10-20 AZN",
                "Spider man 3" to "Price: 20 AZN",
            )
        for ((row, page) in fine) list(1, 2).wrongDetail(entry(row), page).shouldBeNull()
        list(1, 2).wrongDetail(entry("Model 3 $20"), "Model 3\n$25") shouldBe
            "'Jazz night' (/events/1) costs 20 in its list, but 25 on its own page"
    }
}
