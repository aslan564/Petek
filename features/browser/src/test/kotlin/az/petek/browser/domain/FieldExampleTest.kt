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

package az.petek.browser.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** What an empty field's example says about what belongs in it. */
class FieldExampleTest {
    @Test
    fun `made-up digits are written in the form the example shows`() {
        mapOf(
            "NNNN-NNNN-NNNN" to "1234-5678-9012",
            "XXX XXX" to "123 456",
            "4111 1111 1111 XXXX" to "1234 5678 9012 3456",
            "12-3456789" to "12-3456789",
            "98-7654321" to "12-3456789",
            "1234" to "1234",
            "2026" to "2026",
            "000000" to "123456",
            "0000 0000" to "1234 5678",
            "e.g. 1001-2002-9999" to "1234-5678-9012",
            "Example: 4000 1234 5678 9010" to "1234 5678 9012 3456",
            "5 digits" to "12345",
            "6-digit code" to "123456",
            "6 rəqəmli kod" to "123456",
            "16 haneli" to "1234567890123456",
            "6-значный код" to "123456",
        ).filter { (example, digits) -> FieldExample.code(example) != digits } shouldBe emptyMap()
    }

    @Test
    fun `a sum, a day, a telephone, words and codes with letters get no made-up digits`() {
        val numbers =
            listOf(
                "0",
                "0.00",
                "Məsələn: 95",
                "Example: 95",
                "Örn: 95",
                "ex. 4.500,00",
                "например, 1 000,50",
                "20000",
                "10000000",
                "100-500",
                "321",
            )
        val others =
            listOf(
                "",
                "Your name",
                "10 Main Street",
                "xx",
                "NNN Ltd",
                "SAVE10",
                "2 digits",
                "Search 500 products",
                "Example text",
                "2026-01-31",
            )
        val telephones = listOf("050 123 45 67", "555-123-4567", "(555) 000-0000", "+1 (555) 000-0000", "0501234567")

        (numbers + others + telephones).filter { FieldExample.code(it) != null } shouldBe emptyList()
        numbers.filterNot(FieldExample::isNumber) shouldBe emptyList()
        (others + telephones).filter(FieldExample::isNumber) shouldBe emptyList()
        telephones.filterNot(FieldExample::isTelephone) shouldBe emptyList()
        (numbers + others).filter(FieldExample::isTelephone) shouldBe emptyList()
    }

    @Test
    fun `the words on a field make a short number a code`() {
        FieldExample.code("321", named = true) shouldBe "123"
        FieldExample.code("5,000.00", named = true) shouldBe null
    }

    @Test
    fun `a day is written as the example writes it, and is no telephone`() {
        val date = LocalDate.of(2031, 2, 3)
        mapOf(
            "2026-01-31" to "2031-02-03",
            "01.01.2026" to "03.02.2031",
            "31 12 2026" to "03 02 2031",
            "məs. 31/12/2026" to "03/02/2031",
            "12/31/2026" to "02/03/2031",
            "31.12" to null,
            "050 123 45 67" to null,
        ).filter { (example, day) -> FieldExample.day(example, date) != day } shouldBe emptyMap()
        listOf("01.01.2026", "01-02-2026", "01 01 2026", "00-00-00", "09.00-18.00").filter(FieldExample::isTelephone) shouldBe emptyList()
        FieldExample.takesNoText("31.12.2026") shouldBe true
    }

    @Test
    fun `nobody's name, address, telephone or account is kept`() {
        mapOf(
            "Jane Roe" to "",
            "jane@company.example" to "",
            "050 123 45 67" to "+1 (555) 000-0000",
            "4000 1234 5678 9010" to "NNNN NNNN NNNN NNNN",
            "XK21NABZ00000000137010001944" to "AA00AAAA00000000000000000000",
            "4111-1111-1111 1234" to "1",
            "1985-03-12" to "2001-02-28",
            "e.g. 95" to "10",
            "4821" to "1000",
            "12.03.85" to "10.00.00",
            "SAVE10" to "AAAA00",
        ).filter { (example, kept) -> FieldExample.toKeep(example) != kept } shouldBe emptyMap()
    }

    @Test
    fun `what is kept of an example says the same as the example`() {
        val date = LocalDate.of(2031, 2, 3)
        val examples =
            listOf(
                "XXX XXX",
                "NN-NNN",
                "5xx xxx xx xx",
                "0000 00",
                "6-digit code",
                "1234",
                "2026",
                "1001-2002-9999",
                "95",
                "4821",
                "0.00",
                "12.03.85",
                "20000",
                "SAVE10",
            ) +
                listOf("31.12.2026", "12/31/2026", "050 123 45 67", "Jane Roe")

        fun read(example: String) =
            listOf(
                FieldExample.code(example),
                FieldExample.day(example, date),
                FieldExample.isTelephone(example),
                FieldExample.isNumber(example),
            ) +
                FieldExample.takesNoText(example)
        examples.filter { read(FieldExample.toKeep(it)) != read(it) } shouldBe emptyList()
    }

    @Test
    fun `a number and a code leave no room for a text`() {
        listOf(
            "0.00",
            "e.g. 95",
            "NNNN-NNNN",
            "e.g. SAVE10",
            "INV-2026-001",
            "6-digit code",
            "050 123 45 67",
        ).filterNot(FieldExample::takesNoText) shouldBe
            emptyList()
        listOf("", "Your name", "e.g. Milk", "NEW YORK", "10 Main Street", "e.g. Team 5", "ACME").filter(FieldExample::takesNoText) shouldBe
            emptyList()
    }

    @Test
    fun `an endless example is read quickly`() {
        for (endless in listOf(
            "AA1" + "-A".repeat(9_000),
            "0000" + " 00".repeat(9_000),
            "1".repeat(50_000),
        )) {
            FieldExample.takesNoText(endless)
        }
    }
}
