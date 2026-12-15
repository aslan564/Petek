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
    ) = PageElement(ref, "button", name, "button", null, null, true, inDialog, inView)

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
    fun `a page with more matches than fit says how many it lists`() {
        page((1..400).map { element(it, "Edit $it") }).listed("edit") shouldBe 150
        page((1..400).map { element(it, if (it > 390) "Save" else "Row") }).listed("save") shouldBe 10
    }
}
