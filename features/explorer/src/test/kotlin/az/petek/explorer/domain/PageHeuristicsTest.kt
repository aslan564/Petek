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

import az.petek.browser.domain.PageElement
import az.petek.browser.domain.PageSnapshot
import az.petek.explorer.support.FakeSite
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import java.net.URI

class PageHeuristicsTest {
    private fun formsOf(html: String): PageFacts =
        PageHeuristics.inspect(
            PageSnapshot("https://shop.test/", "Page", emptyList(), ""),
            HtmlScanner.scan(html),
            URI("https://shop.test/"),
        )

    @Test
    fun `equally named fields of several cards are bound to their own card`() {
        val facts =
            formsOf(
                """
                <div data-testid="card-1"><input name="qty"><button data-testid="add-1">Add lamp</button></div>
                <div data-testid="card-2"><input name="qty"><button data-testid="add-2">Add chair</button></div>
                <form id="third" action="/cart" method="post"><input name="size"><button>Add table</button></form>
                <form id="fourth" action="/cart" method="post"><input name="size"><button>Add shelf</button></form>
                """,
            )

        facts.forms.map { form -> form.fields.single().selector } shouldContainExactlyInAnyOrder
            listOf(
                "input[name=\"qty\"]",
                "[data-testid=\"card-2\"] input[name=\"qty\"]",
                "form[action=\"/cart\"] input[name=\"size\"]",
                "#fourth input[name=\"size\"]",
            )
        facts.leftOut shouldBe emptyList()
    }

    @Test
    fun `a button named like another form's is told by the part of the page around it`() {
        val facts =
            formsOf(
                """
                <section id="mail"><input name="mail"><button>Save</button></section>
                <section id="phone"><input name="phone"><button>Save</button></section>
                """,
            )

        facts.forms.map { it.submitSelector } shouldContainExactly
            listOf("role=button[name=\"Save\"]", "#phone >> role=button[name=\"Save\"]")
    }

    @Test
    fun `a form nothing tells from the one before it is left out by name, and equal ones are learned once`() {
        val facts =
            formsOf(
                """
                <div><input name="qty"><button data-testid="lamp">Add lamp</button></div>
                <div><input name="qty"><button data-testid="chair">Add chair</button></div>
                <div><input name="note"><button>Send note</button></div>
                <div><input name="note"><button>Send note</button></div>
                """,
            )

        facts.forms.map { it.submitSelector } shouldContainExactly listOf("[data-testid=\"lamp\"]", "role=button[name=\"Send note\"]")
        facts.leftOut.single() shouldContain "chair"
    }

    @Test
    fun `a form with several buttons is sent by its main one`() {
        fun sentBy(vararg buttons: String): String? =
            formsOf("<form action=\"/things\" method=\"post\"><input name=\"title\">${buttons.joinToString("")}</form>")
                .forms
                .single()
                .submitSelector

        val tag = "<button>Create Tag Only</button>"
        val draft = "<button>Save Draft</button>"
        val whole = "role=button[name=\"Publish Release\"]"
        sentBy(tag, draft, "<button>Publish Release</button>") shouldBe whole
        sentBy("<button>Go</button>", "<button class=\"ui btn-primary\">Publish Release</button>") shouldBe whole
        sentBy("<button>Publish Release</button>", "<button class=\"btn-outline-primary\">Go</button>", tag) shouldBe whole
        sentBy("<button>Cancel</button>", "<button>Save</button>") shouldBe "role=button[name=\"Save\"]"
        sentBy("<button>Log in</button>", "<button>Create</button>") shouldBe "role=button[name=\"Log in\"]"
        for ((less, more) in listOf(
            "Qaralama saxla" to "Yarat",
            "Сохранить черновик" to "Создать",
            "Sadece etiket oluştur" to "Kaydet",
            "Save and add another" to "Save",
        )) {
            sentBy("<button>$less</button>", "<button>$more</button>") shouldBe "role=button[name=\"$more\"]"
        }
    }

