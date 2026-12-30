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

package az.petek.browser.domain

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test

/** What a tester is shown of a page: everything when it fits, the parts it needs most when it does not. */
class PageSnapshotTest {
    private fun element(
        ref: Int,
        name: String = "Row $ref",
        inDialog: Boolean = false,
        inView: Boolean = false,
        description: String? = null,
        section: String? = null,
    ) = PageElement(ref, "button", name, "button", null, null, true, inDialog, inView, description, section)

    private fun page(
        elements: List<PageElement>,
        dialogText: String = "",
    ) = PageSnapshot("https://staging.portal.test/leaves", "Leaves", elements, "Leaves of the month", dialogText)

    private fun refs(text: String) = Regex("""^\[(\d+)]""", RegexOption.MULTILINE).findAll(text).map { it.groupValues[1].toInt() }.toList()

    @Test
    fun `a page that fits is shown whole, in page order`() {
        val text = page((1..150).map { element(it) }).render()

        refs(text) shouldContainExactly (1..150).toList()
        text shouldNotContain "omitted"
        text shouldNotContain "Open dialog"
    }

    @Test
    fun `a frame has a part of its own, its elements are found by name, and one that cannot be read says so`() {
        val many = (3..90).map { element(it, "Field $it") } + element(91, "Pay")
        val frames =
            listOf(
                FrameView("Card", many, "Card number\nVisible text:\n" + "x".repeat(5000) + "end"),
                FrameView("maps.test", emptyList(), "", readable = false),
            )
        val snapshot = page(listOf(element(1), element(2))).copy(frames = frames, unlisted = 7)

        val text = snapshot.render()

        text.indexOf("Inside the frame \"Card\":") shouldBeLessThan text.indexOf("[3] button")
        text shouldContain "Frame \"maps.test\": it is on the page, but what is inside cannot be read."
        text shouldContain "(cut: 1000 of 5029 characters; read_page shows the rest"
        text shouldContain "7 more elements of this very long page"
        text shouldNotContain "[91]"
        // What a frame says cannot pass for a heading of the page.
        text shouldContain "\n| Visible text:\n"
        val last = snapshot.render(textPart = snapshot.textParts()).substringAfter("Visible text (part")
        last shouldContain "\nText in the frame \"Card\":\n| x"
        last shouldContain "xend"
        snapshot.render(sought = "pay") shouldContain "[91] button \"Pay\""
        snapshot.listed("pay") shouldBe 1
        snapshot.reachable.size shouldBe 91
    }

    @Test
    fun `an open dialog at the end of a long page is shown first, with its text`() {
        val rows = (1..400).map { element(it) }
        val text = page(rows + element(401, "Cancel", inDialog = true) + element(402, "Confirm", inDialog = true), "Are you sure?").render()

        text.indexOf("Are you sure?") shouldBeLessThan text.indexOf("[401]")
        text.indexOf("[402] button \"Confirm\"") shouldBeLessThan text.indexOf("Elements:")
        refs(text).size shouldBe 150
    }

    @Test
    fun `a long page keeps its first and last elements and what the window shows, and says what is left out`() {
        val text = page((1..400).map { element(it, inView = it in 200..210) }).render()

        val shown = refs(text)
        shown.size shouldBe 150
        shown shouldBe shown.sorted()
        (listOf(1, 400) + (200..210)).all { it in shown } shouldBe true
        text shouldContain "elements omitted here"
        text shouldContain "(250 of 400 elements omitted; find_element shows the ones you name)"
    }

    @Test
    fun `the end of the page is kept even when the window shows more than fits`() {
        val shown = refs(page((1..400).map { element(it, inView = it <= 300) }).render())

        (364..400).all { it in shown } shouldBe true
    }

    @Test
    fun `a sought element is listed wherever it stands`() {
        val page = page((1..400).map { element(it, if (it == 250) "Yadda saxla" else "Row $it") })

        refs(page.render()).contains(250) shouldBe false
        refs(page.render(sought = "yadda SAXLA")).contains(250) shouldBe true
        page.matching("saxla").map { it.ref } shouldContainExactly listOf(250)
        page.matching("  ") shouldBe emptyList()
    }

