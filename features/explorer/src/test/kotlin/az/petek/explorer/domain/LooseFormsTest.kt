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