    private fun inspect(
        url: String,
        build: FakeSite.PageBuilder.() -> Unit,
    ): PageFacts {
        val builder = FakeSite.PageBuilder().apply(build)
        val snapshot = PageSnapshot(url, "Page", builder.elements, builder.visibleText("Page"))
        return PageHeuristics.inspect(snapshot, HtmlScanner.scan(builder.html("Page")), URI(url))
    }

    @Test
    fun `a login form is classified by its password field and gives a login action with its http path`() {
        val facts =
            inspect("https://site.test/login?next=%2F") {
                form("/login") {
                    hidden("next", "/")
                    field("E-poçt", "email", type = "email", testId = "login-email")
                    field("Parol", "password", type = "password", testId = "login-password")
                    submit("Daxil ol", testId = "login-submit")
                }
                link("Şirkət qeydiyyatı", "/register")
            }

        val form = facts.forms.single()
        form.kind shouldBe ActionKind.LOGIN
        form.purpose shouldBe "login form 'Daxil ol'"
        form.method shouldBe "POST"
        form.actionPath shouldBe "/login"
        form.submitSelector shouldBe "[data-testid=\"login-submit\"]"
        form.fields.map { it.name } shouldContainExactly listOf("email", "password")
        form.fields.map { it.type } shouldContainExactly listOf("email", "password")
        form.fields.map { it.label } shouldContainExactly listOf("E-poçt", "Parol")
        form.fields.first().selector shouldBe "[data-testid=\"login-email\"]"
        val action = facts.actions.single()
        action.kind shouldBe ActionKind.LOGIN
        action.name shouldBe "Daxil ol"
        action.httpMethod shouldBe "POST"
        action.httpPath shouldBe "/login"
        action.provenance shouldBe Provenance.OBSERVED
        facts.links.map { it.href } shouldContainExactly listOf("/register")
    }

    @Test
    fun `boxes that share a name are told apart by their labels, and a field with words in it is marked`() {
        val fields =
            inspect("https://site.test/tools") {
                form("/tools") {
                    field("Hammer", "kind", type = "checkbox")
                    field("Saw", "kind", type = "checkbox")
                    field("Title", "title", value = "Handbook")
                    field("Price", "price", value = "12")
                    submit("Save")
                }
            }.forms.single().fields

        fields.map { it.selector }.distinct() shouldHaveSize 4
        fields[1].selector shouldBe "role=checkbox[name=\"Saw\"]"
        fields.filter { it.prefilled }.map { it.name } shouldContainExactly listOf("title")
    }

    @Test
    fun `sign-up forms with a password are registrations`() {
        val register =
            inspect("https://site.test/register") {
                form("/register") {
                    field("Ad Soyad", "name", testId = "register-name")
                    field("E-poçt", "email", type = "email")
                    field("Telefon", "phone", type = "tel")
                    field("Parol", "password", type = "password")
                    field("Şirkətin adı", "company")
                    submit("Qeydiyyatdan keç", testId = "register-submit")
                }
            }
        val join =
            inspect("https://site.test/join") {
                form("/join") {
                    field("Şirkət kodu", "code")
                    field("E-poçt", "email", type = "email")
                    field("Parol", "password", type = "password")
                    submit("Qoşul", testId = "join-submit")
                }
            }

        register.forms.single().kind shouldBe ActionKind.REGISTER
        join.forms.single().kind shouldBe ActionKind.REGISTER
    }