    @Test
    fun `a sought element is listed even when the open dialog alone fills the list`() {
        val dialog = (1..171).map { element(it, inDialog = true) }
        val inDialog = page(dialog.map { if (it.ref == 170) it.copy(name = "Close") else it })
        val behind = page(dialog + element(172, "Close"))

        refs(inDialog.render()).contains(170) shouldBe false
        inDialog.listed("close") shouldBe 1
        refs(inDialog.render(sought = "Close")).let { it.contains(170) to it.size } shouldBe (true to 150)
        behind.listed("close") shouldBe 1
    }

    @Test
    fun `a page with more matches than fit says how many it lists`() {
        page((1..400).map { element(it, "Edit $it") }).listed("edit") shouldBe 150
        page((1..400).map { element(it, if (it > 390) "Save" else "Row") }).listed("save") shouldBe 10
    }

    @Test
    fun `a description is shown after the name and found by find_element`() {
        val page = page(listOf(element(1, "Sinxronlaşdır", description = "Planları mağazadan çək"), element(2, "Saxla")))

        page.render() shouldContain "[1] button \"Sinxronlaşdır\" (description: \"Planları mağazadan çək\")\n[2] button \"Saxla\"\n"
        page.matching("mağazadan").map { it.ref } shouldContainExactly listOf(1)
    }

    @Test
    fun `a gap of left-out elements names the headings they are under`() {
        val sections = listOf("General", "Leave", "Payroll", "Reports", "Audit")
        val rows = (1..400).map { element(it, section = sections[(it - 1) / 80]) }
        val text = page(rows).render()
        val many = page((1..400).map { element(it, section = "Part ${(it - 1) / 40}") }).render()

        many shouldContain Regex("""\(under "Part 2", "Part 3", "Part 4" and 5 more headings\)""")

        text shouldContain Regex("""… \d+ elements omitted here \(under "Leave", "Payroll", "Reports" and 1 more heading\)""")
        page((1..400).map { element(it, section = if (it in 200..260) "Leave" else null) }).render() shouldContain
            Regex("""… \d+ elements omitted here \(under "Leave"\)\n""")
    }

    @Test
    fun `rows that are clickable only by script do not push the page's own controls off the list`() {
        val rows = (1..400).map { element(it, inView = it <= 200).copy(role = "clickable") }
        val controls = listOf(element(401, "Search", inView = true), element(402, "Export"), element(403, "Next page"))

        val listed = refs(page(rows + controls).render())

        listed.size shouldBe 150
        listed.takeLast(3) shouldContainExactly listOf(401, 402, 403)
        listed.first() shouldBe 1
    }

    @Test
    fun `a gap among elements under no heading says only how many it leaves out`() {
        page((1..400).map { element(it) }).render() shouldContain Regex("""… \d+ elements omitted here\n""")
    }

    @Test
    fun `text cut short says how much is shown and where to look for the rest`() {
        val long = PageSnapshot("https://staging.portal.test/roles", "Roles", emptyList(), "x".repeat(5000))

        long.render(maxTextChars = 4000) shouldContain
            "\n… (text cut: 4000 of 5000 characters shown; read_page shows the next part, wait_text looks at the whole page)"
        page(emptyList()).render() shouldNotContain "text cut"
    }

    @Test
    fun `the next parts of a long text follow each other without losing a word at the seam`() {
        val words = (1..3000).joinToString(" ") { "word$it" }
        val long = PageSnapshot("https://staging.portal.test/roles", "Roles", emptyList(), words)
        val parts = (1..long.textParts()).map { long.render(textPart = it).substringAfter("Visible text").substringAfter(":\n") }

        parts.first().substringBefore("\n… (text cut").length shouldBe 4000
        (1..3000).all { n -> parts.any { Regex("\\bword$n\\b").containsMatchIn(it) } } shouldBe true
        parts[1] shouldContain "read_page shows the next part"
        parts.last() shouldContain "read_page shows the first part again"
        long.render(textPart = 2) shouldContain
            "Visible text (part 2 of ${long.textParts()}, characters 3901 to 7900 of ${words.length}):"
        // A page that got shorter meanwhile shows its last part.
        long.render(textPart = 99) shouldBe long.render(textPart = long.textParts())
    }

    @Test
    fun `a short page reads as before, whatever part is asked for`() {
        val short = PageSnapshot("https://staging.portal.test/roles", "Roles", emptyList(), "All roles")

        short.textParts() shouldBe 1
        short.render() shouldBe "URL: https://staging.portal.test/roles\nTitle: Roles\nElements:\nVisible text:\nAll roles"
        short.render(textPart = 2) shouldBe short.render()
    }
}
