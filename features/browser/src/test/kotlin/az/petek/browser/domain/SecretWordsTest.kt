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

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SecretWordsTest {
    private fun hides(
        label: String,
        vararg beside: String,
        names: String = "",
        purpose: String = "",
    ) = withClue(label) { SecretWords.shouldHide(OpenField(label, names, purpose, beside.toList())) }

    @Test
    fun `a password is one in every language and spelling`() {
        listOf("Password", "Passwd", "Şifrəm", "ŞİFRƏ", "Yeni parol", "Parolă", "Пароль", "Contraseña", "Şifreniz", "Repeat the password")
            .plus("Visual password")
            .forEach { hides(it) shouldBe true }
        listOf(
            "Password hint",
            "Forgot password?",
            "Wi-Fi password",
            "Parolun uzunluğu",
            "Name",
            "",
            "Compass",
            "Boarding pass number",
            "One-time password",
            "OTP password",
            "Одноразовый пароль",
            "Пароль из SMS",
            "SMS şifrəsi",
            "Birdəfəlik şifrə",
            "Tek kullanımlık şifre",
            "Şifrələmə açarı",
            "I do not want a new password",
            "Şifre sorusu",
            "Parolun bərpası sualı",
            "Şifrəli qeyd",
            "Promo şifre",
            "Dəvət şifrəsi",
            "Webinar parolu",
            "Müvəqqəti parol",
            "Временный пароль",
            "Temporary password",
        ).forEach { hides(it) shouldBe false }
    }

    @Test
    fun `a name may hold the short word between marks, a label may not`() {
        listOf("user_pass", "login-pass", "pass", "userPassword").forEach { withClue(it) { SecretWords.namesPassword(it) shouldBe true } }
        listOf("passenger", "compass").forEach { withClue(it) { SecretWords.namesPassword(it) shouldBe false } }
        hides("Boarding pass") shouldBe false
    }

    @Test
    fun `a PIN is a secret beside a password, a card or an account, and not where it is a town's or good once`() {
        hides("PIN", "IBAN", "Amount") shouldBe true
        hides("PIN kod", "Kartın nömrəsi") shouldBe true
        hides("PIN", "password") shouldBe true
        hides("Password", names = "otp") shouldBe false
        hides("Pass") shouldBe true
        hides("PIN") shouldBe false
        hides("PIN", "Name") shouldBe false
        hides("PIN code", "City", "Card number") shouldBe false
        hides("PIN code", "Card number", names = "pincode") shouldBe false
        hides("PIN", "Card number", purpose = "one-time-code") shouldBe false
        hides("Pinned", "Card number") shouldBe false
    }
}