    @Test
    fun `sign-up and sign-in forms without a password field are never taken for create forms`() {
        val signUp =
            inspect("https://site.test/signup") {
                form("/signup") {
                    field("Ad Soyad", "name")
                    field("E-poçt", "email", type = "email")
                    submit("Qeydiyyatdan keç")
                }
            }
        val join =
            inspect("https://site.test/join") {
                form("/join") {
                    field("Şirkət kodu", "code")
                    field("Ad Soyad", "name")
                    field("E-poçt", "email", type = "email")
                    submit("Qoşul", testId = "join-submit")
                }
            }
        val magicLink =
            inspect("https://site.test/") {
                form("/session") {
                    field("E-poçt", "email", type = "email")
                    submit("Daxil ol")
                }
            }
        val enterData =
            inspect("https://site.test/notes") {
                form("/notes") {
                    field("Qeyd", "note")
                    submit("Məlumatı daxil et")
                }
            }

        signUp.forms.single().kind shouldBe ActionKind.REGISTER
        join.forms.single().kind shouldBe ActionKind.REGISTER
        magicLink.forms.single().kind shouldBe ActionKind.LOGIN
        // "daxil et" (enter data) is not "daxil ol" (sign in): a note form stays a create form.
        enterData.forms.single().kind shouldBe ActionKind.CREATE
    }

    @Test
    fun `a form sent to another site is never a create form, also when only its button says so`() {
        val facts =
            inspect("https://site.test/newsletter") {
                form("https://mailer.example/subscribe") {
                    field("E-poçt", "email", type = "email")
                    submit("Əlavə et", testId = "newsletter-add")
                }
                form("/notes") {
                    field("Qeyd", "note")
                    submit("Yarat", testId = "note-create", formAction = "https://other.example/collect")
                }
                form("javascript:void(0)") {
                    field("Başlıq", "title")
                    submit("Yarat", testId = "spa-create")
                }
            }

        facts.forms.map { it.kind } shouldContainExactly listOf(ActionKind.OTHER, ActionKind.OTHER, ActionKind.CREATE)
        facts.forms.first().purpose shouldContain "another site"
        facts.forms.first().actionPath shouldBe null
        facts.actions.single { it.selector == "[data-testid=\"spa-create\"]" }.kind shouldBe ActionKind.CREATE
    }

    @Test
    fun `what the submit button really sends decides the method and the kind`() {
        val facts =
            inspect("https://site.test/tickets/t1") {
                form("/tickets/t1") {
                    hidden("_method", "delete")
                    field("Səbəb", "reason")
                    submit("Tamamla", testId = "ticket-finish")
                }
                form("/tickets/t1/comments") {
                    textarea("Şərh", "body")
                    submit("Əlavə et", testId = "comment-add")
                    submit("Hamısını sil", testId = "comment-purge", formAction = "/tickets/t1/comments/purge")
                }
                form("/notes") {
                    hidden("_method", "PATCH")
                    field("Qeyd", "note")
                    submit("Yarat", testId = "note-send", formMethod = "post")
                }
            }

        val finish = facts.forms[0]
        finish.method shouldBe "DELETE"
        finish.kind shouldBe ActionKind.DELETE
        facts.actions.single { it.selector == "[data-testid=\"ticket-finish\"]" }.httpMethod shouldBe "DELETE"
        // The first submit button is what submitting sends (Enter, the trial touch); a later button's formaction is not.
        facts.forms[1].kind shouldBe ActionKind.CREATE
        facts.forms[1].actionPath shouldBe "/tickets/{id}/comments"
        facts.forms[2].method shouldBe "PATCH"
    }

    @Test
    fun `of several buttons that send a form the one the page marks as the main one is taken`() {
        fun chosen(vararg looks: String?) =
            inspect("https://site.test/news/new") {
                form("/news") {
                    field("Title", "title", testId = "title")
                    looks.forEachIndexed { index, look -> submit("Save $index", testId = "save-$index", look = look) }
                }
            }.forms.single().submitSelector

        chosen("ui button", "ui primary button") shouldBe "[data-testid=\"save-1\"]"
        chosen("btn-secondary", null) shouldBe "[data-testid=\"save-0\"]"
        chosen("btn btn-primary", "btn btn-primary") shouldBe "[data-testid=\"save-0\"]"
    }

