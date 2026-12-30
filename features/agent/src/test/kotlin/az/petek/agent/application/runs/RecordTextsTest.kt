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
        RecordForm.of(listOf(slug, email, title), "/things").shouldNotBeNull().name shouldBe title
        RecordForm.of(listOf(slug, email), "/things") shouldBe null
        RecordForm.of(listOf(field("Title", value = "Somebody's")), "/things") shouldBe null
        // On a page for a new one the text is a proposal.
        RecordForm.of(listOf(field("Title", value = "Home")), "/wiki?action=_new").shouldNotBeNull()
        RecordForm.of(listOf(field("Title", value = "Home")), "/newsletter/1") shouldBe null
    }

    @Test
    fun `a name said with the kind of the record is found, and a colour never takes its place`() {
        val colour = field("#").copy(names = "color", required = true)
        for (label in listOf("Voucher Name", "Label name", "Name")) {
            RecordForm
                .of(listOf(colour, field(label)), "/things")
                .shouldNotBeNull()
                .name.label shouldBe label
        }
        for (label in listOf("User name", "Domain name", "Bank name", "Street")) {
            RecordForm
                .of(listOf(field(label), field("Title")), "/things")
                .shouldNotBeNull()
                .name.label shouldBe "Title"
        }
        RecordForm.of(listOf(colour), "/things") shouldBe null
        val rule = field("Protected tag pattern").copy(required = true)
        RecordForm.of(listOf(rule, field("Teams")), "/things").shouldNotBeNull().name shouldBe rule
    }

    @Test
    fun `a second name of a record is known, and the nameless search of a list of choices is no text of it`() {
        val tag = field("Tag name")
        val title = field("Title")
        val form = RecordForm.of(listOf(tag, title, field("Remark"), field("")), "/releases/new").shouldNotBeNull()

        form.name shouldBe tag
        form.titles shouldBe listOf(title)
        form.others.map { it.label } shouldBe listOf("Title", "Remark")
    }

    @Test
    fun `forms that ask for a card, a password or permissions are refused`() {
        RecordForm.refusal("/cards/new", "#save", listOf(field("Card number"))) shouldBe
            "its form asks for a card, a connection or permissions"
        RecordForm.refusal("/people/new", "#save", listOf(field("Secret", "password"))) shouldBe "its form asks for a password"
        RecordForm.refusal("/things/new", "role=button[name=\"Delete all\"]", listOf(field("Name"))) shouldBe
            "its button does more than save a record"
        RecordForm.refusal("/things/new", "#save", listOf(field("Name"))) shouldBe null
        RecordForm.refusal("/things/new", "#save", listOf(field("Name")), button = "Create token") shouldBe
            "it makes a key that lets somebody in"
        val others = "its page is about people, access, money or messages"
        val rule = field("Pattern").copy(required = true)
        RecordForm.refusal("/shop/settings", "#save", listOf(rule)) shouldBe others
        RecordForm.refusal("/shop/settings/general", "#save", listOf(field("Support phone"))) shouldBe others
        RecordForm.refusal("/shop/settings/general", "#save", listOf(rule, field("Motto").copy(value = "Tea"))) shouldBe others
        RecordForm.refusal("/shop/settings/tags", "#save", listOf(rule, field("Note"))) shouldBe null
    }
}
