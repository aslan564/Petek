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

import az.petek.agent.testing.AgentTestData
import az.petek.browser.domain.FormField
import az.petek.core.testing.FakeHarnessClock
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** What a tester types into a field the page says little about. */
class FormValuesTest {
    private val identity = AgentTestData.itEmployee

    private fun field(
        label: String,
        names: String = "",
        example: String = "",
        length: Int = 0,
        type: String = "text",
    ) = FormField("#f", type, label, optional = false, names = names, example = example, length = length)

    private fun typed(field: FormField) = FormValues.of(listOf(field), identity, FakeHarnessClock().now(), "TEXT")["#f"]

    @Test
    fun `a field without a label is known by its name, one with a label by the label alone`() {
        typed(field("07xx xxx xxx", names = "phone 07xx xxx xxx", example = "07xx xxx xxx")) shouldBe
            "0700 000 0${identity.phone.takeLast(2)}"
        typed(field("Phone", example = "Your number")) shouldBe identity.phone
        typed(field("", names = "email")) shouldBe identity.email
        typed(field("Title", names = "email-title", example = "A short one")) shouldBe "TEXT"
    }

    @Test
    fun `a personal number is digits, as many as the field takes, or the page's own example`() {
        typed(field("CNP", length = 13)) shouldBe "1234567890123"
        typed(field("National ID", example = "2 940101 123456")) shouldBe "2940101123456"
        typed(field("Passport number")) shouldBe "1234567890"
    }

    @Test
    fun `a colour is written as its code, and a word about colours is not one`() {
        typed(field("#c320f6", names = "color", example = "#c320f6", length = 7)) shouldBe "#3366cc"
        typed(field("Colour", length = 7)) shouldBe "#3366cc"
        typed(field("Favourite colour")) shouldBe "TEXT"
    }

    @Test
    fun `an income is a usual one, a password that opens no account is not the tester's`() {
        typed(field("Monthly income")) shouldBe "3000"
        typed(field("Amount")) shouldBe "1"
        typed(field("Webhook secret", type = "password")) shouldBe "Petek-secret-7"
    }

    @Test
    fun `a word that only holds a count's letters is no count`() {
        val texts =
            listOf("Yaşayış ünvanı", "Essay title", "Names of guests", "Say hello", "Message", "Оценка", "Price note", "Sayt")
        texts.filter { FormValues.counted(listOf(field(it))) != null } shouldBe emptyList()
        texts.filter { typed(field(it)) != "TEXT" } shouldBe emptyList()
    }

    @Test
    fun `a count, a price and an age are told in every language under test`() {
        val numbers =
            listOf("Number of guests", "Guests", "Say", "Otaq sayı", "Bilet sayı *", "Neçə nəfər", "Yaş", "Yaşınız", "Qiyməti", "Age") +
                listOf("Количество", "Цена", "Возраст", "Kişi sayısı", "Fiyat", "Sum", "Suma")
        numbers.filter { FormValues.counted(listOf(field(it))) == null } shouldBe emptyList()
        typed(field("", names = "unitPrice")) shouldBe "1"
    }

    @Test
    fun `a personal number and a postal code are known in Cyrillic, too`() {
        typed(field("ИНН")) shouldBe "1234567890"
        typed(field("Длинный текст")) shouldBe "TEXT"
        typed(field("Почтовый индекс")) shouldBe "10001"
        typed(field("Почта")) shouldBe identity.email
        typed(field("Automobile")) shouldBe "TEXT"
        // "Home address" begins like an age.
        FormValues.whole(listOf(field("Yaşayış ünvanı"), field("Yaşayış yeri"))) shouldBe null
        FormValues.whole(listOf(field("Yaşınız")))?.label shouldBe "Yaşınız"
    }
}
