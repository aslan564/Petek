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

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Which button sends which fields on a page without `<form>` (2026-12-29: a bank's login, payment and card limit). */
class LooseFormsTest {
    /** Each form as the names of its fields and its button's text. */
    private fun forms(html: String): List<Pair<List<String?>, String>> {
        val document = HtmlScanner.scan("<html><body>$html</body></html>")
        return LooseForms.of(document.looseFields, document.looseButtons).map { form ->
            form.fields.map { it.name } to form.buttons.single().text
        }
    }

    @Test
    fun `two forms of one page are two, though neither is a form element`() {
        forms(
            """
            <main>
              <section><h2>Pay</h2><div><input name="to"><br><input name="amount"></div><button>Pay</button></section>
              <section><h2>Limit</h2><input name="limit"><button>Save the limit</button></section>
            </main>
            """,
        ) shouldBe listOf(listOf("to", "amount") to "Pay", listOf("limit") to "Save the limit")
    }

    @Test
    fun `tabs and a page's own button take no fields of the forms beside them, and a password reset is a form`() {
        forms(
            """
            <main>
              <div><input name="mail"><input name="secret"><button>Sign up</button></div>
              <div><input name="code"><button>Verify</button></div>
              <div><div><input name="account"><button>Issue reset token</button></div>
                <div><input name="token"><input name="new"><button>Reset password</button></div></div>
              <aside><button role="tab">Rules</button><button aria-pressed="true">EN</button><button>File a report</button></aside>
            </main>
            """,
        ) shouldBe
            listOf(
                listOf("mail", "secret") to "Sign up",
                listOf("code") to "Verify",
                listOf("account") to "Issue reset token",
                listOf("token", "new") to "Reset password",
            )
        forms("""<section><input name="q"><button>Reset</button></section>""").shouldBeEmpty()
    }

    @Test
    fun `a search field is sent by no button that does something else`() {
        forms("""<main><div><input name="find" placeholder="Search..."><button>File a bug report</button></div></main>""").shouldBeEmpty()
        forms("""<main><div><input name="find" placeholder="Search..."><button>Go</button></div></main>""") shouldBe
            listOf(listOf("find") to "Go")
        forms("""<main><div><input name="amount" placeholder="Amount"><button>File a claim</button></div></main>""") shouldBe
            listOf(listOf("amount") to "File a claim")
    }

    @Test
    fun `sections of one part of the page, told apart by a line or a heading, are forms of their own`() {
        forms(
            """
            <main>
              <h1>Accounts</h1>
              <div><h2>Create</h2><div><input name="new-mail"></div><div><input name="new-secret"></div><button>Sign Up</button></div>
              <div><h2>Enter</h2><div><input name="mail"></div><div><input name="secret"></div><button>Log In</button>
                <p>Failed: 0</p><hr><h3>Second step</h3><div><input name="code"></div><button>Verify Code</button></div>
              <div><h2>Forgot</h2><div><div><input name="account"></div><div><button>Issue Reset Token</button></div></div>
                <div><div><input name="token"></div><div><input name="fresh"></div><div><button>Reset Password</button></div></div></div>
            </main>
            """,
        ) shouldBe
            listOf(
                listOf("new-mail", "new-secret") to "Sign Up",
                listOf("mail", "secret") to "Log In",
                listOf("code") to "Verify Code",
                listOf("account") to "Issue Reset Token",
                listOf("token", "fresh") to "Reset Password",
            )
    }

    @Test
    fun `a button below everything the page lists sends no search from its top`() {
        val cards = (1..6).joinToString("") { "<div><h3>Item $it</h3><p>Text</p></div>" }

        forms("""<div><div><input name="find"></div><div>$cards</div><footer><button>Report a bug</button></footer></div>""") shouldBe
            emptyList()
        forms("""<div><input name="name"><h3>Summary</h3><hr><button>Order</button></div>""") shouldBe listOf(listOf("name") to "Order")
    }

    @Test
    fun `headings inside one form with one button split nothing`() {
        forms(
            """<div><h3>Address</h3><input name="street"><h3>Card</h3><input name="card"><button>Generate</button>
               <input name="holder"><button>Order</button></div>""",
        ) shouldBe listOf(listOf("street", "card", "holder") to "Order")
    }

    @Test
    fun `a button beside one field that only helps with it makes no form of its own`() {
        val password = """<div><input name="password" type="password">%s</div>"""

        for (helper in listOf("<button>Show</button>", "<button></button>", "<button>Generate</button>")) {
            forms("""<div><div><input name="email"></div>${password.format(helper)}<button>Sign in</button></div>""") shouldBe
                listOf(listOf("email", "password") to "Sign in")
        }
    }

    @Test
    fun `a button that moves the page or changes its language sends no form`() {
        val order = """<section><input name="item"><button>Order</button></section>"""

        for (other in listOf("Español", "↑", "+")) {
            forms("""<main>$order<input name="q"><button>$other</button></main>""") shouldBe listOf(listOf("item") to "Order")
        }
    }

    @Test
    fun `every button the script of the browser ends a form at sends one here, too`() {
        val script = checkNotNull(javaClass.getResource("/az/petek/browser/infrastructure/form-fields.js")).readText()
        val list = script.substringAfter("const SENDS = ").substringAfter("[").substringBefore("].map(plain)")
        val words = Regex("'([^']+)'").findAll(list).map { it.groupValues[1].replace(" ?", " ").removeSuffix("$") }.toList()

        words shouldContainAll listOf("log in", "save", "войти", "yadda saxla", "kaydet")
        words
            .filterNot {
                LooseForms.maySend(ScannedButton("button", "button", it, name = null, id = null, testId = null, ref = null))
            }.shouldBeEmpty()
    }

    @Test
    fun `a button that goes back a step sends no form, whatever sign stands before it`() {
        for (back in listOf("Previous", "← Previous", "Previous step", "« Əvvəlki", "Предыдущая", "Önceki adım")) {
            forms("""<main><div><label><input type="checkbox" name="read"> Mark as read</label><button>$back</button></div></main>""")
                .shouldBeEmpty()
        }
    }

    @Test
    fun `a coupon is sent by the button beside it, not by the one that ends the order`() {
        forms(
            """<main><div><div><input name="promo" placeholder="Promo code..."><button aria-label="Apply promo code"></button></div>
            <p>Total 5</p><button class="primary">Checkout</button></div></main>""",
        ) shouldBe listOf(listOf("promo") to "Apply promo code")
        // Any other field is sent by the main button; what stands beside it only helps to fill it in.
        forms(
            """<main><div><div><input name="city"><button>Find me</button></div><button class="primary">Save</button></div></main>""",
        ) shouldBe listOf(listOf("city") to "Save")
    }

    @Test
    fun `a button of the whole page, one before its fields and one that decides or cancels send no form`() {
        val search = """<div><input name="q"><button>Find</button></div>"""
        val note = """<div><textarea name="note"></textarea><button>Cancel</button><button>Comment</button><button>Preview</button></div>"""

        forms("""<main>$search$note<button>Next page</button><button>Approve</button></main>""") shouldBe
            listOf(listOf("q") to "Find", listOf("note") to "Comment")
        forms("""<main><button>New</button><input name="a"></main>""").shouldBeEmpty()
        forms("""<main><input name="a"><button>Delete</button><button type="reset">Again</button></main>""").shouldBeEmpty()
        forms("""<main><button>Pay</button></main>""").shouldBeEmpty()
    }
}
