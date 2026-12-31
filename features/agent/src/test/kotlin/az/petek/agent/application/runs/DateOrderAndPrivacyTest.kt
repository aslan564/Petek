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

import az.petek.browser.domain.AskedOfVisitor
import az.petek.browser.domain.GivenConsent
import az.petek.browser.domain.ListFacts
import az.petek.browser.domain.ListRow
import az.petek.browser.domain.OpenField
import az.petek.browser.domain.PageFacts
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.time.Instant

class DateOrderAndPrivacyTest {
    private companion object {
        val MAIL = AskedOfVisitor("E-mail", "email")
        val TERMS = AskedOfVisitor("I accept the terms", "checkbox")
        val NOTHING = PageFacts("", emptyList(), null, "en", emptyList(), emptyList(), emptyList())
        val NOW: Instant = Instant.parse("2025-11-01T10:00:00Z")
    }

    private fun list(vararg days: String) = ListFacts("list", days.mapIndexed { at, day -> ListRow("$at", "Payment $at\n$day\n12.50 AZN") })

    private fun problem(
        heading: String,
        vararg days: String,
    ) = DateOrder.problem(list(*days), "$heading\n" + days.joinToString("\n") { "Payment\n$it" }, heading.lines(), NOW)

    @Test
    fun `dates in the order of their digits are told, by the day or in no order at all they are not`() {
        val byDigits = arrayOf("30.08.2025", "28.09.2025", "28.07.2025", "19.08.2025", "12.10.2025", "01.09.2025")
        problem("History", *byDigits)!! shouldContain "by their first digits"
        problem("History", "12.10.2025", "28.09.2025", "01.09.2025", "30.08.2025", "19.08.2025", "28.07.2025").shouldBeNull()
        problem("History", "12.10.2025", "01.09.2025", "28.09.2025", "19.08.2025", "30.08.2025", "28.07.2025").shouldBeNull()
        // One month: the digits and the days agree.
        problem("History", "30.08.2025", "28.08.2025", "22.08.2025", "19.08.2025", "12.08.2025", "01.08.2025").shouldBeNull()
        // Birthdays through the year.
        problem("Team", "30.12.1990", "28.11.1985", "22.07.2001", "19.05.1979", "12.03.1995", "01.02.1988").shouldBeNull()
        // Too few to tell from chance.
        problem("History", "30.08.2025", "28.09.2025", "28.07.2025", "19.08.2025").shouldBeNull()
        // The month first: in order for whoever reads it so.
        problem("History", "01/30/2025", "02/14/2025", "03/02/2025", "04/28/2025", "05/11/2025", "06/01/2025").shouldBeNull()
    }

    @Test
    fun `a list called the latest that starts with the oldest is told`() {
        val up = arrayOf("2025-05-03", "2025-06-10", "2025-07-01", "2025-08-12", "2025-09-30")
        for (heading in listOf("Recent payments", "Son ödənişlər", "Последние платежи", "Latest orders") +
            listOf("Son kredit ödənişləri", "Recent interviews")) {
            problem(heading, *up)!! shouldContain "calls a list \"$heading\", but it starts with the oldest"
        }
        problem("Recent payments", *up.reversedArray()).shouldBeNull()
        // Three or four rows stand so by chance, when they are in order of something else.
        problem("Recent payments", *up.drop(1).toTypedArray()).shouldBeNull()
        // In order of when they came here, whatever day each of them shows.
        for (heading in listOf("Recently added", "Recently viewed", "Recently updated", "Son əlavə edilənlər", "Недавно добавленные") +
            listOf("Last viewed", "Latest reviews", "Последние отзывы", "Ultimele recenzii", "En son eklenenler")) {
            problem(heading, *up).shouldBeNull()
        }
        for (heading in listOf("Son ödəniş tarixi", "Son gün", "Son başvuru tarihi", "Последний срок", "Latest date")) {
            problem(heading, *up).shouldBeNull()
        }
        // The nearest of what is still to come stands first.
        problem("Latest events", "2025-05-03", "2025-06-10", "2025-07-01", "2025-08-12", "2026-01-30").shouldBeNull()
        // The page says another order, or calls every entry so.
        problem("Recent payments\nSort by date", *up).shouldBeNull()
        problem("Son ödəniş\nSon ödəniş", *up).shouldBeNull()
        for (heading in listOf("Payments", "Last name", "Son", "Upcoming payments", "The recent changes of our prices are these")) {
            problem(heading, *up).shouldBeNull()
        }
    }

