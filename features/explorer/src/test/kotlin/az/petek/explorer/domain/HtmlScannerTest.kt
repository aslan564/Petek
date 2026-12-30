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

package az.petek.explorer.domain

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class HtmlScannerTest {
    @Test
    fun `a table of things has headings over several rows, one that only lays a page out has none`() {
        val rows = "<tr><td>Lamp</td><td>5</td></tr>".repeat(3)
        val headings = "<thead><tr><th>Name</th><th>Price</th></tr></thead>"

        HtmlScanner.scan("<table>$headings<tbody>$rows</tbody></table>").hasTable shouldBe true
        HtmlScanner.scan("<table>$rows</table>").hasTable shouldBe false
        HtmlScanner.scan("<table>$headings</table><table>$rows</table>").hasTable shouldBe false
        HtmlScanner.scan("<table>$headings<tr><td>Nothing yet</td></tr></table>").hasTable shouldBe false
    }

    @Test
    fun `forms keep their fields, labels, options and buttons in document order`() {
        val html =
            """
            <form action="/tickets" method="post" data-testid="ticket-form">
              <div class="field"><label for="ticket-title">Başlıq</label>
                <input type="text" id="ticket-title" name="title" data-testid="ticket-title" data-petek-ref="3" required></div>
              <label for="ticket-description">Təsvir</label>
              <textarea id="ticket-description" name="description" data-petek-ref="4">x &lt; y</textarea>
              <label>Departament
                <select name="department" data-petek-ref="5">
                  <option value="">Departament seçin</option><option value="IT">IT</option><option>HR &amp; Maliyyə</option>
                </select>
              </label>
              <input type="hidden" name="csrf" value="token">
              <button data-testid="ticket-submit" data-petek-ref="6">Göndər</button>
            </form>
            """.trimIndent()

        val document = HtmlScanner.scan(html)

        document.forms shouldHaveSize 1
        val form = document.forms.single()
        form.action shouldBe "/tickets"
        form.method shouldBe "POST"
        form.testId shouldBe "ticket-form"
        form.fields.map { it.name } shouldContainExactly listOf("title", "description", "department")
        form.fields.map { it.label } shouldContainExactly listOf("Başlıq", "Təsvir", "Departament")
        form.fields[0].required shouldBe true
        form.fields[0].ref shouldBe 3
        form.fields[0].testId shouldBe "ticket-title"
        form.fields[1].type shouldBe "textarea"
        form.fields[2].type shouldBe "select"
        form.fields[2].options shouldContainExactly listOf("IT", "HR & Maliyyə")
        form.buttons.single().text shouldBe "Göndər"
        form.buttons.single().type shouldBe "submit"
        form.buttons.single().ref shouldBe 6
        document.hasRefs shouldBe true
    }

    @Test
    fun `links carry their text, decoded href and ref, and script content is ignored`() {
        val html =
            """
            <nav><a href="/tickets?x=1&amp;y=2" data-petek-ref="1" data-testid="nav-tickets">Müraciətlər</a>
            <a href='/announcements'><span>Elanlar</span></a><a aria-label="Bildirişlər" href="/notifications"><img src="b.svg"></a></nav>
            <script>document.write('<a href="/hidden-by-script">x</a>')</script>
            <style>a > b { color: red }</style>
            <!-- <a href="/commented">no</a> -->
            <a name="anchor-without-href">not a link</a>
            """.trimIndent()

        val document = HtmlScanner.scan(html)

        document.links.map { it.href } shouldContainExactly listOf("/tickets?x=1&y=2", "/announcements", "/notifications")
        document.links.map { it.text } shouldContainExactly listOf("Müraciətlər", "Elanlar", "Bildirişlər")
        document.links.first().ref shouldBe 1
        document.imagesWithoutAlt shouldBe 1
        document.testIds shouldContainExactly listOf("nav-tickets")
    }

    @Test
    fun `fields and buttons outside forms are loose, and a document without refs says so`() {
        val html =
            """
            <div data-testid="search"><input type="search" placeholder="Axtar" aria-label="Axtarış"><button type="button">Tap</button></div>
            <input type="submit" value="Göndər">
            """.trimIndent()

        val document = HtmlScanner.scan(html)

        document.forms shouldHaveSize 0
        document.looseFields.single().ariaLabel shouldBe "Axtarış"
        document.looseFields.single().placeholder shouldBe "Axtar"
        document.looseButtons.map { it.text } shouldContainExactly listOf("Tap", "Göndər")
        document.looseButtons.map { it.type } shouldContainExactly listOf("button", "submit")
        document.hasRefs shouldBe false
    }

    @Test
    fun `quoted attribute values may contain angle brackets and character references are decoded`() {
        val html = """<form action="/x" data-note="a > b"><input name="q" value="&#39;&#x4B;&quot;" data-testid="q"></form>"""

        val form = HtmlScanner.scan(html).forms.single()

        form.fields.single().name shouldBe "q"
        form.method shouldBe "GET"
        HtmlScanner.decode("&#39;&#x4B;&quot;&unknown;") shouldBe "'K\"&unknown;"
    }

    @Test
    fun `an unclosed form still ends at the end of the document`() {
        val form = HtmlScanner.scan("<form><input name=a><button>Ok").forms.single()

        form.fields.single().name shouldBe "a"
        form.buttons.single().text shouldBe "Ok"
    }

    @Test
    fun `hidden method overrides and the submit button's own action and method are kept`() {
        val html =
            """
            <form action="/tickets/t1" method="post">
              <input type="hidden" name="_method" value=" delete ">
              <input type="hidden" name="csrf" value="token">
              <button formaction="https://other.test/x" formmethod="get">Göndər</button>
            </form>
            <form action="/notes" method="post"><input type="hidden" name="other" value="put"><button>OK</button></form>
            """.trimIndent()

        val (first, second) = HtmlScanner.scan(html).forms

        first.methodOverride shouldBe "DELETE"
        first.fields shouldHaveSize 0
        first.buttons.single().formAction shouldBe "https://other.test/x"
        first.buttons.single().formMethod shouldBe "GET"
        second.methodOverride shouldBe null
        second.buttons.single().formAction shouldBe null
    }

    @Test
    fun `a password asked for in a plain text field is a password field`() {
        fun type(html: String) =
            HtmlScanner
                .scan("<form>$html<button>Go</button></form>")
                .forms
                .single()
                .fields
                .single()
                .type

        type("<input name='userPassword'>") shouldBe "password"
        type("<input name='user_pass'>") shouldBe "password"
        type("<label for='p'>Parolun təkrarı</label><input id='p' type='text'>") shouldBe "password"
        type("<input name='passport'>") shouldBe "text"
        type("<input name='compass'>") shouldBe "text"
    }

    @Test
    fun `a form with a secret among its fields is what its button says, not a sign-up`() {
        fun kind(
            button: String,
            vararg fields: String,
        ): ActionKind {
            val html = fields.joinToString("") { (name, type) -> "<input name='$name' type='$type'>" }
            val form =
                HtmlScanner
                    .scan(
                        "<form method='post' action='/things'>$html<button type='submit'>$button</button></form>",
                    ).forms
                    .single()
            return FormClassifier.classify(form, "/things").kind
        }

        kind("Add webhook", "url", "secret:password", "events") shouldBe ActionKind.CREATE
        kind("Create account", "name", "email", "secret:password") shouldBe ActionKind.REGISTER
        kind("Submit", "name", "email", "secret:password") shouldBe ActionKind.REGISTER
        kind("Add user", "name", "email", "secret:password") shouldBe ActionKind.REGISTER
        kind("Update password", "old:password", "new:password", "again:password") shouldBe ActionKind.OTHER
        kind("Confirm Deletion", "secret:password") shouldBe ActionKind.DELETE
        kind("Go on", "email", "secret:password") shouldBe ActionKind.LOGIN
    }

    private operator fun String.component1() = substringBefore(':')

    private operator fun String.component2() = substringAfter(':', "text")

    @Test
    fun `a form of a dialog is sent by the button in the dialog's footer, or by the one that names the form`() {
        val field = "<input name=title>"
        val footer = "<div class=actions><button>Cancel</button><button>Save</button></div>"

        fun buttons(html: String) = HtmlScanner.scan(html).forms.map { form -> form.buttons.map { it.text } }

        buttons("<div class='ui modal'><form>$field</form>$footer</div>") shouldBe listOf(listOf("Save"))
        buttons("<form id=new>$field</form><button form=new>Create</button>") shouldBe listOf(listOf("Create"))
        // Two forms in one dialog, or no dialog: nothing says which form the button sends.
        buttons("<div role=dialog><form>$field</form><form>$field</form>$footer</div>") shouldBe listOf(emptyList(), emptyList())
        buttons("<form>$field</form>$footer") shouldBe listOf(emptyList())
    }

    @Test
    fun `entries of one kind with things to press are rows, a menu and a set of texts are not`() {
        val row = "<li class=item><b>bug</b><a href=/t?label=1>3 open</a><button>Edit</button></li>"

        HtmlScanner.scan("<ul>${row.repeat(3)}</ul>").hasRows shouldBe true
        HtmlScanner.scan("<div>${"<div class=card><h3><a href=/a>Note</a></h3></div>".repeat(3)}</div>").hasRows shouldBe true
        HtmlScanner.scan("<ul>${row.repeat(2)}</ul>").hasRows shouldBe true
        HtmlScanner.scan("<ul>$row</ul>").hasRows shouldBe false
        HtmlScanner.scan("<nav><ul>${row.repeat(3)}</ul></nav>").hasRows shouldBe false
        HtmlScanner.scan("<ul>${"<li><a href=/a>Home</a></li>".repeat(5)}</ul>").hasRows shouldBe false
    }

    @Test
    fun `a tag of any length is read`() {
        val html = "<a href=\"/x\"${" ".repeat(50_000)}${"data-a ".repeat(5_000)}>Next</a>"

        HtmlScanner.scan(html).links.map { it.href } shouldBe listOf("/x")
    }
}
