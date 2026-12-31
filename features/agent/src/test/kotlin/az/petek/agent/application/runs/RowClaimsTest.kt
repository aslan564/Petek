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

import az.petek.agent.domain.Claim
import az.petek.agent.domain.Comparison
import az.petek.agent.domain.Relation
import az.petek.browser.domain.ListCell
import az.petek.browser.domain.ListColumn
import az.petek.browser.domain.ListFacts
import az.petek.browser.domain.ListPaging
import az.petek.browser.domain.ListRow
import az.petek.browser.domain.PageSnapshot
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** What code says to a claim about rows: wrong only where no other reading is left. */
class RowClaimsTest {
    private val headings = listOf("Name", "Cost", "Created")
    private val all =
        listOf(
            listOf("Anna", "1,200.50", "2024-03-01"),
            listOf("Boris", "80.00", "2024-05-02"),
            listOf("Anna Lee", "15.25", "2025-01-07"),
        )

    private fun cells(rows: List<List<String>>) = rows.flatten()

    private fun view(
        rows: List<List<String>>,
        address: String = "/jobs",
        change: (ListFacts) -> ListFacts = { it },
    ) = ListView(
        change(
            ListFacts(
                mark = "m",
                columns = headings.map { ListColumn(it) },
                rows = rows.map { cells -> ListRow("", cells.joinToString(" "), cells = cells.map { ListCell(it) }) },
            ),
        ),
        address,
    )

    private fun obey(
        column: String,
        comparison: Comparison,
        value: String,
        rows: List<List<String>> = all,
        used: List<String> = listOf("$column ${WORDS[comparison].orEmpty()}"),
        typed: Boolean = false,
    ) = RowClaims.rowsObey(
        Claim(Relation.ROWS_OBEY, "n", column = column, comparison = comparison, value = value),
        view(rows, "/jobs?x=1"),
        RowClaims.Choosing(used.first(), offered = cells(rows), typed = typed),
    )

    /** One column "Cost" with [cells]. */
    private fun cost(
        comparison: Comparison,
        value: String,
        vararg cells: String,
        used: List<String> = listOf("Cost ${WORDS[comparison].orEmpty()}"),
    ) = obey("Cost", comparison, value, cells.mapIndexed { i, cell -> listOf("n$i", cell, "x") }, used)

    @Test
    fun `numbers are compared as numbers and dates as dates`() {
        obey("Cost", Comparison.AT_LEAST, "15.25").shouldBeInstanceOf<Answer.Right>()
        obey("Cost", Comparison.MORE, "15.25").shouldBeInstanceOf<Answer.Wrong>()
        obey("Created", Comparison.LESS, "2024-12-01").shouldBeInstanceOf<Answer.Wrong>()
        obey("Created", Comparison.AT_MOST, "2025-01-07").shouldBeInstanceOf<Answer.Right>()
        cost(Comparison.AT_LEAST, "1,000", "$1,200.00", "$80.00").shouldBeInstanceOf<Answer.Wrong>()
        cost(Comparison.IS, "Failed", "Failed", "Done").shouldBeInstanceOf<Answer.Untold>()
        cost(Comparison.IS_NOT, "Failed", "Failed", "Done").shouldBeInstanceOf<Answer.Wrong>()
    }