    @Test
    fun `only the heading nearest to the list speaks for it, and talk is read from the oldest down`() {
        val up = arrayOf("2025-05-03", "2025-06-10", "2025-07-01", "2025-08-12", "2025-09-30")

        fun under(
            lines: String,
            vararg headings: String,
        ) = DateOrder.problem(list(*up), "$lines\n" + up.joinToString("\n"), headings.toList(), NOW)
        under("Latest orders\nAll of this year", "Latest orders")!! shouldContain "Latest orders"
        // A link of the menu, and a heading of something above.
        under("Latest news\nInvoices", "Invoices").shouldBeNull()
        under("Latest news\nInvoices", "Latest news", "Invoices").shouldBeNull()
        for (heading in listOf("Recent messages", "Latest comments", "Son mesajlar", "Последние сообщения", "Son yorumlar")) {
            under(heading, heading).shouldBeNull()
        }
    }

    private fun told(
        text: String,
        facts: PageFacts = PageFacts("", emptyList(), null, "en", emptyList(), emptyList(), emptyList()),
    ) = PrivacyWords.problems(facts, text)

    @Test
    fun `the whole number of a card is told by its end alone`() {
        val said = told("Pay with\nCard 4539 8842 1100 4821\nTotal").single()
        said shouldContain "4821"
        said shouldNotContain "4539"
        told("Ödəniş üsulu\nKart: 4539 8842 1100 4824").single() shouldContain "4824"
        told("Visa\n4539-8842-1100-4824").single() shouldContain "4824"
    }

    @Test
    fun `a hidden number, an example, an account and any other number are not told`() {
        val fine =
            listOf(
                "Card **** **** **** 4821",
                "Test card: 4539 8842 1100 4821",
                "Card 4242 4242 4242 4242",
                "Gift card 5539 8842 1100 4821",
                "Order 4539 8842 1100 4821",
                "Card account AZ21 4539 8842 1100 4821 0000",
                "Card 1539 8842 1100 4821",
                "Library card 4539 8842 1100 4824",
                "Donate to card 4539 8842 1100 4824",
                "Yardım üçün kart: 4539 8842 1100 4824",
                "Card 5500 0000 0000 0004",
                "Ödəniş üçün kart: 4539 8842 1100 4824",
                "Переведите на карту 4539 8842 1100 4824",
                "Send the money to card 4539 8842 1100 4824",
                "Discount card 4539 8842 1100 4824",
                "Endirim kartı 4539 8842 1100 4824",
                "Bank rekvizitlərimiz\nKart nömrəsi: 4539 8842 1100 4824",
                "Ödəniş üsulları\nKart: 4539 8842 1100 4824",
                "Ödəmə üçün kart: 4539 8842 1100 4824",
                "Для оплаты: карта 4539 8842 1100 4824",
                "Rechizite bancare\nCard: 4539 8842 1100 4824",
                "Our bank details\nCard number: 4539 8842 1100 4824",
                "Карта лояльности 4539 8842 1100 4824",
                "Sadakat kartı no: 4539 8842 1100 4824",
                "Sadiqlik kartı 4539 8842 1100 4824",
                "Tələbə kartı 4539 8842 1100 4824",
                "Fuel card 4539 8842 1100 4824",
                // No bank's number, on a page that speaks of a club.
                "Our club\nPoints\nHistory\nMore\nCard 4539 8842 1100 4821",
                // A number on a picture of a card, that no bank can have given.
                "Visa\n4539 8842 1100 4821",
            )
        fine.forEach { withClue(it) { told(it).shouldBeEmpty() } }
        PrivacyWords.withoutNumbers("Leyla 4539 8842 1100 4824, room 12") shouldBe "Leyla …4824, room 12"
    }