    @Test
    fun `an e-mail code form is a verification, never an approval, although its button says Təsdiqlə`() {
        val facts =
            inspect("https://site.test/verify?email=a%40b.c") {
                form("/verify") {
                    hidden("email", "a@b.c")
                    field("Təsdiq kodu", "code", testId = "verify-code")
                    submit("Təsdiqlə", testId = "verify-submit")
                }
                form("/verify/resend") { submit("Kodu yenidən göndər", testId = "verify-resend") }
            }

        facts.forms.map { it.kind } shouldContainExactly listOf(ActionKind.SUBMIT, ActionKind.SUBMIT)
        facts.forms.first().purpose shouldBe "verification form 'Təsdiqlə'"
    }

    @Test
    fun `a create form lists its fields with types, options and requirement`() {
        val facts =
            inspect("https://site.test/tickets") {
                form("/tickets") {
                    field("Başlıq", "title", testId = "ticket-title", required = true)
                    textarea("Təsvir", "description", testId = "ticket-description")
                    select("Departament", "department", listOf("IT", "HR"), testId = "ticket-department")
                    submit("Göndər", testId = "ticket-submit")
                }
                marker("ticket-item")
            }

        val form = facts.forms.single()
        form.kind shouldBe ActionKind.CREATE
        form.actionPath shouldBe "/tickets"
        form.fields.map { it.type } shouldContainExactly listOf("text", "textarea", "select")
        form.fields.first().required shouldBe true
        form.fields.last().options shouldContainExactly listOf("IT", "HR")
        facts.actions.single().kind shouldBe ActionKind.CREATE
        facts.testIds shouldContainExactly listOf("ticket-title", "ticket-description", "ticket-department", "ticket-submit", "ticket-item")
    }

    @Test
    fun `button-only forms of an object page are approvals, rejections, status changes and assignments`() {
        val facts =
            inspect("https://site.test/tickets/t7") {
                form("/tickets/t7/in-progress") { submit("İcraya götür", testId = "ticket-set-in-progress") }
                form("/tickets/t7/assign") {
                    select("İcraçı", "email", listOf("hr@x.example"), testId = "ticket-assignee")
                    submit("Təyin et", testId = "ticket-assign")
                }
                form("/tickets/t7/approve") { submit("Təsdiqlə", testId = "ticket-approve") }
                form("/tickets/t7/reject") { submit("Rədd et", testId = "ticket-reject") }
                form("/logout") { submit("Çıxış", testId = "logout") }
            }

        facts.actions.map { it.kind } shouldContainExactly
            listOf(ActionKind.UPDATE, ActionKind.ASSIGN, ActionKind.APPROVE, ActionKind.REJECT, ActionKind.OTHER)
        facts.actions.map { it.httpPath } shouldContainExactly
            listOf("/tickets/{id}/in-progress", "/tickets/{id}/assign", "/tickets/{id}/approve", "/tickets/{id}/reject", "/logout")
        facts.forms.last().purpose shouldBe "logout form 'Çıxış'"
    }

    @Test
    fun `forms without any visible element are left out when the DOM carries snapshot refs`() {
        val html =
            """
            <form action="/visible" method="post"><input name="a" data-petek-ref="1"><button data-petek-ref="2">Yarat</button></form>
            <form action="/hidden" method="post"><input name="b"><button>Gizli</button></form>
            """.trimIndent()
        val elements =
            listOf(
                PageElement(1, "textbox", "A", "input", null, "", true),
                PageElement(2, "button", "Yarat", "button", null, null, true),
            )
        val facts =
            PageHeuristics.inspect(
                PageSnapshot("https://site.test/x", "X", elements, ""),
                HtmlScanner.scan(html),
                URI("https://site.test/x"),
            )

        facts.forms.map { it.actionPath } shouldContainExactly listOf("/visible")
        facts.forms
            .single()
            .fields
            .single()
            .selector shouldBe "form[action=\"/visible\"] input[name=\"a\"]"
        facts.forms.single().submitSelector shouldBe "role=button[name=\"Yarat\"]"
    }