    /** Every line is a page that is right: `value | cells`, the cells parted by `;`, `~` a new line in a cell. */
    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "IS         | 2024-03-01   | 01.03.2024",
            "IS         | 1200         | 1,200.00",
            "IS         | 1200         | \$1,200.00",
            "IS         | Failed (2)   | Failed",
            "IS         | Anna         | Anna~anna@x.example",
            "IS         | in_progress  | In progress",
            "IS         | istanbul     | İstanbul",
            "IS         | Success      | OK;OK",
            "IS         | United States| US;US",
            "CONTAINS   | ismayıl      | İsmayılov",
            "CONTAINS   | muller       | Müller",
            "IS         | Active       | Active;Trial",
            "STARTS     | Anna         | AP~Anna P",
            "AT_MOST    | 2024-03-01   | 2024-03-01 14:30",
            "AT_MOST    | 2024-03-01   | 2024-03-02 01:30",
            "MORE       | 2024-03-01   | 2024-03-01 14:30",
            "AT_MOST    | 100          | 50 MB;20 MB",
            "AT_LEAST   | 100          | 50 MB;20 MB",
            "AT_MOST    | 10           | 5 m;3 m",
            "AT_LEAST   | 12.34        | 12.3",
            "AT_LEAST   | 100          | 80 AZN;\$90",
            "AT_LEAST   | 1000         | 1.2k",
            "MORE       | 100          | 1.500;2.500",
            "IS         | Bug          | Bug;UI +2",
            "IS         | Bug          | Bug;UI (+2)",
            "CONTAINS   | Bug          | Bug;UI +2 more",
            "CONTAINS   | Bug          | Bug;UI and 2 others",
        ],
    )
    fun `a page that is right is never called wrong`(
        comparison: Comparison,
        value: String,
        cells: String,
    ) {
        val answer = cost(comparison, value, *cells.split(';').map { it.replace('~', '\n') }.toTypedArray())

        withClue(answer) { (answer is Answer.Wrong) shouldBe false }
    }

    @Test
    fun `what the claim says of the choice must stand on the page`() {
        // The filter means the other way round, or says nothing of the kind.
        cost(Comparison.AT_LEAST, "100", "80", "20", used = listOf("Cost, at most")).shouldBeInstanceOf<Answer.Untold>()
        cost(Comparison.AT_LEAST, "100", "80", "20", used = listOf("Cost")).shouldBeInstanceOf<Answer.Untold>()
        cost(Comparison.IS_NOT, "Failed", "Failed", "Failed", used = listOf("Cost")).shouldBeInstanceOf<Answer.Untold>()
        cost(Comparison.IS, "Failed", "Failed", "Done", used = listOf("Cost is not")).shouldBeInstanceOf<Answer.Untold>()
        cost(Comparison.NOT_EMPTY, "", "-", "5", used = listOf("Cost")).shouldBeInstanceOf<Answer.Untold>()
        cost(Comparison.EMPTY, "", "Unassigned", "Unassigned").shouldBeInstanceOf<Answer.Untold>()
        // A search in all columns finds a row by what another column says.
        cost(Comparison.CONTAINS, "Anna", "Boris", "Anna", used = listOf("Search")).shouldBeInstanceOf<Answer.Untold>()
    }

    @Test
    fun `whether the very value is left out is the page's to say`() {
        cost(Comparison.MORE, "100", "100", "200", used = listOf("Min cost")).shouldBeInstanceOf<Answer.Untold>()
        cost(Comparison.LESS, "100", "100", "50", used = listOf("Max cost")).shouldBeInstanceOf<Answer.Untold>()
        cost(Comparison.MORE, "100", "100", "200", used = listOf("Cost greater than or equal to")).shouldBeInstanceOf<Answer.Untold>()
        cost(Comparison.MORE, "100", "100", "200", used = listOf("Cost >")).shouldBeInstanceOf<Answer.Wrong>()
        cost(Comparison.AT_LEAST, "100", "80", "200", used = listOf("Min cost")).shouldBeInstanceOf<Answer.Wrong>()
    }

    @Test
    fun `what else was chosen, or a part of what was, may bring a row`() {
        fun chosen(
            heading: String,
            choosing: RowClaims.Choosing,
        ) = RowClaims.rowsObey(
            Claim(Relation.ROWS_OBEY, "n", column = heading, comparison = Comparison.IS, value = "Failed"),
            view(listOf(listOf("a", "Failed", "x"), listOf("b", "Done", "x"))) { facts ->
                facts.copy(columns = listOf("Name", heading, "Created").map { ListColumn(it) })
            },
            choosing,
        )
        chosen("Status", RowClaims.Choosing("Status", offered = listOf("Failed", "Done"))).shouldBeInstanceOf<Answer.Wrong>()
        chosen(
            "Status",
            RowClaims.Choosing("Status", others = listOf("Done"), offered = listOf("Failed", "Done")),
        ).shouldBeInstanceOf<Answer.Untold>()
        chosen(
            "Status",
            RowClaims.Choosing("Status", comparing = listOf("is not"), offered = listOf("Failed", "Done")),
        ).shouldBeInstanceOf<Answer.Untold>()
        chosen("Category", RowClaims.Choosing("Category", offered = listOf("Failed", "Done"))).shouldBeInstanceOf<Answer.Untold>()
        withClue("a group that holds others") {
            chosen("Status", RowClaims.Choosing("Status", offered = listOf("Failed", "Open"))).shouldBeInstanceOf<Answer.Untold>()
        }
        withClue("something narrower") {
            chosen("Status", RowClaims.Choosing("Payment status", offered = listOf("Failed", "Done"))).shouldBeInstanceOf<Answer.Untold>()
        }
        withClue("the nearest control that names a column") {
            chosen(
                "Status",
                RowClaims.Choosing("Failed", before = listOf("Filter", "Status", "Name"), offered = listOf("Failed", "Done")),
            ).shouldBeInstanceOf<Answer.Wrong>()
            chosen(
                "Status",
                RowClaims.Choosing("Failed", before = listOf("Name", "Status"), offered = listOf("Failed", "Done")),
            ).shouldBeInstanceOf<Answer.Untold>()
        }
    }

    @Test
    fun `a part of a name that stands elsewhere in the row proves nothing, unless the row is called so`() {
        val view = view(listOf(listOf("Maya Chen", "Maya Chen's boss", "maya@x.example"), listOf("Boris Ivanov", "Boris Petrov", "x")))

        fun other(
            sought: String,
            row: Int,
            field: String = "Search",
        ) = RowClaims.mayLookElsewhere(sought, sought.substringBefore(' '), view.rows[row], view, field)
        other("Maya Chen", 0) shouldBe null
        other("Maya Chen", 0, "Search by name") shouldBe null
        (other("Maya Chen", 0, "Search by e-mail") == null) shouldBe false
        (other("Boris Petrov", 1) == null) shouldBe false
        (other("Boris Petrov", 1, "Search by name") == null) shouldBe false
        for (field in listOf("Search emails", "Search email or phone", "Search created", "First name", "Surname", "Ad")) {
            withClue(field) { (other("Maya Chen", 0, field) == null) shouldBe false }
        }
        // Its last word may be about a column that is called otherwise.
        (other("Maya Chen", 0, "Search by name e-mail") == null) shouldBe false
    }

    @Test
    fun `a text that is cut may hold what is missed`() {
        val rows = listOf(listOf("A long na…", "1", "x"), listOf("name", "1", "x"))

        obey("Name", Comparison.CONTAINS, "name", rows).shouldBeInstanceOf<Answer.Untold>()
        obey("Name", Comparison.CONTAINS, "Anna", used = listOf("Name contains"), typed = true).shouldBeInstanceOf<Answer.Wrong>()
        obey("Name", Comparison.CONTAINS, "Anna", used = listOf("Name"), typed = true).shouldBeInstanceOf<Answer.Untold>()
    }

    @Test
    fun `nothing is said about a column that is not there, or a list without rows`() {
        obey("Owner", Comparison.IS, "Anna").shouldBeInstanceOf<Answer.Untold>()
        obey("Name", Comparison.IS, "Anna", rows = emptyList()).shouldBeInstanceOf<Answer.Untold>()
    }

    @Test
    fun `a blank cell without a heading at the end of every row moves no column, any other does`() {
        obey("Cost", Comparison.MORE, "15.25", all.map { it + "" }).shouldBeInstanceOf<Answer.Wrong>()
        obey("Cost", Comparison.MORE, "15.25", all.map { it + "x" }).shouldBeInstanceOf<Answer.Untold>()
        obey("Cost", Comparison.MORE, "15.25", listOf(all[0] + "", all[1])).shouldBeInstanceOf<Answer.Untold>()
    }

    @Test
    fun `blank cells are blank whatever stands for nothing`() {
        cost(Comparison.EMPTY, "", "-", "").shouldBeInstanceOf<Answer.Right>()
        cost(Comparison.EMPTY, "", "-", "7").shouldBeInstanceOf<Answer.Wrong>()
        cost(Comparison.NOT_EMPTY, "", "-", "7").shouldBeInstanceOf<Answer.Wrong>()
    }

    private fun sum(
        line: String,
        rows: List<List<String>> = all,
        most: Int = 4,
        vararg beside: String,
    ) = RowClaims.sum(line, "Cost", view(rows), most, rows.map { it.joinToString("\t") } + beside + line)

    @Test
    fun `a total that is not the sum is told`() {
        sum("Total: 1,295.75").shouldBeInstanceOf<Answer.Right>()
        sum("Total: 1,290.00").shouldBeInstanceOf<Answer.Wrong>()
        sum(
            "Total: 90.00",
            listOf(listOf("Desk", "50.00", "2024-03-01"), listOf("Lamp", "60.00", "2024-03-02")),
        ).shouldBeInstanceOf<Answer.Wrong>()
    }

    @Test
    fun `a total that may have another reason is not judged`() {
        fun priced(vararg cells: String) = cells.mapIndexed { i, cell -> listOf("n$i", cell, "x") }
        withClue("rounding") { sum("Total: 1,295.74").shouldBeInstanceOf<Answer.Untold>() }
        withClue("a whole total") { sum("Total: 1297").shouldBeInstanceOf<Answer.Untold>() }
        withClue("tax") { sum("Total: 1,529.00", beside = arrayOf("VAT: 233.25")).shouldBeInstanceOf<Answer.Untold>() }
        withClue("an amount beside it") { sum("Total: 1,529.00", beside = arrayOf("Extra 233.25")).shouldBeInstanceOf<Answer.Untold>() }
        withClue("a cancelled row") { sum("Total: 1,280.50").shouldBeInstanceOf<Answer.Untold>() }
        withClue("the latest rows only") { sum("Total: 9,000.00", most = 3).shouldBeInstanceOf<Answer.Untold>() }
        withClue("another currency") { sum("Total: 850 AZN", priced("$300", "$200")).shouldBeInstanceOf<Answer.Untold>() }
        withClue("no total") { sum("Average: 431.00").shouldBeInstanceOf<Answer.Untold>() }
        withClue("something else") { sum("Total revenue: 9,000.00").shouldBeInstanceOf<Answer.Untold>() }
        withClue("the number of rows") { sum("Total: 3").shouldBeInstanceOf<Answer.Untold>() }
        withClue("another column") {
            RowClaims
                .sum("Total: 40", "Cost", view(listOf(listOf("a", "100", "15"), listOf("b", "200", "25"))), 4, listOf("Total: 40"))
                .shouldBeInstanceOf<Answer.Untold>()
        }
        withClue("what was spent is taken away") { sum("Total: 170.00", priced("200.00", "30.00")).shouldBeInstanceOf<Answer.Untold>() }
        withClue("a quantity in the name") {
            sum(
                "Total: 26.00",
                listOf(listOf("Apples 2 kg", "3.00", "x"), listOf("Pears 5 kg", "4.00", "x")),
            ).shouldBeInstanceOf<Answer.Untold>()
            sum("Total: 19.00", listOf(listOf("Notebook x2", "7.00", "x"), listOf("Tea", "5.00", "x"))).shouldBeInstanceOf<Answer.Untold>()
        }
        withClue("a month and a year") {
            sum(
                "Total: 30.00",
                listOf(listOf("a", "20.00", "Monthly"), listOf("b", "120.00", "Yearly")),
            ).shouldBeInstanceOf<Answer.Untold>()
        }
        withClue("amounts in two currencies") {
            sum("Total: 318.00", listOf(listOf("a", "100", "USD"), listOf("b", "200", "EUR"))).shouldBeInstanceOf<Answer.Untold>()
        }
        for (heads in listOf(listOf("In", "Cost", "Out"), listOf("Room", "Cost", "Number of nights"))) {
            withClue(heads) {
                val stays = listOf(listOf("2024-03-01", "50.00", "2024-03-04"), listOf("2024-03-01", "70.00", "2024-03-03"))
                val view = view(stays) { it.copy(columns = heads.map { name -> ListColumn(name) }) }
                val nights =
                    view(listOf(listOf("a", "50.00", "3"), listOf("b", "70.00", "2"))) {
                        it.copy(columns = heads.map { name -> ListColumn(name) })
                    }
                RowClaims
                    .sum(
                        "Total: 290.00",
                        "Cost",
                        if (heads.first() ==
                            "In"
                        ) {
                            view
                        } else {
                            nights
                        },
                        4,
                        emptyList(),
                    ).shouldBeInstanceOf<Answer.Untold>()
            }
        }
        withClue("other numbers in the rows") {
            sum("Total: 165.00", listOf(listOf("a", "50.00", "1:30"), listOf("b", "60.00", "1:30"))).shouldBeInstanceOf<Answer.Untold>()
        }
        withClue("a number nobody reads") {
            sum("Total: 5", priced("1" + "0".repeat(100_000), "2")).shouldBeInstanceOf<Answer.Untold>()
        }
        withClue("two numbers") { sum("3 rows, total 1,290.00").shouldBeInstanceOf<Answer.Untold>() }
    }

    @Test
    fun `only a line that says what it counts is compared with the rows, and only where they are all there`() {
        val paged = view(all) { it.copy(paging = ListPaging(next = "#next")) }

        RowClaims.count("5 results", view(all), 4, emptyList()).shouldBeInstanceOf<Answer.Wrong>()
        RowClaims.count("3 results", view(all), 4, emptyList()).shouldBeInstanceOf<Answer.Right>()
        RowClaims.count("57 results", paged, 4, emptyList()).shouldBeInstanceOf<Answer.Untold>()
        RowClaims.count("Total orders: 57", view(all), 3, emptyList()).shouldBeInstanceOf<Answer.Untold>()
        RowClaims.count("Failed: 1", view(all), 4, emptyList()).shouldBeInstanceOf<Answer.Untold>()
        RowClaims.count("5 results", view(all), 4, listOf("Jobs 3", "Notes 2")).shouldBeInstanceOf<Answer.Untold>()
        RowClaims.count("5 results", view(all), 4, listOf("Jobs 3", "Notes 9")).shouldBeInstanceOf<Answer.Wrong>()
        RowClaims.count("Jobs: 1.2k", view(all), 4, emptyList()).shouldBeInstanceOf<Answer.Untold>()
    }

    private fun page(text: String) = PageSnapshot("/jobs", "Jobs", emptyList(), text)

    @Test
    fun `a search is judged only where nothing else explains that the row is gone`() {
        val none = view(emptyList()) { it.copy(saysNone = true) }
        val row = requireNotNull(RowClaims.rowCalled("anna lee", view(all)))

        fun finds(
            after: ListView?,
            text: String = "No results",
        ) = RowClaims.finds("Anna Lee", row, after, page(text))

        finds(none).shouldBeInstanceOf<Answer.Wrong>()
        finds(none, "No results for \"Anna Lee\"").shouldBeInstanceOf<Answer.Wrong>()
        finds(view(all.takeLast(1))).shouldBeInstanceOf<Answer.Right>()
        withClue("cards instead of a table") {
            finds(
                view(emptyList()) { it.copy(saysNone = true, lost = true) },
                "0 items\nAnna Lee, clerk",
            ).shouldBeInstanceOf<Answer.Untold>()
        }
        withClue("another page") {
            finds(view(all.take(2)) { it.copy(paging = ListPaging(next = "#next")) }).shouldBeInstanceOf<Answer.Untold>()
        }
        withClue("it may still load") { finds(null).shouldBeInstanceOf<Answer.Untold>() }
        RowClaims.rowCalled("nna Le", view(all)) shouldBe null
    }

    @Test
    fun `a part to search for is shorter than the text and long enough to tell something`() {
        RowClaims.partOf("Anna Petrova") shouldBe "Anna"
        RowClaims.partOf("Al Capone") shouldBe "Al Cap"
        RowClaims.partOf("Metabase") shouldBe "Metab"
        RowClaims.partOf("Bob") shouldBe null
        RowClaims.partOf("120.50") shouldBe null
        RowClaims.partOf("A long na…") shouldBe null
    }

    private companion object {
        /** How a page says each of them. */
        val WORDS =
            mapOf(
                Comparison.IS_NOT to "is not",
                Comparison.NOT_CONTAINS to "does not contain, not",
                Comparison.STARTS to "starts with",
                Comparison.ENDS to "ends with",
                Comparison.MORE to "greater than",
                Comparison.AT_LEAST to "at least",
                Comparison.LESS to "less than",
                Comparison.AT_MOST to "at most",
                Comparison.EMPTY to "is empty",
                Comparison.NOT_EMPTY to "not empty",
            )
    }
}
