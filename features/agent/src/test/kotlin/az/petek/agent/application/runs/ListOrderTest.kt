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
import az.petek.browser.domain.ListFacts
import az.petek.browser.domain.ListLink
import az.petek.browser.domain.ListRow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.text.Collator
import java.util.Locale
import kotlin.random.Random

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
        ways("Printer", "apple", "zebra", "door", "table", "lamp")!!.shouldBeEmpty()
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
        for (label in listOf("A-Z", "Title: A to Z", "Alphabetically, A-Z", "Ad (A-Z)", "По названию: А–Я", "İsme göre (A-Z)")) {
            withClue(label) { wish(label, "Name", "Brand") shouldBe (SortWish.By.NAME to Way.UP) }
        }
        wish("Brand A-Z", "Name", "Brand") shouldBe (SortWish.By.COLUMN to Way.UP)
        for (label in listOf("Brand name A-Z", "Category name: A to Z")) withClue(label) { wish(label, "Name", "Price").shouldBeNull() }
        for (label in listOf("Brand A-Z", "City: A to Z", "Marka (A-Z)", "Бренд: А–Я")) withClue(label) { wish(label).shouldBeNull() }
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
        said("20 из 57 записей") shouldBe (20 to 57)
        said("Göstərilir: 20 / 57 nəticə") shouldBe (20 to 57)
        for (other in listOf(
            "2 of 5 items completed",
            "Used 3 of 10 items",
            "3 of 6 items in stock",
            "2 of 5 rows have errors",
            "2 / 5 element tamamlandı",
            "Выполнено 2 из 5 элементов",
            "Tamamlandı 2/5 öğe",
        )) {
            withClue(other) { said(other).shouldBeNull() }
        }
        for (ticks in listOf(
            "0 of 100 row(s) selected.",
            "0 of 10 items selected",
            "3 of 10 rows selected",
            "Выбрано 2 из 57 записей",
            "2 / 10 sətir seçilib",
        )) {
            withClue(ticks) { said(ticks).shouldBeNull() }
        }
        said("0 of 10 items").shouldBeNull()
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

    @Test
    fun `a bare number below the rows shown is somebody else's, a total that says so is not`() {
        fun said(vararg lines: String) = ListView.statedIn(lines.toList(), rows = 12)?.total
        said("2 items").shouldBeNull()
        said("0 items").shouldBeNull()
        said("2 items", "12 results") shouldBe 12
        said("Found 2 items") shouldBe 2
        said("2 nəticə tapıldı") shouldBe 2
        said("Всего 2 записи") shouldBe 2
        said("Toplam 2 kayıt") shouldBe 2
        said("23 results") shouldBe 23
    }

    @Test
    fun `names in the order of the Azerbaijani alphabet are in order`() {
        ways("Elnur", "Əli", "Fuad") shouldBe setOf(Way.UP)
        ways("Kamran", "Qədir", "Leyla") shouldBe setOf(Way.UP)
        ways("Çinarə", "Dilarə", "Əli", "Fuad", "Şəfa", "Tural") shouldBe setOf(Way.UP)
        ways("Xəyal", "Iradə", "İlqar", "Jalə") shouldBe setOf(Way.UP)
        ways("Zaur", "Ülvi", "Ulduz", "Əli") shouldBe setOf(Way.DOWN)
        ways("Tural", "Əli", "Fuad", "Bahar", "Zaur", "Aysel", "Kamran", "Dilarə")!!.shouldBeEmpty()
    }

    @Test
    fun `orders of other alphabets are orders too`() {
        for (column in listOf(
            listOf("Авто", "Чайник", "Apple", "Bosch"),
            listOf("Aysel", "Elnur", "Ələkbər", "Həmid O.", "Leyla", "Murad", "Ömər Ünlü", "Oqtay", "Yusif", "Zaur"),
            listOf("İpek", "Irmak", "Işıl", "istanbul"),
        )) {
            withClue(column) { (ways(*column.toTypedArray())?.contains(Way.UP) ?: true) shouldBe true }
        }
    }

    @Test
    fun `people with two surnames go by the first of them`() {
        val lists =
            listOf(
                "Pedro Alonso Vega, Ana Benítez Cruz, Zoe Castro Prieto, Marta Díaz Blanco, Luis Fernández Prado, Diego Herrera Alba, " +
                    "Raúl López Vidal, Elena Martín Bravo",
                "Zeynep Aydın Kaya, Mehmet Bulut, Fatma Demir Arslan, Pelin Erdem, Ali Kaplan, Tuba Koç Bayram, Hakan Polat, " +
                    "Berna Tekin Aksoy",
                "Pedro Alonso Vega, Ana María Blanco Ruiz, Luis Delgado Marín, Marta Elena Fuentes Pérez, Eva Herrera Lara, " +
                    "Pablo Andrés Medina Torres, Laura Navarro Blanco, Rosa María Prieto Vidal",
            )
        lists.forEach { names -> withClue(names) { ListOrder.ways(names.split(", ").map { ListCell(it) })?.isEmpty() shouldBe null } }
    }

    @Test
    fun `a list sorted by any language is never out of order, and a shuffled one is found`() {
        val random = Random(7)
        val alphabets =
            listOf(
                "abcçdeəfgğhxıijkqlmnoöprsştuüvyz",
                "abcçdefgğhıijklmnoöprsştuüvyz",
                "abcdefghijklmnopqrstuvwxyz",
                "абвгдеёжзийклмнопрстуфхцчшщъыьэюя",
            )

        fun word(letters: String) =
            (1..random.nextInt(2, 8)).map { letters.random(random) }.joinToString("").let {
                if (random.nextInt(5) == 0) it else it.replaceFirstChar(Char::uppercase)
            }

        fun name(letters: String) = (1..random.nextInt(1, 4)).joinToString(if (random.nextInt(9) == 0) "-" else " ") { word(letters) }
        val orders: List<Comparator<String>> =
            listOf("az", "tr", "ru", "en", "de", "").flatMap { language ->
                listOf(Collator.PRIMARY, Collator.TERTIARY).map { strength ->
                    val collator = Collator.getInstance(Locale.forLanguageTag(language)).also { it.strength = strength }
                    Comparator<String> { one, other -> collator.compare(one, other) }
                }
            } + naturalOrder<String>()
        repeat(1500) { round ->
            val letters = alphabets.shuffled(random).take(random.nextInt(1, 4))
            val names = List(random.nextInt(3, 30)) { name(letters.random(random)) }.distinct()
            val sorted = names.sortedWith(orders.random(random))
            withClue("$round: $sorted") {
                ListOrder.ways(sorted.map { ListCell(it) })?.isNotEmpty() ?: true shouldBe true
                ListOrder.ways(sorted.reversed().map { ListCell(it) })?.isNotEmpty() ?: true shouldBe true
            }
        }
        val shuffled = (1..200).count { ListOrder.ways(List(40) { ListCell(name(alphabets[2])) })?.isEmpty() == true }
        withClue(shuffled) { (shuffled > 150) shouldBe true }
    }

    @Test
    fun `a billion is no byte, and a day without a year no number`() {
        ways("$800M", "$950M", "$1.2B", "$3B") shouldBe setOf(Way.UP)
        ways("950", "1.2K", "3M", "1B") shouldBe setOf(Way.UP)
        ways("500 B", "2 K", "3 M") shouldBe setOf(Way.UP)
        ways("900 KB", "1023 KB", "1 MB") shouldBe setOf(Way.UP)
        ways("$3B", "$950M", "$1.2B")!!.shouldBeEmpty()
        ways("28.02", "01.03", "15.04").shouldBeNull()
        ways("15.01", "03.02", "01.03", name = "Date").shouldBeNull()
        ways("28.02", "01.03", "15.04", name = "Price")!!.shouldBeEmpty()
        ways("28.02", "01.03", "15.40")!!.shouldBeEmpty()
    }

    @Test
    fun `only the day a thing was made or changed makes it new`() {
        for (label in listOf(
            "Recently viewed",
            "Recently active",
            "Latest activity",
            "Latest reply",
            "Most recently used",
            "Recently sold",
            "Недавно просмотренные",
            "Son baxılan ən yeni",
        )) {
            withClue(label) { SortWish.of(label, listOf("Title", "Created")).shouldBeNull() }
        }
        for (label in listOf(
            "Newest",
            "Latest first",
            "Recent",
            "Most recent",
            "Recently added",
            "Date created (newest)",
            "Ən yeni",
            "Əvvəlcə yenilər",
            "Сначала новые",
            "Недавно добавленные",
            "En yeni",
            "Newest published",
        )) {
            withClue(label) { SortWish.of(label)?.let { it.by to it.way } shouldBe (SortWish.By.DATE to Way.DOWN) }
        }
    }

    @Test
    fun `values no rule can compare are not put in order as words`() {
        for (column in listOf(
            listOf("Free", "$5", "$10", "$20"),
            listOf("$20", "$10", "$5", "Contact us"),
            listOf("Mar 2025", "Apr 2025", "May 2025", "Jun 2025"),
            listOf("Yanvar 2025", "Fevral 2025", "Mart 2025"),
            listOf("Mon, 3 Mar", "Wed, 5 Mar", "Sat, 8 Mar"),
            listOf("2 aprel 2025-ci il", "8 may 2025-ci il", "1 iyun 2025-ci il", "5 iyul 2025-ci il"),
            listOf("3/10", "5/10", "4/5"),
            listOf("$1,200.00", "€900.00", "£950.00", "$2,000.00", "€2,100.00"),
            listOf("Март", "Апрель", "Май"),
            listOf("10", "unknown", "7", "12"),
        )) {
            withClue(column) { ways(*column.toTypedArray()).shouldBeNull() }
        }
    }

    @Test
    fun `a cell of several lines may be sorted by any of them, a title without its article, a singer by the only name`() {
        ways("ZA\nAnn Zimmer\nq@site.test", "BC\nBob Cole\na@site.test", "KD\nCarl Dorn\nz@site.test") shouldBe setOf(Way.UP)
        ways("The Alchemist", "Brave New World", "The Castle", "Dune") shouldBe setOf(Way.UP)
        ways("Cher", "Ann Smith", "Bob Taylor", "Al Young") shouldBe setOf(Way.UP)
    }

    @Test
    fun `a card is sorted by the date that says it is when the thing was made`() {
        fun date(
            label: String,
            vararg leaves: String,
        ) = SortWish
            .of(label)!!
            .column(ListView(ListFacts("m", listOf(ListRow("/1", "text", leaves = leaves.toList()))), "/list"))
            ?.single()
            ?.text
        date("Newest", "Lamp", "Added", "3 Mar 2025") shouldBe "3 Mar 2025"
        date("Newest", "Added on Mar 3, 2025", "Due", "2025-04-01") shouldBe "Mar 3, 2025"
        date("Ən yeni", "Əlavə olunub: 03.03.2025") shouldBe "03.03.2025"
        date("Newest", "3 Mar 2025").shouldBeNull()
        date("Newest", "Due", "3 Mar 2025").shouldBeNull()
        date("Newest", "Updated", "3 Mar 2025").shouldBeNull()
        date("Recently updated", "Updated", "3 Mar 2025") shouldBe "3 Mar 2025"
    }

    @Test
    fun `a deed is told from a status and from a page to read`() {
        for (label in listOf(
            "Delete",
            "Empty trash",
            "Archive",
            "Edit",
            "Sil",
            "Arxivlə",
            "Redaktə et",
            "Удалить",
            "Очистить",
            "Düzenle",
            "Log out",
        )) {
            withClue(label) { ListActs.does(label) shouldBe true }
        }
        for (label in listOf(
            "Open",
            "Closed",
            "Deleted",
            "Approved",
            "Cancelled",
            "Archived",
            "Unread",
            "Bağlı",
            "Удалённые",
            "Silinmiş",
        )) {
            withClue(label) { ListActs.does(label) shouldBe false }
        }

        fun filter(address: String) = ListActs.does("Three", address, "https://site.test/archive?state=open")
        for (address in listOf(
            "?delete=1",
            "?archive=1",
            "?clear=1",
            "?empty_trash=1",
            "/archive/clear",
            "?action=remove",
            "?deleteAll=1",
        )) {
            withClue(address) { filter(address) shouldBe true }
        }
        for (address in listOf("?state=approved", "/archive?state=open&page=2", "?sort=cancel", "/archive")) {
            withClue(address) { filter(address) shouldBe false }
        }

        fun row(
            text: String,
            address: String,
            name: String = text,
        ) = ListActs.opening(listOf(ListRow("", name, links = listOf(ListLink("a", text, address)))), "https://site.test/orders") != null
        row("Order 5", "/orders/5") shouldBe true
        row("View", "/orders/5") shouldBe true
        row("5", "/orders/5/delete") shouldBe false
        row("×", "/orders/5") shouldBe false
        row("Approve", "/orders/5") shouldBe false
        row("Order 5", "/orders?open=5") shouldBe false
        row("Blue lamp", "/goods/blue-lamp") shouldBe true
        row("Blue lamp", "/goods/other") shouldBe false
        for (view in listOf("View", "Details", "Bax", "Ətraflı", "Подробнее", "Görüntüle")) {
            withClue(view) { row(view, "/orders/5", "Lamp") shouldBe true }
        }
        row("View", "/orders/5/details", "Lamp") shouldBe true
        row("View", "/item.php?id=5", "Lamp") shouldBe true
        for ((text, address) in listOf(
            "Complete" to "/complete/5",
            "Update" to "/orders/5/update",
            "Done" to "/orders/5/done",
            "Restart" to "/servers/1/restart",
            "Stop" to "/servers/1",
            "Run" to "/run/5",
            "Hide" to "/hide?id=5",
            "Follow" to "/people/5",
            "Refund" to "/refunds/5",
            "Завершить" to "/tasks/5",
            "Dayandır" to "/tasks/5",
            "Tamamla" to "/tasks/5",
            "View" to "/item.php?op=del&id=7",
            "View" to "/index.php?page=delete&id=5",
            "View" to "/orders/5/finish",
            "View" to "/hide?id=5",
            "View" to "/jobs/trigger/7",
            "View" to "/people/promote/7",
            "View" to "/tickets/open/5",
        )) {
            withClue("$text $address") { row(text, address, "Lamp") shouldBe false }
        }
        // The one row whose button says something else is not called by it.
        val tasks =
            listOf("Done", "Done", "Undo").mapIndexed { at, said ->
                ListRow("", said, leaves = listOf(said), links = listOf(ListLink("a", said, "/tasks/$at/${said.lowercase()}")))
            }
        ListActs.opening(tasks, "https://site.test/tasks").shouldBeNull()
        for ((text, address) in listOf("Undo" to "/tasks/3/undo", "Start" to "/servers/1/start", "Ping" to "/servers/1/ping")) {
            withClue(address) { row(text, address) shouldBe false }
        }
        row("Backup", "/jobs/trigger/7") shouldBe false
        // What every row says is no name.
        val rows = listOf("4", "5").map { ListRow("", "Go", leaves = listOf("Go"), links = listOf(ListLink("a", "Go", "/x/$it"))) }
        ListActs.opening(rows, "https://site.test/orders").shouldBeNull()
    }
}