    @Test
    fun `a page without form elements gets one form from its element list`() {
        val elements =
            listOf(
                PageElement(1, "link", "Ana səhifə", "a", null, null, true),
                PageElement(2, "textbox", "E-poçt", "input", "email", "", true),
                PageElement(3, "textbox", "Parol", "input", null, "******", true),
                PageElement(4, "button", "Daxil ol", "button", null, null, true),
            )
        val facts =
            PageHeuristics.inspect(
                PageSnapshot("https://site.test/", "App", elements, ""),
                ScannedDocument.EMPTY,
                URI("https://site.test/"),
            )

        val form = facts.forms.single()
        form.kind shouldBe ActionKind.LOGIN
        form.fields.map { it.type } shouldContainExactly listOf("text", "password")
        form.fields.map { it.selector } shouldContainExactly listOf("[data-testid=\"email\"]", "role=textbox[name=\"Parol\"]")
        form.submitSelector shouldBe "role=button[name=\"Daxil ol\"]"
        facts.actions.single().name shouldBe "Daxil ol"
    }

    @Test
    fun `a button that turns the pages of a list is not taken for the one that sends the search above it`() {
        fun sentBy(vararg buttons: String): String? {
            val elements =
                listOf(PageElement(1, "textbox", "Search", "input", null, "", true)) +
                    buttons.mapIndexed { at, name -> PageElement(at + 2, "button", name, "button", null, null, true) }
            return PageHeuristics
                .inspect(
                    PageSnapshot("https://site.test/", "App", elements, ""),
                    ScannedDocument.EMPTY,
                    URI("https://site.test/"),
                ).forms
                .single()
                .submitSelector
        }

        for (name in listOf("Previous Result", "Next page", "« Prev page", "Əvvəlki səhifə", "Следующая страница", "Önceki sayfa")) {
            sentBy(name) shouldBe null
            sentBy(name, "Find") shouldBe "role=button[name=\"Find\"]"
        }
        sentBy("Next") shouldBe "role=button[name=\"Next\"]"
    }

    @Test
    fun `a list whose next button has no name gives no action, as any button of the page could be pressed for it`() {
        val elements =
            listOf(
                PageElement(1, "textbox", "Search", "input", null, "", true),
                PageElement(2, "checkbox", "", "input", null, null, true),
                PageElement(3, "button", "", "button", null, null, true),
            )
        val facts =
            PageHeuristics.inspect(
                PageSnapshot("https://site.test/", "App", elements, ""),
                ScannedDocument.EMPTY,
                URI("https://site.test/"),
            )

        facts.forms.forEach { it.submitSelector shouldBe null }
        facts.actions shouldBe emptyList()
    }

    @Test
    fun `a form without a form element is found beside a real one, with the page's own selectors`() {
        val html =
            """<form action="/find" method="get"><input name="q" data-petek-ref="1"><button data-petek-ref="2">Axtar</button></form>
            <div><input id="to" data-petek-ref="3"><input id="sum" type="number" data-petek-ref="4"><input id="hidden-one">
            <button id="pay" data-petek-ref="5">Ödə</button></div>"""
        val elements =
            listOf(
                PageElement(1, "textbox", "Axtarış", "input", null, "", true),
                PageElement(2, "button", "Axtar", "button", null, null, true),
                PageElement(3, "textbox", "Kimə", "input", null, "", true),
                PageElement(4, "spinbutton", "Məbləğ", "input", null, "", true),
                PageElement(5, "button", "Ödə", "button", null, null, true),
            )
        val facts =
            PageHeuristics.inspect(
                PageSnapshot("https://site.test/", "App", elements, ""),
                HtmlScanner.scan(html),
                URI("https://site.test/"),
            )

        facts.forms shouldHaveSize 2
        val payment = facts.forms.last()
        payment.kind shouldBe ActionKind.SUBMIT
        payment.fields.map { it.selector } shouldContainExactly listOf("[id=\"to\"]", "[id=\"sum\"]")
        payment.submitSelector shouldBe "[id=\"pay\"]"
    }