    @Test
    fun `an open secret and a consent given ahead are told with their words`() {
        val facts =
            PageFacts(
                "",
                emptyList(),
                null,
                "en",
                emptyList(),
                emptyList(),
                emptyList(),
                openFields = listOf(OpenField("PIN", beside = listOf("Card number")), OpenField("PIN code", beside = listOf("City"))),
                givenConsents = listOf(GivenConsent("Send me special offers", listOf(MAIL, TERMS))),
            )
        val said = told("", facts)
        said.size shouldBe 2
        said[0] shouldContain "'PIN'"
        said[1] shouldContain "'Send me special offers' ticked"
    }

    @Test
    fun `a box ticked where nobody makes an account is somebody's own choice`() {
        val typed = MAIL.copy(filled = true)
        val secret = AskedOfVisitor("New password", "password")

        fun told(
            label: String,
            vararg beside: AskedOfVisitor,
        ) = withClue("$label beside ${beside.toList()}") {
            told("", NOTHING.copy(givenConsents = listOf(GivenConsent(label, beside.toList())))).size
        }
        told("Newsletter", MAIL, secret) shouldBe 1
        told("Endirim və kampaniyalar barədə yaz", MAIL, TERMS.copy(label = "Şərtlərlə razıyam")) shouldBe 1
        told("Newsletter", typed, secret) shouldBe 0
        told("Account updates by email", MAIL, secret) shouldBe 0
        val none =
            listOf("Order updates without marketing", "Reklamsız sifariş bildirişləri", "Только статус заказа, без рекламы") +
                listOf("Рассылка о статусе заказа", "Yalnız sifariş xəbərləri, reklam deyil", "Sadece sipariş bildirimleri, reklam değil") +
                listOf(
                    "Opt out of marketing",
                    "Order updates (we don’t send marketing)",
                    "Sifariş xəbərləri (reklam göndərilmir)",
                    "Sipariş bildirimleri (reklam içermez)",
                    "Уведомления о заказе, рекламы нет",
                )
        for (label in none) {
            told(label, MAIL, secret) shouldBe 0
        }
        told("Newsletter about your account", MAIL, secret) shouldBe 1
        told("Send me marketing emails. You can opt out at any time", MAIL, secret) shouldBe 1
        told("Newsletter", MAIL, secret, AskedOfVisitor("Current password", "password")) shouldBe 0
        told("I do not want special offers", MAIL, TERMS) shouldBe 0
        told("Remember me", MAIL, secret) shouldBe 0
        told("Согласен на предоставление мне рекламных предложений", MAIL, secret) shouldBe 1
        told("In order to get special offers, tick here", MAIL, secret) shouldBe 1
        told("Vreau oferte și livrare gratuită", MAIL, secret) shouldBe 1
        told("Order updates by SMS", MAIL, secret) shouldBe 0
        told("Sifariş yenilikləri", MAIL, secret) shouldBe 0
        told("Endirim kartım var", MAIL, secret) shouldBe 0
        // Settings and filters: no account is made there.
        told("Marketing e-mails", AskedOfVisitor("Tell me when the terms change", "checkbox")) shouldBe 0
        told("Special offers", AskedOfVisitor("Privacy mode: hide my profile", "checkbox")) shouldBe 0
        told("Endirimli məhsullar", AskedOfVisitor("Şərtsiz qaytarma", "checkbox")) shouldBe 0
        told("Newsletter", secret, AskedOfVisitor("Repeat it", "password")) shouldBe 0
        told("Marketing", MAIL, AskedOfVisitor("Tell me when the terms change", "checkbox")) shouldBe 0
    }
}
