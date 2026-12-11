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

package az.petek.agent.application

import az.petek.agent.testing.AgentTestData
import az.petek.browser.testing.FakeBrowserSession
import az.petek.core.security.Secret
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class SecretRedactionTest {
    @Test
    fun `a password equal to the e-mail stays on the e-mail and leaves only the password field`() {
        val email = "ada@portal.example"
        val identity = AgentTestData.identity(4).copy(email = email, password = Secret(email))
        val runtime = AgentTestData.runtime(FakeBrowserSession(), identity)
        val page =
            """
            URL: https://staging.portal.test/login
            [1] textbox "E-poçt" value="$email"
            [2] textbox "Şifrə" value="$email"
            Visible text:
            $email
            """.trimIndent()

        val redacted = runtime.redact(page)

        redacted shouldContain "[1] textbox \"E-poçt\" value=\"$email\""
        redacted shouldContain "[2] textbox \"Şifrə\" value=\"{self.password}\""
        redacted shouldContain "Visible text:\n$email"
        redacted.lines().single { it.startsWith("URL:") } shouldBe "URL: https://staging.portal.test/login"
    }
}