    @Test
    fun `buttons outside forms become actions only when their words say what they do`() {
        val html =
            """<button data-testid="ticket-approve" data-petek-ref="1">Təsdiqlə</button><button data-petek-ref="2">Göstər</button>"""
        val elements =
            listOf(
                PageElement(1, "button", "Təsdiqlə", "button", "ticket-approve", null, true),
                PageElement(2, "button", "Göstər", "button", null, null, true),
            )
        val facts =
            PageHeuristics.inspect(
                PageSnapshot("https://site.test/t", "T", elements, ""),
                HtmlScanner.scan(html),
                URI("https://site.test/t"),
            )

        facts.actions.map { it.kind } shouldContainExactly listOf(ActionKind.APPROVE)
        facts.actions.single().selector shouldBe "[data-testid=\"ticket-approve\"]"
    }

    @Test
    fun `unnamed fields and controls and images without alt text are accessibility issues`() {
        val elements =
            listOf(
                PageElement(1, "textbox", "", "input", "search-box", "", true),
                PageElement(2, "button", "", "button", null, null, true),
                PageElement(3, "link", "Elanlar", "a", null, null, true),
            )
        val facts =
            PageHeuristics.inspect(
                PageSnapshot("https://site.test/", "App", elements, ""),
                HtmlScanner.scan("<img src=a.png><img src=b.png alt=''>"),
                URI("https://site.test/"),
            )

        facts.accessibilityIssues shouldHaveSize 3
        facts.accessibilityIssues[0] shouldContain "testid=search-box"
        PageHeuristics.hasUnnamedFields(facts.accessibilityIssues) shouldBe true
        facts.accessibilityIssues[2] shouldBe "1 image(s) without alt text"
    }

    @Test
    fun `an error's name in a service description or in documentation is no leaked error`() {
        fun anomalies(text: String) =
            PageHeuristics
                .inspect(PageSnapshot("https://site.test/", "App", emptyList(), text), ScannedDocument.EMPTY, URI("https://site.test/"))
                .anomalies

        anomalies(
            "This XML file does not appear to have any style information.\n<fault name=\"a.b.BankServiceException\"/> x.y.NoError",
        ).shouldBeEmpty()
        anomalies("Throws a BankServiceException when the account is closed").shouldBeEmpty()
        anomalies("Uncaught TypeError") shouldContainExactly listOf("Uncaught TypeError")
        anomalies("TypeError: x is undefined").size shouldBe 1
        anomalies("shop.orders.OrderException: no such order").size shouldBe 1
        anomalies("a.".repeat(5_000)).shouldBeEmpty()
    }

    @Test
    fun `leaked errors in the visible text are anomalies, ordinary text is not`() {
        val text =
            """
            Müraciətlər
            Status: undefined
            Total: NaN AZN
            [object Object]
            java.lang.NullPointerException: boom
            at az.portal.Api.run(Api.kt:42)
            Hər şey qaydasındadır
            """.trimIndent()
        val facts =
            PageHeuristics.inspect(
                PageSnapshot("https://site.test/", "App", emptyList(), text),
                ScannedDocument.EMPTY,
                URI("https://site.test/"),
            )

        facts.anomalies shouldContainExactly
            listOf(
                "Status: undefined",
                "Total: NaN AZN",
                "[object Object]",
                "java.lang.NullPointerException: boom",
                "at az.portal.Api.run(Api.kt:42)",
            )
        PageHeuristics
            .inspect(
                PageSnapshot("https://site.test/", "App", emptyList(), "Undefinable NaNa\nXəta yoxdur"),
                ScannedDocument.EMPTY,
                URI("https://site.test/"),
            ).anomalies
            .shouldBeEmpty()
    }
}
