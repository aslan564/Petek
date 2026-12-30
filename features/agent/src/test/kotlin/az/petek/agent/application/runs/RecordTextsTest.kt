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

import az.petek.browser.domain.FormField
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** What pages may do to a text, and what counts as damage. */
class RecordTextsTest {
    private val typed = RecordText.awkward(RecordText.code(12_345))

    private fun fault(page: String) = RecordTexts.find("Things\n$page\nMore", typed).shouldNotBeNull().fault

    private fun field(
        label: String,
        type: String = "text",
        value: String = "",
    ) = FormField("#$label", type, label, optional = false, value = value)

    @Test
    fun `a text shown as typed, in capitals, with other quotes or without its emoji is whole`() {
        val name = typed.whole
        val fine = listOf(name, name.uppercase(), name.replace("\"iki\"", "“iki”"), name.replace("😀", ""), name.replace(" ", "\n  "))
        for (shown in fine) fault(shown) shouldBe null
        // A short name beside the whole one, and an address made of the name.
        fault("${name.take(30)}\n/things/petek-${typed.code}-50-a-b\n$name") shouldBe null
    }

    @Test
    fun `a text that says there is more, and an address alone, say nothing`() {
        RecordTexts.find(typed.whole.take(30) + "…", typed) shouldBe null
        RecordTexts.find(typed.whole.take(30) + "...", typed) shouldBe null
        RecordTexts.find("/things/petek-${typed.code}", typed) shouldBe null
    }

    @Test
    fun `codes, a cut, lost letters and lost tags are told apart`() {
        fault(typed.whole.replace("&", "&amp;")) shouldBe TextFault.ESCAPED
        fault(typed.whole.take(30)) shouldBe TextFault.CUT
        fault(typed.whole.replace(Regex("[ƏəĞİı]"), "?")) shouldBe TextFault.LETTERS
        fault(String(typed.whole.toByteArray(), Charsets.ISO_8859_1)) shouldBe TextFault.LETTERS
        fault(typed.whole.replace("<b>", "").replace("</b>", "")) shouldBe TextFault.TAGS_GONE
        fault(typed.whole.replace("50%", "")) shouldBe TextFault.CHANGED
    }

    @Test
    fun `every text keeps to the most a field holds`() {
        for (most in 30..120) (RecordText.awkward(typed.code, most).whole.length <= most) shouldBe true
        RecordText.long(typed.code, 300).whole.length shouldBe 300
    }

    @Test
    fun `the field that names a record is found, a code or an address of a page is not one`() {
        val slug = field("Slug")
        val title = field("Title")
        val email = field("Contact e-mail")
        RecordForm.of(listOf(slug, email, title)).shouldNotBeNull().name shouldBe title
        RecordForm.of(listOf(slug, email)) shouldBe null
        RecordForm.of(listOf(field("Title", value = "Somebody's"))) shouldBe null
    }

    @Test
    fun `forms that ask for a card, a password or permissions are refused`() {
        RecordForm.refusal("/cards/new", "#save", listOf(field("Card number"))) shouldBe
            "its form asks for a card, a connection or permissions"
        RecordForm.refusal("/people/new", "#save", listOf(field("Secret", "password"))) shouldBe "its form asks for a password"
        RecordForm.refusal("/things/new", "role=button[name=\"Delete all\"]", listOf(field("Name"))) shouldBe
            "its button does more than save a record"
        RecordForm.refusal("/things/new", "#save", listOf(field("Name"))) shouldBe null
    }
}
