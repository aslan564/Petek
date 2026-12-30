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

package az.petek.core.security

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SensitiveTextTest {
    @Test
    fun `secret query values are masked and other parameters kept`() {
        SensitiveText.scrub("https://portal.example/verify?token=abc123&lang=az") shouldBe
            "https://portal.example/verify?token=***&lang=az"
        SensitiveText.scrub("/reset?email=a@b.test&code=884213") shouldBe "/reset?email=a@b.test&code=***"
        SensitiveText.scrub("/cb#access_token=xyz&state=1") shouldBe "/cb#access_token=***&state=1"
        SensitiveText.scrub("?apiKey=k1&X-Amz-Signature=s1&sig=s2&otp=1") shouldBe "?apiKey=***&X-Amz-Signature=***&sig=***&otp=***"
    }

    @Test
    fun `an HTML-escaped query is masked too`() {
        SensitiveText.scrub("/v?lang=az&amp;token=abc") shouldBe "/v?lang=az&amp;token=***"
    }

    @Test
    fun `a token inside an encoded address, as a sign-in redirect keeps it, is masked too`() {
        SensitiveText.scrub("http://site.test/login?next=%2F%3Ftoken%3DZx9aB7cD3%2Bq%26lang%3Daz") shouldBe
            "http://site.test/login?next=%2F%3Ftoken%3D***%26lang%3Daz"
        SensitiveText.scrub("/login?next=%2Freset%3Freset_token%3Dabc") shouldBe "/login?next=%2Freset%3Freset_token%3D***"
        SensitiveText.scrub("/login?next=%2Fnotes%3Fpage%3D2") shouldBe "/login?next=%2Fnotes%3Fpage%3D2"
    }

    @Test
    fun `a JWT is masked wherever it stands`() {
        // A made-up token, joined at run time so secret scanners do not take the test for a leak.
        val jwt = listOf("eyJ" + "hbGciOiJub25lIn0", "eyJ" + "zdWIiOiIxIn0", "ZmFrZS1zaWduYXR1cmU").joinToString(".")
        SensitiveText.scrub("the token $jwt here") shouldBe "the token *** here"
    }

    @Test
    fun `a long random path segment of a link is masked`() {
        SensitiveText.scrub("https://portal.example/verify/9f8e7d6c5b4a39281706f5e4d3c2b1a0Zz/done") shouldBe
            "https://portal.example/verify/***/done"
        SensitiveText.scrub("the page GET /reset/9f8e7d6c5b4a39281706f5e4d3c2b1a0Zz answered 403") shouldBe
            "the page GET /reset/*** answered 403"
    }

    @Test
    fun `ordinary text, ids and paths are left alone`() {
        val text = "clicked #12 \"Elan yarat\" on /announcements?page=2&sort=new; evidence run_0192ab34cd56ef7890ab12cd34ef5678/a01"
        SensitiveText.scrub(text) shouldBe text
        SensitiveText.scrub("https://portal.example/announcements/create") shouldBe "https://portal.example/announcements/create"
        SensitiveText.scrub("/posts?author=Aysel&authored=1") shouldBe "/posts?author=Aysel&authored=1"
        SensitiveText.scrub("/cb?auth_code=a1&Authorization=b2&oauth_verifier=c3") shouldBe
            "/cb?auth_code=***&Authorization=***&oauth_verifier=***"
    }

    @Test
    fun `masking twice changes nothing more`() {
        val once = SensitiveText.scrub("https://portal.example/v?token=abc")
        SensitiveText.scrub(once) shouldBe once
    }
}
