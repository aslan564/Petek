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

/** What an empty field's example says about what belongs in it. */
class FieldExampleTest {
    @Test
    fun `digits are written in the form the example shows`() {
        mapOf(
            "NNNN-NNNN-NNNN" to "1234-5678-9012",
            "XXX XXX" to "123 456",
            "000000" to "123456",
            "e.g. 1001-2002-9999" to "1001-2002-9999",
            "Məsələn: 95" to "95",
            "например, 1 000,50" to "1 000,50",
            "5 digits" to "12345",
            "6-digit code" to "123456",
            "6 rəqəmli kod" to "123456",
            "16 haneli" to "1234567890123456",
            "6-значный код" to "123456",
        ).filter { (example, digits) -> FieldExample.digits(example) != digits } shouldBe emptyMap()
    }

    @Test
    fun `words, addresses, codes with letters and a bare zero are no digits`() {
        listOf("", "Your name", "10 Main Street", "xx", "NNN Ltd", "SAVE10", "0", "0.00", "2 digits", "Search 500 products", "Example text")
            .filter { FieldExample.digits(it) != null } shouldBe emptyList()
    }

    @Test
    fun `a number and a code leave no room for a text`() {
        listOf("0.00", "e.g. 95", "NNNN-NNNN", "e.g. SAVE10", "INV-2026-001", "6-digit code").filterNot(FieldExample::isCode) shouldBe
            emptyList()
        listOf("", "Your name", "e.g. Milk", "NEW YORK", "10 Main Street", "e.g. Team 5", "ACME").filter(FieldExample::isCode) shouldBe
            emptyList()
    }
}
