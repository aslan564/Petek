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

package az.petek.browser.infrastructure

import az.petek.browser.domain.AccessFacts
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.BrowserTopology
import az.petek.browser.domain.FaintText
import az.petek.browser.domain.LayerFact
import az.petek.browser.domain.ListControl
import az.petek.browser.domain.OverlapFact
import az.petek.browser.domain.SessionOptions
import az.petek.browser.domain.TextWatch
import az.petek.core.time.SystemHarnessClock
import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.withClue
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.seconds

/** What a list entry says, buttons nobody can press and the names of choices, in real Chromium. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PageReadingTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory

    private val site =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { exchange ->
                val body = (PAGES + MEANT_TO_OVERLAP).getValue(exchange.requestURI.path).toByteArray()
                exchange.responseHeaders.add(
                    "Content-Type",
                    if (exchange.requestURI.path == "/feed") "text/plain; charset=utf-8" else "text/html; charset=utf-8",
                )
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.write(body)
                exchange.close()
            }
            start()
        }

    @BeforeAll
    fun startEngine() =
        runBlocking<Unit> {
            sessions = engine.start(BrowserEngineConfig(topology = BrowserTopology.SHARED_SERVER))
        }

    @AfterAll
    fun stopEngine() {
        runBlocking { engine.stop() }
        site.stop(0)
    }

    private fun opened(
        path: String,
        check: suspend (BrowserSession) -> Unit,
    ) = runBlocking<Unit> {
        val url = URI("http://127.0.0.1:${site.address.port}")
        val session = sessions.open(SessionOptions("tester", url, defaultTimeout = 5.seconds))
        try {
            session.navigate(path)
            check(session)
        } finally {
            session.close()
        }
    }

    @Test
    fun `a link carries what its list entry says`() =
        opened("/list") { session ->
            session.pageFacts()!!.links.map { it.text to it.row.lines().filter(String::isNotEmpty) } shouldBe
                listOf("Home" to emptyList(), "Tea" to listOf("Tea", "3 AZN"))
        }

    @Test
    fun `a button under something fixed to the screen is told, and one that can be scrolled free is not`() =
        opened("/covered") { session ->
            session.pageFacts()!!.coveredButtons shouldBe listOf("Buy")
            session.pageFacts()!!.sizedForPhones shouldBe false

            session.navigate("/bar")
            session.pageFacts()!!.coveredButtons shouldBe emptyList()
            session.navigate("/dialog")
            session.pageFacts()!!.coveredButtons shouldBe emptyList()
        }

    @Test
    fun `a field tells what stands in it, and a choice how the page names it`() =
        opened("/fields") { session ->
            val (kind, count, secret) = session.formFields("#send")!!

            kind.label shouldBe "Kind"
            kind.options shouldBe listOf("l", "w")
            kind.optionLabels shouldBe listOf("Light", "Wood")
            kind.value shouldBe "w"
            count.value shouldBe "2"
            secret.value shouldBe ""
        }

    @Test
    fun `a field is read as it stands now, not as the page was sent`() =
        opened("/live") { session ->
            session.fillSelector("#amount", "250,00")
            session.fillSelector("#note", "typed")
            session.fillSelector("#secret", "hidden-pass")

            session.fieldValue("#amount") shouldBe "250,00"
            session.fieldValue("#note") shouldBe "typed"
            session.fieldValue("#total") shouldBe "worked out"
            session.fieldValue("#kind") shouldBe "Wood"
            session.fieldValue("#secret") shouldBe null
            session.fieldValue("h1") shouldBe null
            session.fieldValue("#none") shouldBe null

            session.readAttribute("#box", "checked") shouldBe null
            session.clickSelector("#box")
            session.readAttribute("#box", "checked") shouldBe ""
            session.clickSelector("#box")
            session.readAttribute("#box", "checked") shouldBe null
        }

    @Test
    fun `a text field that means a number is told apart from a name, a date and a card number`() =
        opened("/numbers") { session ->
            val fields = session.formFields("#send")!!

            fields.filter { it.numeric }.map { it.label } shouldBe listOf("Suma", "Rate", "Months", "Pin")
            fields.single { it.label == "Loan" }.let { it.min to it.max } shouldBe ("500" to "9000")
        }

    @Test
    fun `a value that is read shortened, or on one line instead of several, is not all that stands in the field`() =
        opened("/long") { session ->
            session.formFields("#send")!!.map { it.label to it.exact } shouldBe
                listOf("Short" to true, "Long" to false, "Lines" to false, "Blanks" to false, "Secret" to true)
        }

    @Test
    fun `the boxes that pick the rows of a list are no fields of a form`() =
        opened("/rows") { session ->
            session.formFields("#go")!!.map { it.label } shouldBe listOf("Search")
            session.formFields("#send")!!.map { it.label } shouldBe listOf("Terms", "City")
        }

    @Test
    fun `forms of one part of the page, told apart by a heading, keep their own fields without a form element`() =
        opened("/parts") { session ->
            session.formFields("#in")!!.map { it.label } shouldBe listOf("Mail", "Password")
            session.formFields("#verify")!!.map { it.label } shouldBe listOf("Code")
            // Headings inside one form split nothing, nor does a button that only helps to fill it in.
            session.formFields("#post")!!.map { it.label } shouldBe listOf("Post")
            session.formFields("#order")!!.map { it.label } shouldBe listOf("Name", "City", "Street")
        }

    @Test
    fun `a field tells whose row it stands in, and nothing when its form holds several things`() =
        opened("/owned") { session ->
            session.formFields("#save")!!.map { it.beside } shouldBe listOf("Tea 2", "3 Pətək yoxlaması")
            session.formFields("#all")!!.map { it.beside } shouldBe listOf("", "")
        }

    @Test
    fun `a button is found by the name the page shows, whatever an icon font and capitals make of it`() =
        opened("/icons") { session ->
            val shown = session.snapshot().elements.map { it.name }
            shown.map { it.filter { char -> char.code !in 0xE000..0xF8FF }.trim() } shouldBe
                listOf("ADD TO CART", "INİTİALİZE", "a/b (c)", "Add to cart now")

            shown.forEach { session.count("role=button[name=\"$it\"]") shouldBe 1 }
            session.count("role=button[name=\"Add to\"]") shouldBe 0
            session.clickSelector("role=button[name=\"add to cart\"]")
            session.waitForText("Taken", 2.seconds).found shouldBe true
        }

    /** The style shows "Initialize" as "INİTİALİZE" and "Qızıl" as "QIZIL": the browser follows the page's language. */
    @Test
    fun `words a style shows in Azerbaijani capitals are the words they were written as`() =
        opened("/capitals") { session ->
            session.snapshot().visibleText shouldContain "INİTİALİZE THE QIZIL PRİNTER"
            for (text in listOf("Initialize the qızıl printer", "INITIALIZE THE QIZIL PRINTER", "İNİTİALİZE")) {
                session.isTextVisible(text) shouldBe true
                session.isTextVisible(text, exact = true) shouldBe true
                session.waitForText(text, 1.seconds).found shouldBe true
                session.watchText("watch", text) shouldBe TextWatch.WasThere
            }
            session.isTextVisible("Initialize the printer") shouldBe false
            session.rowsWith("Qızıl sikkə")?.rows shouldBe 1
            session.snapshot().matching("initialize").map { it.name } shouldBe listOf("INİTİALİZE")
            // What the explorer writes down of the page is found again.
            for (selector in listOf("role=button[name=\"İNİTİALİZE\"]", ":text-is(\"QIZIL SİKKƏ\")", ":text-is(\"Qızıl sikkə\")")) {
                session.isSelectorVisible(selector) shouldBe true
            }
            session.isSelectorVisible(":text-is(\"Qızıl\")") shouldBe false
        }

    @Test
    fun `an entry of a list of equal buttons has no form, and takes no field of the page around it`() =
        opened("/shop") { session ->
            session.formFields("role=button[name=\"Add to cart\"]").orEmpty().map { it.label } shouldBe emptyList()
            // Two buttons of one form, above and below its fields, are no list.
            session.formFields("role=button[name=\"Save\"]").orEmpty().map { it.label } shouldBe listOf("Title")
            // The button a visitor sees, not a hidden twin of it.
            session.formFields(".send").orEmpty().map { it.label } shouldBe listOf("Shown")
            session.readAttribute(".send", "disabled") shouldBe null
        }

    @Test
    fun `a button without a box of its own and one far down the page are listed by their names`() =
        opened("/unboxed") { session ->
            session.snapshot().elements.map { "${it.role} ${it.name}" } shouldBe
                listOf("textbox Amount", "button Count", "button Count all")

            session.click(
                session
                    .snapshot()
                    .elements
                    .first { it.name == "Count" }
                    .ref,
            )
            session.waitForText("Counted", 2.seconds).found shouldBe true
        }

    @Test
    fun `a button shown only under the pointer can be pressed after a hover`() =
        opened("/hover") { session ->
            session.isSelectorVisible("#read") shouldBe false

            session.hoverSelector("#row")
            session.clickSelector("#read")

            session.waitForText("Marked", 2.seconds).found shouldBe true
        }

    @Test
    fun `a page that takes the phone's width by script a moment later is not told as too wide`() =
        opened("/settles") { session ->
            session.horizontalOverflow(375, 812) shouldBe 0

            session.navigate("/wide")
            (session.horizontalOverflow(375, 812) ?: 0) shouldBeGreaterThan 0
        }

    @Test
    fun `two controls lying over each other on a phone are told, and only while the screen is narrow`() =
        opened("/overlap") { session ->
            session.pageFacts()?.overlaps shouldBe emptyList()

            session.resizeViewport(375, 812)
            session.pageFacts()?.overlaps shouldBe listOf(OverlapFact("Buy", "Search"), OverlapFact("Code", "Send"))
        }

    @Test
    fun `controls that are meant to lie over each other are not told as overlapping`() {
        MEANT_TO_OVERLAP.keys.forEach { path ->
            opened(path) { session ->
                session.resizeViewport(375, 812)
                withClue(path) { session.pageFacts()?.overlaps shouldBe emptyList() }
            }
        }
    }

    @Test
    fun `texts drawn over each other on a phone are told`() =
        opened("/texts-overlap") { session ->
            session.pageFacts()?.textOverlaps shouldBe emptyList()

            session.resizeViewport(375, 812)
            session.pageFacts()?.textOverlaps shouldBe listOf(OverlapFact("A long name of a branch", "Updated yesterday"))
        }

    @Test
    fun `a button painted over the end of a heading is told, one beside it is not`() =
        opened("/heading-covered") { session ->
            session.pageFacts()?.textOverlaps shouldBe emptyList()

            session.resizeViewport(375, 812)
            session.pageFacts()?.textOverlaps shouldBe listOf(OverlapFact("All the people of this site (Total: 3)", "Add a person"))
        }

    @Test
    fun `a field of a part that is switched off is none of the form`() =
        opened("/switched-off") { session ->
            session.formFields("#save").orEmpty().map { it.label } shouldBe listOf("Name", "Check it")
        }

    @Test
    fun `where a list of choices is searched is no field of the form, a named one is`() =
        opened("/choices") { session ->
            session.formFields("#save").orEmpty().map { it.label } shouldBe listOf("Name", "Town")
        }

    @Test
    fun `a feed is no page to judge, and an anchor of a text a user wrote is found by its marked id`() {
        opened("/feed") { session -> session.pageFacts() shouldBe null }
        opened("/marked-ids") { session -> session.pageFacts()?.missingAnchors shouldBe listOf("#nowhere") }
    }

    @Test
    fun `texts cut off without a sign are told, a folded, scrolled or shortened one is not`() =
        opened("/texts-cut") { session ->
            session.pageFacts()?.clippedTexts shouldBe listOf("A name nobody can read whole", "Delete", "Squeezed to nothing")
            session.pageFacts()?.textOverlaps shouldBe emptyList()
        }

    @Test
    fun `the words of a menu that is shut are not cut off, whether it is folded or waits beside the screen`() =
        opened("/menus-shut") { session ->
            session.pageFacts()?.clippedTexts shouldBe listOf("Really cut before its end")
        }

    @Test
    fun `a label of which three letters or fewer are left before its dots is told, a longer rest or a short word is not`() =
        opened("/texts-squeezed") { session ->
            session.pageFacts()?.clippedTexts shouldBe
                listOf("Commands", "Sidebar items", "Workspace", "Invoices", "istifadəçilər", "Settings", "Calendar") +
                listOf("إعدادات الحساب", "Invitations")
        }

    @Test
    fun `a text cut off further down or aside in a part that scrolls, or under a link over its whole card, is told`() =
        opened("/cut-further-down") { session ->
            session.pageFacts()?.clippedTexts shouldBe listOf("A name far down the page", "A name far aside", "A name on a card")
        }

    @Test
    fun `what a screen reader or a keyboard cannot use is told, and a page made for everybody has nothing of it`() {
        opened("/for-the-mouse") { session ->
            session.accessFacts() shouldBe
                AccessFacts(
                    unnamedFields = listOf("Your e-mail", "Sum *"),
                    unnamedControls = 1,
                    nearUnnamed = listOf("Blue mug"),
                    signs = listOf("+"),
                    mouseOnly = 2,
                    firstMouseOnly = listOf("Blue mug", "Green mug"),
                    tabJump = "Send" to "Your e-mail",
                    starred = listOf("Sum *"),
                    faint = listOf(FaintText("Sold out", 1.3)),
                )
        }
        opened("/for-everybody") { session -> session.accessFacts() shouldBe AccessFacts() }
        opened("/named-by-a-heading") { session -> session.accessFacts()?.unnamedFields shouldBe listOf("Your town", "Sum") }
    }

    @Test
    fun `a menu that opens outside a phone's screen is told, one inside it or a folded part of the page is not`() =
        opened("/menus") { session ->
            session.resizeViewport(375, 812)
            session.layersOutside() shouldBe listOf(LayerFact("Assignee", "left", 60))
            session.currentUrl() shouldEndWith "/menus"
        }

    @Test
    fun `two fields for the least and the most are a range with the words around them, a form that sends something is none`() =
        opened("/ranges") { session ->
            val ranges = session.rangeFilters()
            ranges.map { listOf(it.least, it.most, it.submit) } shouldBe listOf(listOf("#a1", "#a2", "#go"), listOf("#b1", "#b2", null))
            ranges.map { it.takesText } shouldBe listOf(true, false)
            ranges.map { it.name } shouldBe listOf("price", "weight")
        }

    @Test
    fun `a range whose form leads elsewhere is none, and one that Enter would send by another button is never applied`() =
        opened("/ranges-sent") { session ->
            session.rangeFilters().map { it.least to it.submit } shouldBe
                listOf("#c1" to "", "#d1" to "", "#e1" to "", "#g1" to "", "#h1" to null, "#i1" to "")
        }

    @Test
    fun `a range is about what stands nearest to it, and about nothing where the page says two things`() =
        opened("/ranges-named") { session ->
            session.rangeFilters().map { it.name } shouldBe
                listOf("amount", "price per m²", "unit price", "", "", "price")
        }

    @Test
    fun `a range whose own words say less than what stands beside them is about nothing known`() =
        opened("/ranges-narrower") { session ->
            session.rangeFilters().map { it.name } shouldBe listOf("", "", "", "", "", "price")
        }

    @Test
    fun `a label of the pair does not hide the line over it that says more`() =
        opened("/ranges-labelled") { session ->
            session.rangeFilters().map { it.name } shouldBe listOf("", "", "", "", "", "price")
        }

    @Test
    fun `a range of another language is about its own word`() =
        opened("/ranges-az") { session -> session.rangeFilters().map { it.name } shouldBe listOf("qiymət") }

    @Test
    fun `a grid drawn on a canvas is read from the table inside it, and nothing of it can be pressed`() =
        opened("/drawn") { session ->
            val list = session.listFacts()!!
            list.rows.map { row -> row.cells.map { it.text } } shouldBe listOf(listOf("Spring", "10"), listOf("Autumn", "20"))
            list.columns.map { it.text to it.press } shouldBe listOf("Name" to null, "Value" to null)
        }

    @Test
    fun `rows of one cell that name things are a list, the tabs over them are none`() =
        opened("/table-narrow") { session ->
            session
                .listFacts()
                ?.rows
                .orEmpty()
                .map { it.title } shouldBe listOf("v1.0", "v1.1")
        }

    @Test
    fun `a table with a search over it is a list even when it holds one row`() =
        opened("/table-one") { session ->
            session
                .listFacts()
                ?.rows
                .orEmpty()
                .map { it.title } shouldBe listOf("harbor")
        }

    @Test
    fun `a thing whose name is blanks has none, whatever stands beside it`() =
        opened("/list-nameless") { session ->
            session.listFacts()!!.rows.map { it.title } shouldBe listOf("Harbour", "", "Orchard")
        }

    @Test
    fun `what every link of the page carries along chooses nothing, and a link in a row asks for what it names`() =
        opened("/list-carried") { session ->
            val list = session.listFacts()!!

            // "Open" is what the page shows already.
            list.controls.map { it.type to it.label } shouldBe
                listOf(
                    ListControl.Type.LINK to "Mine",
                    ListControl.Type.LINK to "Closed",
                    ListControl.Type.SORT to "Oldest",
                )
            list.ways.map { it.label } shouldBe listOf("Mine", "Open", "Closed", "Oldest")
            list.chips.map { it.label } shouldBe listOf("wood")
        }

    @Test
    fun `a list with one thing, rows that can only be pressed and headings that note a sorting are read`() {
        opened("/list-one?sort=new") { session ->
            val list = session.listFacts()!!
            // The counter of the row is no name of it.
            list.rows.map { it.title } shouldBe listOf("Printer jam")
            list.ways.map { it.label } shouldBe listOf("Newest", "Name")
            list.controls.filter { it.type == ListControl.Type.SORT }.map { it.label to it.chosen } shouldBe
                listOf("Newest" to true, "Name" to false)
        }
        opened("/list-pressed") { session -> session.listFacts()!!.rows.size shouldBe 3 }
        opened("/list-heads") { session ->
            val columns = session.listFacts()!!.columns
            columns.map { it.text to (it.press != null) } shouldBe listOf("Name" to true, "Size" to false)
        }
        // Without a word on sorting one entry is no list.
        opened("/list-lone") { session -> session.listFacts() shouldBe null }
    }

    @Test
    fun `a field called a password is one whatever its type, and tells its names and example`() =
        opened("/plain-password") { session ->
            val (user, password) = session.formFields("#send")!!

            user.type shouldBe "text"
            password.type shouldBe "password"
            password.value shouldBe ""
            user.example shouldBe "Your name"
            user.names shouldContain "username"
        }

    @Test
    fun `fields are understood by their words in English, Azerbaijani, Russian and Turkish, capitals too`() =
        opened("/languages") { session ->
            val fields = session.formFields("#send")!!

            fields.filter { it.optional }.map { it.label } shouldBe OPTIONAL
            fields.filter { it.required }.map { it.label } shouldBe NAMED
            fields.filter { it.type == "password" }.map { it.label } shouldBe SECRET
        }

    @Test
    fun `a button that shows more of a list is known in every language`() {
        for ((at, more) in MORE.withIndex()) opened("/more$at") { withClue(more) { it.rowsWith("milk")!!.partial shouldBe true } }
        opened("/more${MORE.size}") { it.rowsWith("milk")!!.partial shouldBe false }
    }

    private companion object {
        val MORE =
            listOf("Load more", "Next", "Daha çox yüklə", "Daha çox göstər", "İRƏLİ", "Загрузить ещё", "Показать больше", "Вперёд") +
                listOf("Daha fazla yükle", "İLERİ", "Sonraki")
        val OPTIONAL =
            listOf("Comment", "Qeyd", "QEYDİNİZ", "Şərh", "İSTƏYƏ BAĞLI", "Комментарий", "ПРИМЕЧАНИЕ", "Необязательно") +
                listOf("İsteğe bağlı", "Açıklama", "İNDİRİM KODU", "Sipariş notu", "Search", "Axtarış", "Поиск", "Arama", "Ara")
        val NAMED =
            listOf("Your name", "Ad", "ADINIZ", "Başlıq", "Имя", "ФИО", "НАЗВАНИЕ", "Тема", "Adınız", "İSİM", "Ad soyad", "Başlık", "Konu")
        val SECRET = listOf("Password", "Parol", "ŞİFRƏ", "Пароль", "Şifre", "ŞİFRENİZ", "Parola")

        /** Fields that say nothing special about themselves, though a word of theirs is close to one that does. */
        val PLAIN = listOf("City", "Araç", "Karar", "Şəhər", "Город", "Not found")

        val PAGES =
            mapOf(
                "/capitals" to
                    "<!doctype html><html lang=az><style>button, main, li { text-transform: uppercase }</style>" +
                    "<button>Initialize</button><main>Initialize the qızıl printer</main><ul><li>Qızıl sikkə</li></ul></html>",
                "/shop" to
                    "<!doctype html><main><label>Find <input id=q name=q></label><div class=grid>" +
                    "<div class=card><b>Tea</b><button>Add to cart</button></div>".repeat(3) + "</div></main>" +
                    "<section><div class=bar><button>Save</button></div><label>Title <input name=title></label>" +
                    "<div class=bar><button>Save</button></div></section>" +
                    "<div style='display:none'><label>Hidden <input></label><button class=send disabled>Send</button></div>" +
                    "<div><label>Shown <input></label><button class=send>Send</button></div>",
                "/hover" to
                    "<style>#read{display:none}#row:hover #read{display:inline}</style>" +
                    "<div id=row>Message <button id=read onclick=\"document.body.append('Marked')\">Mark as read</button></div>",
                "/settles" to
                    "<div id=menu style='width:900px'>menu</div><script>addEventListener('resize', () => " +
                    "setTimeout(() => { menu.style.width = innerWidth < 800 ? '100%' : '900px' }, 200))</script>",
                "/wide" to "<div style='width:900px'>menu</div>",
                "/plain-password" to
                    "<form><input name=username placeholder='Your name'><input name=password placeholder=Password value=known>" +
                    "<button id=send>Send</button></form>",
                "/list" to "<a href=/>Home</a><ul><li><a href=/items/1>Tea</a><p>3 AZN</p></li></ul>",
                "/covered" to "<button>Buy</button><div style='position:fixed;top:0;left:0;right:0;height:60%;background:red'></div>",
                "/bar" to
                    "<button>Buy</button><p style='height:3000px'></p><button style='margin-bottom:120px'>End</button>" +
                    "<div style='position:fixed;bottom:0;left:0;right:0;height:90px;background:red'></div>",
                "/overlap" to
                    "$ROW$TWO<style>@media(min-width:600px){.b{left:300px}}</style><p style='height:2000px'></p>" +
                    "<div class=row><input class=a aria-label=Code><button class=b>Send</button></div>",
                "/drawn" to
                    "<main><canvas width=400 height=200><table role=grid>" +
                    "<thead><tr><th aria-sort=none>Name</th><th>Value</th></tr></thead>" +
                    listOf("Spring" to 10, "Autumn" to 20)
                        .joinToString("", "<tbody>", "</tbody>") { (name, value) -> "<tr><td>$name</td><td>$value</td></tr>" } +
                    "</table></canvas><input type=search aria-label=Search></main>",
                "/table-narrow" to
                    "<div style='font-size:40px'><a class=tab href=/table-narrow>2 Tags</a> " +
                    "<a class=tab href=/about>9 Pages</a> <a class=tab href=/news>4 News</a></div>" +
                    "<table><tbody><tr><td><a href=/tags/v1.0>v1.0</a></td></tr><tr><td><a href=/tags/v1.1>v1.1</a></td></tr></tbody></table>",
                "/table-one" to
                    "<main><form action='/table-one'><input type='search' name='q'></form><table>" +
                    "<thead><tr><th>Name</th><th>Size</th></tr></thead><tbody><tr><td><a href='/things/7'>harbor</a></td><td>12</td></tr></tbody></table></main>",
                "/for-the-mouse" to
                    "<main><label>Your e-mail</label><input name=mail tabindex=3><div>Sum *</div><input name=sum placeholder='0.00'>" +
                    "<div class=card style='cursor:pointer'>Blue mug</div><div class=card style='cursor:pointer'>Green mug</div>" +
                    "<p>Blue mug <button></button></p><button>+</button><button tabindex=1>Send</button>" +
                    "<p style='background:#e0e0e0;color:#c8c8c8'>Sold out</p></main>",
                "/named-by-a-heading" to
                    "<main><section><h2>Your town</h2><input name=town></section>" +
                    "<section><h2>Pay</h2><div>Sum</div><input name=sum placeholder='0.00'></section></main>",
                "/for-everybody" to
                    "<main><label>Name <input name=name required></label><label for=sum>Sum *</label><input id=sum aria-required=true>" +
                    "<input type=search placeholder=Search><input aria-label=Coupon name=c>" +
                    "<div><h2>things to do</h2></div><input placeholder='What is next?'>" +
                    "<input type=checkbox id=ok><label for=ok>I agree</label>" +
                    "<div style='cursor:pointer'><a href='/mug'>Blue mug</a></div>" +
                    "<div role=button tabindex=0 style='cursor:pointer'>Green</div>" +
                    "<label style='cursor:pointer'>Pick <input type=radio name=r></label><button aria-label='One more'>+</button>" +
                    "<a href='/'><img src='data:image/gif;base64,R0lGODlhAQABAAAAACw=' width=9 height=9 alt=Home></a>" +
                    "<p style='background:#1a4;color:#fff'>Large and clear</p><p style='color:#777'>Small print</p>" +
                    "<button disabled style='color:#ddd;background:#eee'>Not yet</button>" +
                    "<p style='background:linear-gradient(#000,#fff);color:#fff'>On a picture</p></main>",
                "/list-nameless" to
                    "<main><style>.tag{background:#36c;padding:4px;white-space:pre}</style><ul>" +
                    listOf("Harbour", "   ", "Orchard").withIndex().joinToString("") { (at, name) ->
                        "<li class=item><div class=tag>$name</div><small>Kept for later</small> <a href='/things/$at'>0 open things</a></li>"
                    } + "</ul></main>",
                "/list-carried" to
                    "<main><a href='?who=me&state=open&sort=recent'>Mine</a> <a href='?who=all&state=open&sort=recent'>Open</a> " +
                    "<a href='?who=all&state=closed&sort=recent'>Closed</a> <a href='?who=all&state=open&sort=oldest'>Oldest</a><ul>" +
                    (1..4)
                        .joinToString(
                            "",
                        ) { "<li class=note><a href='/list-carried/$it'>Note number $it</a><time>2026-01-0$it</time></li>" }
                        .replaceFirst("</time>", "</time> <a href='?tag=wood'>wood</a>") + "</ul></main>",
                "/list-one" to
                    "<a href='?sort=new'>Newest</a> <a href='?sort=name'>Name</a>" +
                    "<ul><li><b>Printer jam</b> <a href=/open/1>2 open orders</a> <button>Edit</button></li></ul>",
                "/list-lone" to "<ul><li><b>Printer jam</b> <a href=/open/1>2 open orders</a> <button>Edit</button></li></ul>",
                "/ranges" to
                    "<div><p>Price</p><p>Between</p><input id=a1 placeholder=Min> and <input id=a2 placeholder=Max>" +
                    "<button id=go>Apply filter</button></div>" +
                    "<fieldset><legend>Weight</legend><input id=b1 name=weightFrom type=number>" +
                    "<input id=b2 name=weightTo type=number></fieldset>" +
                    "<form method=post><input name=from placeholder=From><input name=to placeholder=To><button>Book</button></form>" +
                    "<div><input placeholder=Min><input placeholder=Max><input placeholder=Name></div>",
                "/ranges-sent" to
                    "<form action=/alerts/create><input id=a1 placeholder=Min><input placeholder=Max><button>Apply</button></form>" +
                    "<div><input id=b1 placeholder=Min><form><input placeholder=Max><button>Apply</button></form></div>" +
                    "<form><input id=c1 placeholder=Min><input placeholder=Max><button style='display:none'>Delete all</button></form>" +
                    "<form id=f><input id=d1 placeholder=Min><input placeholder=Max></form><button form=f>Delete these</button>" +
                    "<form><input id=e1 placeholder=Min><input placeholder=Max><input type=image alt='Save alert'></form>" +
                    "<p><input id=g1 placeholder=Min><input placeholder=Max><button>Reprice all</button></p>" +
                    "<p><input id=h1 placeholder=Min><input placeholder=Max><button>Clear</button></p>" +
                    "<form><input type=hidden name=action value=reprice><input placeholder=Min>" +
                    "<input placeholder=Max><button>Apply</button></form>" +
                    "<form id=j></form><input type=hidden form=j name=action value=reprice>" +
                    "<p><input form=j placeholder=Min><input form=j placeholder=Max></p>" +
                    "<form><input id=i1 placeholder=Min><input placeholder=Max><input type=button value='Reprice all'></form>",
                "/ranges-named" to
                    "<div><p>24 items</p><p>Amount</p><input placeholder=Min><input placeholder=Max><span>7 results</span></div><hr>" +
                    "<div><h2>Price</h2><label>Price per m² from <input></label><label>to <input></label></div><hr>" +
                    "<div><input aria-label='Unit price, min'><input aria-label='Unit price, max'></div><hr>" +
                    "<div><p>Stock</p><input name=amount_min placeholder=Min><input name=amount_max placeholder=Max></div><hr>" +
                    "<div><p>Price</p><input placeholder=Min><input placeholder=Max> per night</div><hr>" +
                    "<div>Price ($): $5 — $94 <input placeholder=Min>" +
                    "<input placeholder=Max><button>Apply</button> <a href=/x>Clear</a></div>",
                "/ranges-narrower" to
                    "<div><h3>Price per m²</h3><input placeholder='Min price'><input placeholder='Max price'></div><hr>" +
                    "<div><label>Price from <input placeholder='per m²'></label><label>Price to <input></label></div><hr>" +
                    "<div><p>Price</p><input name=price_per_sqm_min placeholder=Min>" +
                    "<input name=price_per_sqm_max placeholder=Max></div><hr>" +
                    "<div><p>Price</p><button>Weight</button><input placeholder=Min><input placeholder=Max></div><hr>" +
                    "<div><p>Price</p><p>30-day total</p><input placeholder=Min><input placeholder=Max></div><hr>" +
                    "<div><p>Refine by</p><p>24 items</p><label>Price from <input name=filter.v.price.gte></label>" +
                    "<label>Price to <input name=filter.v.price.lte></label></div>",
                "/ranges-labelled" to
                    "<div><h3>Price per m²</h3><label>Min price <input></label><label>Max price <input></label></div><hr>" +
                    "<div><h3>Price per m²</h3><p>Choose one</p><input placeholder='Min price'><input placeholder='Max price'></div><hr>" +
                    "<div><h3>Price</h3><p>(per m²)</p><input placeholder='Min price'><input placeholder='Max price'></div><hr>" +
                    "<div><p>Price</p><p>7 nights</p><input placeholder=Min><input placeholder=Max></div><hr>" +
                    "<div><p>Price</p><input name=price_m2_min placeholder=Min><input name=price_m2_max placeholder=Max></div><hr>" +
                    "<div><h3>Price</h3><label for=k1>From</label><input id=k1><label for=k2>To</label><input id=k2></div>",
                "/ranges-az" to
                    "<div><span>Qiymət aralığı</span><input placeholder='ən az'><input placeholder='ən çox'></div>",
                "/list-pressed" to
                    listOf("One lamp", "Two lamps", "Old lamp").joinToString("", "<ul>", "</ul>") { "<li>$it <button>Edit</button></li>" },
                "/list-heads" to
                    "<table><thead><tr><th data-sort-asc=name>Name</th><th>Size</th></tr></thead><tbody>" +
                    listOf("Lamp", "Desk", "Chair").joinToString("") { "<tr><td><a href=/t/$it>$it</a></td><td>3</td></tr>" } +
                    "</tbody></table>",
                "/menus" to
                    "<style>span{position:relative}span>div{position:absolute;width:200px;height:60px;display:none}</style>" +
                    "<span><button aria-haspopup=menu>Assignee</button><div style='left:-68px'>Nobody</div></span><br>" +
                    "<span><button aria-expanded=false>Sort</button><div style='left:0;top:20px'>Newest</div></span>" +
                    "<details><summary>More</summary><p style='width:900px'>A folded part</p></details>" +
                    "<a href=/plain-password aria-haspopup=true>Elsewhere</a><script>" +
                    "document.querySelectorAll('button').forEach(b => b.onclick = e => { e.stopPropagation(); " +
                    "b.nextSibling.style.display = b.nextSibling.style.display ? '' : 'block'; });" +
                    "document.body.addEventListener('click', () => " +
                    "document.querySelectorAll('span>div').forEach(d => d.style.display = ''))" +
                    "</script>",
                "/texts-cut" to
                    "<style>div,p{width:120px;white-space:nowrap}</style><div style='overflow:hidden'>A name nobody can read whole</div>" +
                    "<div style='overflow:hidden;text-overflow:ellipsis'><a href=/a>A file with a sign</a></div>" +
                    "<div style='overflow:hidden;text-overflow:ellipsis'><a href=/a>Open the page</a> <a href=/b>Delete</a></div>" +
                    "<div style='overflow:auto'>A wide text that can be scrolled</div>" +
                    "<div><p style='width:0;overflow:hidden;text-overflow:ellipsis'><b>Squeezed to nothing</b></p></div>" +
                    "<p style='width:1px;overflow:hidden;position:absolute;text-overflow:ellipsis'>For screen readers only</p>" +
                    "<details style='position:relative'><summary>More</summary><span>One folded text</span></details>",
                "/menus-shut" to
                    "<style>a{display:block;white-space:nowrap;overflow:hidden}nav{overflow:hidden;height:60px}" +
                    ".beside{position:absolute;left:-90px;width:80px}" +
                    ".short{text-overflow:ellipsis}main{position:relative;background:#fff;height:400px}</style>" +
                    "<nav style='width:0'><div style='padding:8px'>" +
                    "<p style='margin:0'><a class=short href=/a><b>Folded to nothing</b></a></p></div></nav>" +
                    "<nav class=beside><a href=/b>Waiting beside the screen</a></nav>" +
                    "<main><h1>Profile</h1><nav style='width:80px'><a href=/d>Really cut before its end</a></nav></main>" +
                    listOf("overflow-x:hidden", "overflow:auto").joinToString("") {
                        "<div style='position:relative;height:90px;$it'><nav class=beside>" +
                            "<a href=/e>Beside a part with $it</a></nav></div>"
                    } +
                    "<div style='height:90px;overflow:auto'><nav style='height:0'>" +
                    "<a href=/f>Folded in a part that scrolls</a></nav></div>" +
                    "<section style='height:200px'><nav class=short style='width:0'>" +
                    "<b>Folded beside the page</b></nav><p>Text</p></section>",
                "/texts-squeezed" to
                    "<style>div{font:13px monospace;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}</style>" +
                    "<div style='width:18px'>Commands</div><div style='width:32px'> Sidebar items</div>" +
                    "<div style='width:30px;text-transform:uppercase'><b>Workspace</b></div>" +
                    "<div style='width:26px'><a href=/a>Invoices</a></div>" +
                    "<div lang=az style='width:26px;text-transform:uppercase'>istifadəçilər</div>" +
                    "<div style='width:56px;box-sizing:border-box;padding:0 14px'>Settings</div>" +
                    "<div style='width:46px'><svg width=20 height=9></svg>Calendar</div>" +
                    "<div dir=rtl style='width:24px'>إعدادات الحساب</div>" +
                    "<div style='width:26px'><i style='display:none'>New</i>Invitations</div>" +
                    // The dots are at the beginning of these, and the rest of them can be read.
                    "<div dir=rtl style='width:160px'>reports/2026/december/summary-final.pdf</div>" +
                    "<div style='width:60px'>إعدادات الحساب والملف الشخصي</div>" +
                    // Enough is left to tell it by, it is short anyway, or other words before it are what is left.
                    "<div style='width:60px'>Opportunities</div><div style='width:20px'>Page</div>" +
                    "<div style='width:60px'><i>Total of</i> <b>everything</b></div>" +
                    "<div style='width:60px'><i style='display:contents'>Total of</i> <b>everybody</b></div>" +
                    "<div style='width:70px'>Fits well</div><div style='width:56px'>系统设置中心</div>" +
                    "<div style='width:42px;white-space:normal;height:16px'>Two words</div>" +
                    // A menu that is folded away, and a line that is cut after two rows.
                    "<nav style='width:0;overflow:hidden'><div style='width:20px'>Dashboards</div></nav>" +
                    "<div style='width:20px;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical'>Descriptions</div>",
                "/cut-further-down" to
                    "<style>b{display:block;width:80px;white-space:nowrap;overflow:hidden}</style>" +
                    "<div style='height:300px;overflow:hidden'><main style='height:300px;overflow-y:auto'>" +
                    "<p style='height:1500px'>Text</p>" +
                    "<b>A name far down the page</b><div style='display:flex;overflow-x:auto'><p style='min-width:3000px'>Text</p>" +
                    "<b style='flex:none'>A name far aside</b></div></main></div>" +
                    "<div style='position:relative'><b>A name on a card</b><a href=/a style='position:absolute;inset:0'></a></div>",
                "/heading-covered" to
                    "<h1 style='position:relative;font:bold 16px monospace;width:100%'>All the people of this site (Total: 3)" +
                    "<a href=/new>Add a person</a></h1><style>h1 a{position:absolute;right:0;top:0;background:#080;color:#fff}</style>" +
                    "<h2>Short</h2><button style='float:right;background:#fff'>Beside</button>",
                "/switched-off" to
                    "<form><label>Name <input name=name></label><label><input type=checkbox name=check> Check it</label>" +
                    "<div class='field disabled'><label>What to check <textarea name=what></textarea></label></div>" +
                    "<div class='grouped fields disabled'><label><input type=checkbox name=keys> Keys too</label></div>" +
                    "<button id=save>Save</button></form>",
                "/choices" to
                    "<form><label>Name <input name=name></label><div class=dropdown><input type=hidden name=users>" +
                    "<input class=search placeholder='Find a user'></div><div class=dropdown><input type=hidden name=branch value=main>" +
                    "<input class=search role=combobox aria-haspopup=listbox><div class=text>main</div></div>" +
                    "<div role=combobox><label>Town <input name=town></label></div><button id=save>Save</button></form>",
                "/feed" to "<title>News of &#34;Tea&#34;</title>",
                "/marked-ids" to "<a href='#setup'>Setup</a> <a href='#nowhere'>Lost</a><h2 id='user-content-setup'>Setup</h2>",
                "/texts-overlap" to
                    "<div style='display:flex'><div style='flex:0 0 40px;min-width:0'>" +
                    "<span style='white-space:nowrap'>A long name of a branch</span></div>" +
                    "<div class=when>Updated yesterday</div></div><style>@media(min-width:600px){.when{margin-left:300px}}</style>" +
                    "<div style='display:flex'><div style='flex:0 0 40px;min-width:0;overflow:hidden'>" +
                    "<span style='white-space:nowrap'>Another long name</span></div><div>Updated today</div></div>",
                "/dialog" to
                    "<button>Buy</button><div role=dialog style='position:fixed;top:0;left:0;right:0;height:60%;background:red'>Hi</div>",
                "/live" to
                    "<h1>Live</h1><input id=amount value='100,00'><textarea id=note>sent</textarea><input id=total>" +
                    "<select id=kind><option>Light<option selected>Wood</select><input id=secret type=password value=sent>" +
                    "<input id=box type=checkbox><script>total.value = 'worked out'</script>",
                "/numbers" to
                    "<form><input aria-label=Suma value='1 000,00'><input aria-label=Rate placeholder='0,00'>" +
                    "<input aria-label=Months inputmode=numeric><input aria-label=Pin pattern='[0-9]{4}'>" +
                    "<input aria-label=Name placeholder='Your name'><input aria-label=Day value='12.05.2027'>" +
                    "<input aria-label=Card inputmode=numeric autocomplete=cc-number>" +
                    "<input aria-label=Mobile placeholder='050 123 45 67'>" +
                    "<input aria-label=Loan type=number min=500 max=9000><button id=send>Send</button></form>",
                "/rows" to
                    "<div><input aria-label=Search type=search><table><thead><tr><th><input aria-label=All type=checkbox><th>Name" +
                    "<tbody><tr><td><input aria-label=One type=checkbox><td>Oak</table><button id=go>Go</button></div>" +
                    "<form><table><tr><th>Terms<td><input aria-label=Terms type=checkbox><tr><th>City<td><input aria-label=City>" +
                    "</table><button id=send>Send</button></form>",
                "/parts" to
                    "<div><h2>Sign in</h2><input aria-label=Mail><input aria-label=Password type=password><button id=in>Log in</button>" +
                    "<hr><h3>Second step</h3><input aria-label=Code><button id=verify>Verify</button></div>" +
                    "<div><h3>Who</h3><input aria-label=Name><button aria-pressed=false>Company</button><button>+</button>" +
                    "<button>Change photo</button><button>Remove</button><button>Send code</button><button>Verify your phone</button>" +
                    "<h3>Where</h3><input aria-label=City><input aria-label=Street><button id=order>Order</button></div>" +
                    "<div><h3>Name</h3><input aria-label=Nick><button>Save phone</button><h3>Mail</h3><input aria-label=Post><button id=post>Save mail</button></div>",
                "/owned" to
                    "<form><table><tr><td>Tea<td><input name=n type=number value=2><tr><td><input name=t value='Pətək yoxlaması'>" +
                    "<td><input name=n type=number value=3 hidden> 3</table><button id=save>Save</button></form>" +
                    "<form><p>Tea <input name=n type=number value=2><p>Pətək <input name=n type=number value=3><button id=all>Save</button></form>",
                "/icons" to
                    "<html lang=az><style>.u{text-transform:uppercase}.i:before{content:'\\e547'}</style>" +
                    "<button class=u onclick=\"o.textContent='Taken'\"><i>\uE547</i> Add to cart</button>" +
                    "<button class='u i'>Initialize</button><button>a/b (c)</button><button>Add to cart now</button><p id=o></p>",
                "/unboxed" to
                    "<label>Amount <input></label>" +
                    "<button style='display:contents' onclick=\"o.textContent='Counted'\">Count</button><p id=o></p>" +
                    "<div style='height:9000px'></div><div style='content-visibility:auto'><button>Count all</button></div>",
                "/fields" to
                    "<form><label>Kind <select name=k><option value=''>All" +
                    "<option value=l>Light<option value=w selected>Wood</select></label>" +
                    "<input name=n type=number value=2><input name=p type=password value=secret><button id=send>Send</button></form>",
            ) +
                (MORE + "More about milk").withIndex().associate { (at, more) ->
                    "/more$at" to "<ul><li>milk</li><li>tea</li></ul><button>$more</button>"
                } +
                mapOf(
                    "/languages" to
                        "<form>" + (OPTIONAL + NAMED + SECRET + PLAIN).joinToString("") { "<input aria-label='$it'>" } +
                        "<button id=send>Send</button></form>",
                    "/long" to
                        "<form><input aria-label=Short value=Oak><input aria-label=Long value='${"oak ".repeat(40)}'>" +
                        "<textarea aria-label=Lines>Oak\nPine</textarea><input aria-label=Blanks value='Oak  tree'>" +
                        "<input aria-label=Secret type=password value='a  b'><button id=send>Send</button></form>",
                )

        /** Two buttons of one row: the second lies over the middle of the first, whose left end is still seen. */
        private const val ROW =
            "<meta name=viewport content='width=device-width'><style>.row{position:relative;height:60px}.row>*{position:absolute;top:0;" +
                "height:40px}.a{left:0;width:120px}.b{left:40px;width:200px}</style>"
        private const val TWO = "<div class=row><button class=a>Buy</button><button class=b>Search</button></div>"

        /** Pages where the same two controls lie like that on purpose, or where nobody can tell. */
        private val MEANT_TO_OVERLAP =
            mapOf(
                "/side" to "$ROW<style>.b{left:130px}</style>$TWO",
                "/edge" to "$ROW<style>.b{left:90px}</style>$TWO",
                "/menu-shut" to "$ROW<style>.a{opacity:0}</style>$TWO",
                "/menu-under" to "$ROW<style>.a{z-index:-1}</style>$TWO",
                "/hidden-whole" to "$ROW<style>.a{left:60px}</style>$TWO",
                "/off-screen" to "$ROW<style>.row{left:-400px}</style>$TWO",
                "/sticky" to "$ROW<style>.b{position:sticky}</style>$TWO",
                "/fixed" to "$ROW<style>.b{position:fixed}</style>$TWO",
                "/layer" to "$ROW<div class=row><button class=a>Buy</button><div role=dialog class=b><button>Search</button></div></div>",
                "/moves" to "$ROW<style>@keyframes m{to{margin-left:300px}}.b{animation:m 60s infinite}</style>$TWO",
                "/by-script" to "$ROW<div class=row><button class=a>Buy</button><button class=b style='left:40px'>Search</button></div>",
                "/one-aim" to "$ROW<div class=row><a class=a href=/x>Buy</a><a class=b href=/x>Search</a></div>",
                "/carousel" to
                    "$ROW<style>.s{overflow-x:auto;width:300px;height:60px}.w{width:900px}</style><div class=row><div class=s>" +
                    "<div class=w><button style='width:120px;height:40px'>Buy</button></div></div><button class=b>Search</button></div>",
                "/file" to "$ROW<div class=row><button class=a>Buy</button><input type=file class=b aria-label=Search></div>",
                "/see-through" to "$ROW<style>.b{pointer-events:none}</style>$TWO",
                "/cards" to "$ROW<style>.row{height:300px}.row>*{height:240px}</style>$TWO",
                "/wrapped" to
                    "<meta name=viewport content='width=device-width'><p style='width:200px'>Read " +
                    "<a href=/a>the long terms of the shop and</a> then <a href=/b>the rules of delivery and return of goods</a> first</p>",
            )
    }
}
