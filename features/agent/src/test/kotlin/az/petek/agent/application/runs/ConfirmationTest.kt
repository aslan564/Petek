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

import az.petek.browser.domain.PageElement
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Which button answers a question about one thing, told from the buttons that stood there before. */
class ConfirmationTest {
    private var refs = 0

    /** Buttons by name; those of an open window begin with a star. */
    private fun page(vararg names: String) =
        names.map {
            PageElement(
                ++refs,
                "button",
                it.removePrefix("*"),
                "button",
                null,
                null,
                enabled = true,
                inDialog = it.startsWith("*"),
            )
        }

    private fun fresh(
        before: List<PageElement>,
        after: List<PageElement>,
    ) = Confirmation.fresh(before, after).map { it.name }

    @Test
    fun `a button with a sum, of paying or of more than the one thing never takes a thing out of a basket`() {
        val taking = listOf("Remove", "Yes, remove", "Yes", "OK", "Bəli", "Sil", "Удалить", "Да", "Evet", "Remove from basket")
        val other =
            listOf(
                "Təsdiqlə · 45.00 ₼",
                "Confirm · $45.00",
                "Confirm order",
                "Confirm",
                "Continue",
                "Continue to checkout",
                "Подтвердить заказ",
                "Remove all",
                "Delete (2)",
                "Remove and order",
            )
        assertSoftly {
            taking.forEach { withClue(it) { Confirmation.takesOut(page(it).single(), asksOnly = false) shouldBe true } }
            other.forEach { withClue(it) { Confirmation.takesOut(page(it).single(), asksOnly = false) shouldBe false } }
            Confirmation.takesOut(page("Confirm").single(), asksOnly = true) shouldBe true
        }
    }

    @Test
    fun `an own record of any kind may be deleted, and nothing is paid on the way`() {
        listOf("Delete", "Delete order", "Удалить заказ", "Yes, delete", "Confirm").forEach {
            withClue(it) { Confirmation.says(page(it).single()) shouldBe true }
        }
        listOf("Confirm payment", "Delete all", "Delete account", "Delete 12").forEach {
            withClue(it) { Confirmation.says(page(it).single()) shouldBe false }
        }
    }

    @Test
    fun `only what surely was not there before is new`() {
        fresh(page("Add", "Delete", "Delete"), page("Add", "Delete", "Delete", "*No", "*Delete")) shouldBe listOf("No", "Delete")
        // A window about cookies stood there already.
        fresh(page("Delete", "*OK"), page("Delete", "*OK", "*Cancel", "*Yes")) shouldBe listOf("Cancel", "Yes")
        // A drawer that asks inside itself, with the word of its own lines.
        fresh(page("*Remove", "*Remove", "*Order"), page("*Remove", "*Remove", "*Order", "*Keep", "*Remove")) shouldBe
            listOf("Keep", "Remove")
        // Which of the three is new cannot be told.
        fresh(page("Delete", "Delete"), page("Delete", "Delete", "Delete")) shouldBe emptyList()
        // One went away: nothing came.
        fresh(page("Edit", "Delete", "Edit", "Delete"), page("Edit", "Delete")) shouldBe emptyList()
    }
}
