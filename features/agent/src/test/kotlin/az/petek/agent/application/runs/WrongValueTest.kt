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
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class WrongValueTest {
    private fun wrong(
        label: String,
        example: String,
    ) = WrongValue.of(listOf(FormField("#f", "text", label, optional = false, example = example))).map { it.value }

    @Test
    fun `an example that looks like an address or a telephone forbids nothing else`() {
        wrong("Username", "jane@company.example") shouldBe emptyList()
        wrong("Reference", "0123456789") shouldBe emptyList()
    }

    @Test
    fun `the words on a field do`() {
        wrong("E-mail", "jane@company.example") shouldBe listOf("petek@")
        wrong("Telephone", "0123456789") shouldBe listOf("abcdefg")
    }

    @Test
    fun `an example address beside a password makes no account form`() {
        val password = FormField("#p", "password", "Password", optional = false)

        FormValues.signsUp(
            listOf(FormField("#to", "text", "Recipient", optional = false, example = "jane@company.example"), password),
        ) shouldBe
            false
        FormValues.signsUp(listOf(FormField("#to", "text", "E-mail", optional = false), password)) shouldBe true
        val unlabelled = FormField("#u", "text", "jane@site.example", optional = false, example = "jane@site.example", names = "username")
        FormValues.signsUp(listOf(unlabelled, password)) shouldBe true
        val phone = FormField("#t", "text", "Phone", optional = false, example = "Phone", names = "login-phone")
        FormValues.signsUp(listOf(phone, password)) shouldBe false
    }
}
