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

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.FailureReason
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.ClosedPageException
import az.petek.browser.domain.FormField
import az.petek.browser.domain.PageSnapshot
import az.petek.evidence.domain.StepStatus
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

/** `empty_form`: a form taken without its texts just like the filled one, which no other check found (2026-12-29). */
class EmptyFormRunFunctionTest {
    private val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)
    private val browser = fixture.browser
    private val name = FormField("#name", "text", "Name", optional = false)
    private val note = FormField("#note", "textarea", "Note (optional)", optional = true)
    private val size = FormField("#size", "select", "Size", optional = false, options = listOf("s"))
    private val typed = HashMap<String, String>()
    private var shown = "Order"
    private var orders = 11

    init {
        browser.visibleSelectors += listOf(SEND, "#note")
        browser.forms[SEND] = listOf(name, note, size)
        browser.snapshotProvider = { PageSnapshot(browser.url, "", emptyList(), shown) }
    }

    private fun opened() {
        fixture.clock.advance(1.seconds)
        shown = "Order"
    }

    /** A site: [answer] gets the typed name when the form is sent. */
    private fun site(answer: (String) -> Unit) {
        browser.onAction = { action ->
            when {
                action.startsWith("navigate") -> opened()
                action.startsWith("fillSelector #name") -> typed["name"] = action.removePrefix("fillSelector #name").trim()
                action == "clickSelector $SEND" -> answer(typed["name"].orEmpty().trim('=', ' ', '"', '\''))
            }
        }
    }

    private suspend fun run(): ActionOutcome = fixture.run("empty_form", mapOf("page" to "/order", "submit" to SEND))

    @Test
    fun `a button held back until the name is there refuses the empty form`() =
        runTest {
            site { name ->
                browser.mutated("POST", "/orders", 201)
                shown = "Order\nSaved #${++orders}\n$orders $name"
            }
            val sends = browser.onAction
            browser.onAction = { action ->
                sends(action)
                if (action.startsWith("navigate")) browser.attributes[SEND to "disabled"] = ""
                if (action.startsWith("fillSelector #name=") && action.length > "fillSelector #name=".length) {
                    browser.attributes.remove(SEND to "disabled")
                }
            }

            val outcome = run()

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "did not"
            outcome.summary shouldContain "nothing was sent: the button stayed disabled"
            browser.actions.count { it == "clickSelector $SEND" } shouldBe 0
        }

    @Test
    fun `a plain field an editor took the place of is not typed into`() =
        runTest {
            browser.visibleSelectors -= "#note"
            site { name ->
                browser.mutated("POST", "/orders", if (name.isEmpty()) 422 else 201)
                shown = if (name.isEmpty()) "Order\nName is required" else "Order\nSaved"
            }

            run().status shouldBe ActionStatus.SUCCEEDED

            browser.actions.none { it.startsWith("fillSelector #note") } shouldBe true
        }

    @Test
    fun `a dialog the address opened by itself lies over its button, and its form is read all the same`() =
        runTest {
            site { name ->
                browser.mutated("POST", "/orders", if (name.isEmpty()) 422 else 201)
                shown = if (name.isEmpty()) "Order\nName is required" else "Order\nSaved"
            }
            val answers = browser.onAction
            browser.visibleSelectors += "#new"
            browser.onAction = { action ->
                if (action == "clickSelector #new") throw BrowserActionException("click #new failed: <div> intercepts pointer events")
                answers(action)
            }

            val outcome = fixture.run("empty_form", mapOf("page" to "/order press #new", "submit" to SEND))

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "did not"
        }

    @Test
    fun `a box with a drawn one over it is ticked with the keyboard`() =
        runTest {
            site { name ->
                browser.mutated("POST", "/orders", if (name.isEmpty()) 422 else 201)
                shown = if (name.isEmpty()) "Order\nName is required" else "Order\nSaved"
            }
            browser.forms[SEND] = listOf(name, FormField("#terms", "checkbox", "I agree", optional = false, required = true))
            val answers = browser.onAction
            browser.onAction = { action ->
                if (action == "clickSelector #terms") throw BrowserActionException("click #terms failed: <form> intercepts pointer events")
                answers(action)
            }

            val outcome = run()

            outcome.status shouldBe ActionStatus.SUCCEEDED
            browser.actions shouldContain "pressSelector #terms=Space"
        }

    @Test
    fun `an open list of choices that lies over the button is closed first`() =
        runTest {
            site { name ->
                browser.mutated("POST", "/orders", if (name.isEmpty()) 422 else 201)
                shown = if (name.isEmpty()) "Order\nName is required" else "Order\nSaved"
            }
            val answers = browser.onAction
            var open = false
            browser.onAction = { action ->
                if (action.startsWith("fillSelector #note")) open = true
                if (action == "pressSelector #note=Escape") open = false
                if (action == "clickSelector $SEND" && open) throw BrowserActionException("failed: <div> intercepts pointer events")
                answers(action)
            }

            val outcome = run()

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "did not"
        }

    @Test
    fun `a button nobody can press says nothing about the site`() =
        runTest {
            site { }
            val answers = browser.onAction
            browser.onAction = { action ->
                if (action == "clickSelector $SEND") throw BrowserActionException("failed: <div id=\"box\"> intercepts pointer events")
                answers(action)
            }

            val outcome = run()

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.judged shouldBe false
            outcome.failureReason shouldBe null
            outcome.summary shouldContain "could not judge the empty form"
            outcome.summary shouldContain "<div id=\"box\"> intercepts pointer events"
        }

    @Test
    fun `a button that breaks for another reason stays a failure`() =
        runTest {
            site { }
            val answers = browser.onAction
            browser.onAction = { action ->
                if (action == "clickSelector $SEND") throw BrowserActionException("failed: Timeout 1000ms exceeded")
                answers(action)
            }

            run().failureReason shouldBe FailureReason.BROWSER_ERROR
        }

    @Test
    fun `what the empty form showed stays told when something covers the button later on`() =
        runTest {
            browser.forms[SEND] = listOf(name.copy(required = true), mail)
            var presses = 0
            browser.onAction = { action ->
                if (action.startsWith("navigate")) opened()
                if (action == "clickSelector $SEND") {
                    if (++presses > 2) throw BrowserActionException("failed: <div> intercepts pointer events")
                    browser.mutated("POST", "/orders", 201)
                    shown = "Order\nSaved"
                }
            }

            val outcome = run()

            outcome.failureReason shouldBe FailureReason.EMPTY_FORM_ACCEPTED
            outcome.status shouldBe ActionStatus.FAILED
        }

    @Test
    fun `a pass says how many more forms could not be sent`() =
        runTest {
            var presses = 0
            browser.forms[SEND] = listOf(name, mail)
            browser.onAction = { action ->
                if (action.startsWith("navigate")) opened()
                if (action == "clickSelector $SEND") {
                    if (++presses > 2) throw BrowserActionException("failed: <div> intercepts pointer events")
                    browser.mutated("POST", "/orders", if (presses == 1) 422 else 201)
                    shown = if (presses == 1) "Order\nName is required" else "Order\nSaved"
                }
            }

            val outcome = run()

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "could not be sent: something lay over the button"
            outcome.summary shouldNotContain "as the e-mail address"
        }

    @Test
    fun `a form that is gone once it was taken is not said to refuse a wrong number`() =
        runTest {
            browser.forms[SEND] = listOf(name, FormField("#people", "number", "How many people", optional = false))
            var presses = 0
            browser.onAction = { action ->
                if (action.startsWith("navigate")) opened()
                if (action == "clickSelector $SEND") {
                    browser.mutated("POST", "/orders", if (++presses == 1) 422 else 201)
                    shown = if (presses == 1) "Order\nName is required" else "Order\nSaved"
                    if (presses == 2) browser.visibleSelectors -= SEND
                }
            }

            val outcome = run()

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldNotContain "wrong number"
        }

    @Test
    fun `a site that saves an order without a name is a defect of the site`() =
        runTest {
            site { name ->
                browser.mutated("POST", "/orders", 201)
                shown = "Order\nSaved #${++orders}\n$orders ${"$name ".trimStart()}waiting"
            }

            val outcome = run()

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.EMPTY_FORM_ACCEPTED
            outcome.summary shouldContain "without 'Name'"
            browser.actions.filter { it.startsWith("fillSelector #note") }.size shouldBe 2
        }

    @Test
    fun `a site that checks the e-mail but forgets the name is told by leaving the name empty alone`() =
        runTest {
            browser.forms[SEND] = listOf(name.copy(required = true), mail)
            var address = ""
            browser.onAction = { action ->
                when {
                    action.startsWith("navigate") -> opened()
                    action.startsWith("fillSelector #mail=") -> address = action.substringAfter('=')
                    action == "clickSelector $SEND" && address.isEmpty() -> browser.mutated("POST", "/orders", 422)
                    action == "clickSelector $SEND" -> browser.mutated("POST", "/orders", 201).also { shown = "Order\nSaved" }
                }
            }

            val outcome = run()

            outcome.failureReason shouldBe FailureReason.EMPTY_FORM_ACCEPTED
            outcome.summary shouldContain "without 'Name' just"
        }

    @Test
    fun `a refusal by status, by a text, by staying silent or by not sending passes`() =
        runTest {
            val refusals =
                listOf<() -> Unit>(
                    { browser.mutated("POST", "/orders", 422) },
                    {
                        browser.mutated("POST", "/orders", 200)
                        shown = "Order\nWrite your name"
                    },
                    { browser.mutated("POST", "/orders", 200) },
                    { },
                )
            for (refuse in refusals) {
                site { name ->
                    if (name.isEmpty()) {
                        refuse()
                    } else {
                        browser.mutated("POST", "/orders", 200)
                        shown = "Order\nSaved #${++orders}\n$name"
                    }
                }
                run().status shouldBe ActionStatus.SUCCEEDED
            }
        }

    @Test
    fun `the words that turned the form down are the ones the summary quotes`() =
        runTest {
            site {
                browser.mutated("POST", "/orders", 200)
                shown = "Order\nYour basket\nError: write your name"
            }

            run().summary shouldContain "it says 'Error: write your name'"
        }

    @Test
    fun `a plain text field that asks for an address or a phone gets one`() =
        runTest {
            site { browser.mutated("POST", "/orders", 422) }
            browser.forms[SEND] = listOf(name.copy(required = true), FormField("#mail", "text", "E-poçt", optional = false))
            run()

            browser.actions shouldContain "fillSelector #mail=${fixture.identity.email}"
        }

    @Test
    fun `a site that takes a text that is no address as an e-mail is a defect of the site`() =
        runTest {
            var address = ""
            browser.forms[SEND] = listOf(FormField("#mail", "text", "E-poçt", optional = false))
            browser.onAction = { action ->
                when {
                    action.startsWith("navigate") -> opened()
                    action.startsWith("fillSelector #mail=") -> address = action.substringAfter('=')
                    action == "clickSelector $SEND" && address.isEmpty() -> browser.mutated("POST", "/orders", 422)
                    action == "clickSelector $SEND" -> browser.mutated("POST", "/orders", 201).also { shown = "Order\nSaved" }
                }
            }

            val outcome = run()

            outcome.failureReason shouldBe FailureReason.WRONG_EMAIL_ACCEPTED
            outcome.summary shouldContain "'wrong-address'"
        }

    @Test
    fun `an empty form and a wrong address both taken are told in one failure`() =
        runTest {
            browser.forms[SEND] = listOf(FormField("#mail", "text", "E-mail", optional = false))
            browser.onAction = { action ->
                when {
                    action.startsWith("navigate") -> opened()
                    action == "clickSelector $SEND" -> browser.mutated("POST", "/orders", 201).also { shown = "Order\nSaved" }
                }
            }

            val outcome = run()

            outcome.failureReason shouldBe FailureReason.EMPTY_FORM_ACCEPTED
            outcome.summary shouldContain "Also: /order accepted 'wrong-address' as an e-mail address"
        }

    @Test
    fun `a site that refuses the wrong address passes, and a subject is no address`() =
        runTest {
            var address = ""
            for (label in listOf("E-mail", "E-mail subject")) {
                browser.forms[SEND] = listOf(FormField("#mail", "text", label, optional = false))
                browser.onAction = { action ->
                    when {
                        action.startsWith("navigate") -> opened()

                        action.startsWith("fillSelector #mail=") -> address = action.substringAfter('=')

                        action == "clickSelector $SEND" &&
                            address
                                .substringAfter(
                                    '@',
                                    "",
                                ).isEmpty()
                        -> browser.mutated("POST", "/orders", 422)

                        action == "clickSelector $SEND" -> browser.mutated("POST", "/orders", 201).also { shown = "Order\nSaved" }
                    }
                }
                run().status shouldBe ActionStatus.SUCCEEDED
            }
            browser.actions.count { it == "fillSelector #mail=wrong-address" } shouldBe 1
        }

    @Test
    fun `without an accepted filled form nothing is judged, and it says so`() =
        runTest {
            site { name ->
                browser.mutated("POST", "/orders", if (name.isEmpty()) 200 else 400)
                shown = "Order\nSaved"
            }
            run().let {
                it.status shouldBe ActionStatus.SUCCEEDED
                it.summary shouldContain "could not judge"
            }

            // Sent back to the same page both times with the same words: the site may have refused the filled form too.
            site {
                browser.mutated("POST", "/orders", 303)
                shown = "Order\nPhone looks odd"
            }
            run().summary shouldContain "could not judge"
            site {
                browser.mutated("POST", "/orders", 200)
                shown = "Order\nE-poçt düzgün deyil"
            }
            run().status shouldBe ActionStatus.SUCCEEDED

            browser.forms[SEND] = listOf(note, size)
            run().summary shouldContain "asks for no text"

            browser.visibleSelectors.clear()
            run().summary shouldContain "was not shown"
            fixture.actions("empty_form") shouldContain "empty_form: open /order"
        }

    /** A page that says how many places are left and takes a number of people. */
    private class Places(
        var left: Int = 10,
        val takesBelowZero: Boolean = false,
        val takesTooMany: Boolean = false,
        val counts: Boolean = true,
    )

    private suspend fun signUp(places: Places): ActionOutcome {
        val people = FormField("#people", "number", "How many people", optional = false)
        browser.forms[SEND] = listOf(name, people)
        browser.onAction = { action ->
            when {
                action.startsWith("navigate") -> {
                    opened()
                    shown = "Order\nFree seats: ${places.left}"
                }

                action.startsWith("fillSelector ") -> {
                    typed[action.substringAfter('#').substringBefore('=')] = action.substringAfter('=')
                }

                action == "clickSelector $SEND" -> {
                    val asked = typed.getValue("people").toIntOrNull() ?: 0
                    val fine = (asked > 0 || places.takesBelowZero) && (asked <= places.left || places.takesTooMany)
                    if (typed["name"].isNullOrEmpty() || !fine) {
                        browser.mutated("POST", "/orders", 422)
                    } else {
                        browser.mutated("POST", "/orders", 201)
                        if (places.counts) places.left -= asked
                        shown = "Order\nFree seats: ${places.left}\nSigned up: ${typed["name"]}"
                    }
                }
            }
        }
        return run()
    }

    @Test
    fun `a number below zero or above what is left, taken like a real one, is a defect of the site`() =
        runTest {
            signUp(Places(takesBelowZero = true)).let {
                it.failureReason shouldBe FailureReason.WRONG_NUMBER_ACCEPTED
                it.summary shouldContain "/order accepted -2 in 'How many people'"
            }
            signUp(Places(takesTooMany = true)).let {
                it.failureReason shouldBe FailureReason.WRONG_NUMBER_ACCEPTED
                it.summary shouldContain "/order accepted 9 in 'How many people' although it said 'Free seats: 8'"
            }
        }

    @Test
    fun `places that stay the same after one was taken are told, and a site that counts passes`() =
        runTest {
            signUp(Places(counts = false)).let {
                it.failureReason shouldBe FailureReason.LEFT_UNCHANGED
                it.summary shouldContain "/order still says 'Free seats: 10' after its form took 1"
            }
            signUp(Places()).let {
                it.status shouldBe ActionStatus.SUCCEEDED
                it.summary shouldContain "nor with a wrong number in 'How many people'"
            }
        }

    /** Fields typed so far by name, a page that starts as [start] says, and what the site does when the form is sent. */
    private suspend fun page(
        vararg fields: FormField,
        start: () -> String = { "Order" },
        answer: (Map<String, String>) -> Unit,
    ): ActionOutcome {
        browser.forms[SEND] = fields.toList()
        typed.clear()
        browser.onAction = { action ->
            when {
                action.startsWith("navigate") -> {
                    opened()
                    shown = start()
                }

                action.startsWith("fillSelector ") -> {
                    typed[action.substringAfter('#').substringBefore('=')] = action.substringAfter('=')
                }

                action == "clickSelector $SEND" -> {
                    answer(typed)
                }
            }
        }
        return run()
    }

    private val mail = FormField("#mail", "email", "E-mail", optional = false)
    private val password = FormField("#password", "password", "Password", optional = false)
    private val repeated = FormField("#repeated", "password", "Repeat the password", optional = false)

    /** A sign-up that takes each address once; [checks] says what else it asks of the form. */
    private suspend fun account(checks: (Map<String, String>) -> Boolean): ActionOutcome {
        val taken = mutableSetOf<String>()
        return page(mail, password, repeated) { typed ->
            if (checks(typed) && taken.add(typed.getValue("mail"))) {
                browser.mutated("POST", "/register", 201)
                shown = "Your account is open"
            } else {
                browser.mutated("POST", "/register", 422)
            }
        }
    }

    private fun Map<String, String>.addressed() = Regex("[^@]+@[^@]+").matches(getValue("mail"))

    private fun Map<String, String>.repeats() = getValue("password") == getValue("repeated")

    @Test
    fun `an account opened with two different passwords is a defect, each try with a new address and signed out`() =
        runTest {
            val outcome = account { it.addressed() && it.getValue("password").isNotEmpty() }

            outcome.failureReason shouldBe FailureReason.PASSWORD_MISMATCH_ACCEPTED
            outcome.summary shouldContain "although 'Repeat the password' was another password"
            val addresses = browser.actions.filter { it.startsWith("fillSelector #mail=") && "@" in it }
            addresses.toSet().size shouldBe addresses.size
            browser.actions.count { it == "forgetSignIn" } shouldBe browser.actions.count { it.startsWith("navigate") }
            fixture.assertPasswordNotRecorded()
        }

    @Test
    fun `an account without a password or with a wrong address is a defect, and a site that asks for all of it passes`() =
        runTest {
            account { it.addressed() && it.repeats() }.summary shouldContain "without 'Password', 'Repeat the password'"
            account { it.getValue("mail").isNotEmpty() && it.repeats() && it.getValue("password").isNotEmpty() }
                .failureReason shouldBe FailureReason.WRONG_EMAIL_ACCEPTED
            account { it.addressed() && it.repeats() && it.getValue("password").isNotEmpty() }.let {
                it.status shouldBe ActionStatus.SUCCEEDED
                it.summary shouldContain "nor with another password in 'Repeat the password'"
            }
        }

    /** A sign-up for a course that asks [asks] of what is typed, an empty field aside. */
    private suspend fun course(asks: (Map<String, String>) -> Boolean): ActionOutcome =
        page(
            name.copy(required = true),
            mail,
            FormField("#phone", "tel", "Phone", optional = false),
            FormField("#zip", "text", "Post code", optional = false),
            FormField("#age", "number", "Age", optional = false),
        ) { typed ->
            if (typed.values.none { it.isEmpty() } && asks(typed)) {
                browser.mutated("POST", "/course", 201)
                shown = "You are on the list"
            } else {
                browser.mutated("POST", "/course", 422)
            }
        }

    @Test
    fun `values that are wrong on any site are told each, and a site that asks for real ones passes`() =
        runTest {
            val digits = Regex(".*\\d.*")
            val address = Regex("[^@]+@[^@]+")

            fun named(typed: Map<String, String>) = typed.getValue("name").isNotBlank()

            fun reached(typed: Map<String, String>) = digits.matches(typed.getValue("phone")) && digits.matches(typed.getValue("zip"))

            fun real(typed: Map<String, String>) =
                named(typed) && reached(typed) && address.matches(typed.getValue("mail")) && "." !in typed.getValue("age") &&
                    "-" !in typed.getValue("age")
            course(::real).status shouldBe ActionStatus.SUCCEEDED

            course { "@" in it.getValue("mail") && named(it) && reached(it) && "." !in it.getValue("age") && "-" !in it.getValue("age") }
                .let {
                    it.failureReason shouldBe FailureReason.WRONG_EMAIL_ACCEPTED
                    it.summary shouldContain "accepted an address cut off at its '@' ('petek@') in 'E-mail'"
                }
            course { address.matches(it.getValue("mail")) && "-" !in it.getValue("age") }.let {
                it.failureReason shouldBe FailureReason.EMPTY_FORM_ACCEPTED
                it.summary shouldContain "nothing but spaces ('   ') in 'Name'"
                it.summary shouldContain "letters for a telephone number ('abcdefg') in 'Phone'"
                it.summary shouldContain "letters for a post code ('abcdefg') in 'Post code'"
                it.summary shouldContain "a half ('1.5') in 'Age'"
            }
        }

    private suspend fun pay(allows: (Int, Int) -> Boolean): ActionOutcome {
        var money = 1250
        return page(
            FormField("#to", "text", "Pay to", optional = false),
            FormField("#amount", "text", "Amount", optional = false),
            start = { "Balance\n${"%,d".format(Locale.ROOT, money)}.50 AZN" },
        ) { typed ->
            val amount = typed.getValue("amount").toIntOrNull() ?: 0
            if (typed["to"].isNullOrEmpty() || amount <= 0 || !allows(amount, money)) {
                shown += "\nPlease enter another amount"
            } else {
                money -= amount
                browser.mutated("POST", "/bills", 201)
                shown = "Paid to ${typed["to"]}"
            }
        }
    }

    @Test
    fun `a payment above the balance is a defect when the balance falls by what is paid`() =
        runTest {
            pay { _, _ -> true }.let {
                it.failureReason shouldBe FailureReason.WRONG_NUMBER_ACCEPTED
                it.summary shouldContain "in 'Amount' although the balance was"
            }
            pay { amount, money -> amount <= money }.status shouldBe ActionStatus.SUCCEEDED
        }

    @Test
    fun `more than the field itself takes is a defect, also in a form of numbers alone that no server answers`() =
        runTest {
            val limit = FormField("#limit", "number", "Daily limit", optional = false, max = "5000")

            page(limit) { typed -> shown = if (typed["limit"].isNullOrEmpty()) "Order\nLimit is required" else "Order\nNew limit: 100" }
                .summary shouldContain "not clearly accepted"
            val named = FormField("#card", "text", "Card", optional = false)
            page(named, limit) { typed ->
                shown =
                    if (typed["card"].isNullOrEmpty()) "Order\nCard is required" else "Order\nLimit of ${typed["card"]}: ${typed["limit"]}"
            }.let {
                it.failureReason shouldBe FailureReason.WRONG_NUMBER_ACCEPTED
                it.summary shouldContain "accepted 5001 in 'Daily limit' although the field takes 5000 at most"
            }
        }

    @Test
    fun `a site without a server that shows the typed text took the form, and an empty one shown alike is a defect`() =
        runTest {
            page(name) { typed -> shown = "Order\nHello ${typed["name"].orEmpty()}" }
                .failureReason shouldBe FailureReason.EMPTY_FORM_ACCEPTED
        }

    @Test
    fun `what could not be judged is recorded as skipped, not as passed`() =
        runTest {
            site {
                browser.mutated("POST", "/orders", 303)
                shown = "Order\nPhone looks odd"
            }

            run().judged shouldBe false

            fixture.steps.last().status shouldBe StepStatus.SKIPPED
        }

    @Test
    fun `a page without a server that says it is done accepted the form`() =
        runTest {
            val income = FormField("#income", "text", "Monthly income", optional = false)
            browser.forms[SEND] = listOf(name, income)
            var earned = ""
            browser.onAction = { action ->
                when {
                    action.startsWith("navigate") -> {
                        opened()
                    }

                    action.startsWith("fillSelector #income=") -> {
                        earned = action.substringAfter('=')
                    }

                    action == "clickSelector $SEND" -> {
                        shown =
                            if (earned.isEmpty()) "Order\nWrite a number" else "Order\nSimulation completed"
                    }
                }
            }

            val outcome = run()

            outcome.failureReason shouldBe FailureReason.WRONG_NUMBER_ACCEPTED
            browser.actions shouldContain "fillSelector #income=3000"
        }

    @Test
    fun `a page without a server that says it is done to the empty form too accepted it`() =
        runTest {
            for (said in listOf("Quote ready", "Prescription issued", "Access granted")) {
                browser.forms[SEND] = listOf(name)
                browser.onAction = { action ->
                    when {
                        action.startsWith("navigate") -> opened()
                        action == "clickSelector $SEND" -> shown = "Order\n$said"
                    }
                }

                run().failureReason shouldBe FailureReason.EMPTY_FORM_ACCEPTED
            }
        }

    @Test
    fun `a page closed to testers is not judged, and is no fault of the site`() =
        runTest {
            browser.onAction = { if (it.startsWith("navigate")) throw ClosedPageException("/order is closed to testers") }

            val outcome = run()

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.judged shouldBe false
            outcome.failureReason shouldBe FailureReason.BROWSER_ERROR
            outcome.summary shouldContain "/order is closed to testers"
            fixture.run("login").status shouldBe ActionStatus.FAILED
        }

    @Test
    fun `a site that says how long a text must be gets one that long before anything is judged`() =
        runTest {
            val message = FormField("#message", "textarea", "Message", optional = false)
            browser.forms[SEND] = listOf(message)
            browser.visibleSelectors += message.selector
            var text = ""
            browser.onAction = { action ->
                when {
                    action.startsWith("navigate") -> {
                        opened()
                    }

                    action.startsWith("fillSelector #message=") -> {
                        text = action.substringAfter('=')
                    }

                    action == "clickSelector $SEND" -> {
                        shown =
                            if (text.length in 1..49) "Order\nMessage must be minimal 50 characters" else "Order\nThanks for your message"
                    }
                }
            }

            val outcome = run()

            withClue(outcome.summary) { outcome.failureReason shouldBe FailureReason.EMPTY_FORM_ACCEPTED }
        }

    /** A form of one field, called [label], that says it saved whatever it holds and then [keeps] what was typed or not. */
    private suspend fun ofOneField(
        label: String,
        keeps: Boolean,
    ): ActionOutcome {
        browser.forms[SEND] = listOf(name.copy(label = label))
        site { said ->
            browser.mutated("POST", "/orders", 200)
            shown = "Order\nSaved"
            browser.forms[SEND] = listOf(name.copy(label = label, value = if (keeps) said else ""))
        }
        return run()
    }

    @Test
    fun `a note that stays in its field may be cleared, one that is added to a list may not be empty`() =
        runTest {
            for (label in listOf("Personal note", "Notă personală", "Şəxsi qeyd", "Ваша заметка", "Not")) {
                ofOneField(label, keeps = true).let {
                    it.failureReason shouldBe null
                    it.judged shouldBe false
                    it.summary shouldContain "may be cleared"
                }
            }
            for (label in listOf("Введите заметку", "Notunuzu yazın", "Notunuz *", "Notum", "Qeydinizi yazın", "Your notes")) {
                withClue(label) { ofOneField(label, keeps = true).judged shouldBe false }
            }
            ofOneField("Note", keeps = false).failureReason shouldBe FailureReason.EMPTY_FORM_ACCEPTED
            for (label in listOf("Name", "Comment", "Notebook", "Qeydiyyat", "Credit note number")) {
                ofOneField(label, keeps = true).failureReason shouldBe FailureReason.EMPTY_FORM_ACCEPTED
            }
        }

    @Test
    fun `a note whose form is gone once it is saved is judged as before, without asking for the form again`() =
        runTest {
            for (refuses in listOf(false, true)) {
                var gone = false
                val form = listOf(name.copy(label = "Note"))
                val leaving =
                    RunFunctionFixture(AgentTestData.itEmployee, contractSite = false, session = { page ->
                        object : BrowserSession by page {
                            override suspend fun formFields(submitSelector: String): List<FormField> =
                                if (gone) throw BrowserActionException("no button within 15 s") else form
                        }
                    })
                val site = leaving.browser
                site.visibleSelectors += SEND
                var said = ""
                var text = "Order"
                site.snapshotProvider = { PageSnapshot(site.url, "", emptyList(), text) }
                site.onAction = { action ->
                    when {
                        action.startsWith("navigate") -> {
                            leaving.clock.advance(1.seconds)
                            gone = false
                            site.visibleSelectors += SEND
                            text = "Order"
                        }

                        action.startsWith("fillSelector #name=") -> {
                            said = action.substringAfter('=')
                        }

                        action == "clickSelector $SEND" -> {
                            val refused = refuses && said.isBlank()
                            site.mutated("POST", "/notes", if (refused) 422 else 200)
                            text = if (refused) "Order\nWrite something" else "Saved"
                            gone = !refused
                            if (gone) site.visibleSelectors -= SEND
                        }
                    }
                }

                val outcome = leaving.run("empty_form", mapOf("page" to "/order", "submit" to SEND))

                outcome.failureReason shouldBe if (refuses) null else FailureReason.EMPTY_FORM_ACCEPTED
            }
        }

    @Test
    fun `whoever is signed in keeps the sign-in, and a secret of the site never gets the tester's password`() =
        runTest {
            val login = FormField("#login", "text", "User name", optional = false)
            val secret = FormField("#secret", "password", "Secret", optional = false)
            browser.forms[SEND] = listOf(login, secret)
            browser.visibleSelectors += fixture.runtime.target.resolveSelector("session.user_name")
            site { browser.mutated("POST", "/hooks", 422) }

            run()

            browser.actions.none { it == "forgetSignIn" } shouldBe true
            browser.actions.none { fixture.identity.password.reveal() in it } shouldBe true
        }

    @Test
    fun `a page that shows no name keeps the sign-in too when the tester signed in earlier in the run`() =
        runTest {
            val mail = FormField("#mail", "email", "E-mail", optional = false)
            val secret = FormField("#secret", "password", "Password", optional = false)
            browser.forms[SEND] = listOf(mail, secret)
            site { browser.mutated("POST", "/people", 422) }
            val kept = fixture.runtime.storageStatePath
            Files.createDirectories(kept.parent)
            Files.writeString(kept, "{}")
            try {
                run()
            } finally {
                Files.delete(kept)
            }

            browser.actions.none { it == "forgetSignIn" } shouldBe true
        }

    @Test
    fun `a tester that signed in stays so for a form with a password that is no sign-up, though no way out is shown`(
        @TempDir folder: Path,
    ) = runTest {
        val saved = Files.writeString(folder.resolve("session.json"), "{}")
        val signedIn = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false, savedSession = saved)
        signedIn.browser.visibleSelectors += SEND
        signedIn.browser.forms[SEND] =
            listOf(
                FormField("#user", "text", "User name", optional = false),
                FormField("#secret", "password", "Database password", optional = false),
            )

        signedIn.run("empty_form", mapOf("page" to "/admin/databases/create", "submit" to SEND))
        signedIn.browser.actions.none { it == "forgetSignIn" } shouldBe true

        // On a sign-up page it does sign out, and signs in again afterwards.
        signedIn.run("empty_form", mapOf("page" to "/register", "submit" to SEND))
        signedIn.browser.actions.any { it == "forgetSignIn" } shouldBe true
        signedIn.steps.map { it.action } shouldContain "empty_form: sign in again after the account form"
    }

    private companion object {
        const val SEND = "#send"
    }
}
