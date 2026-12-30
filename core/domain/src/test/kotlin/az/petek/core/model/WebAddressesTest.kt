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

package az.petek.core.model

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.net.URI

class WebAddressesTest {
    private fun seen(
        page: String,
        link: String,
    ) = WebAddresses.resolve(URI(page), URI(link)).toString()

    @Test
    fun `a link that is only a question keeps the page's own path`() {
        seen("https://site.test/milestone/3", "?type=all&state=closed") shouldBe "https://site.test/milestone/3?type=all&state=closed"
        seen("https://site.test/milestone/3?old=1#top", "?state=closed#list") shouldBe "https://site.test/milestone/3?state=closed#list"
        seen("https://site.test:8080", "?q=a") shouldBe "https://site.test:8080?q=a"
    }

    @Test
    fun `every other link is read as before`() {
        seen("https://site.test/tickets/17", "../news?x=1") shouldBe "https://site.test/news?x=1"
        seen("https://site.test/tickets/17", "/join?code=1") shouldBe "https://site.test/join?code=1"
        seen("https://site.test/tickets/17", "https://other.test?a=1") shouldBe "https://other.test?a=1"
        seen("https://site.test/tickets/17", "18") shouldBe "https://site.test/tickets/18"
    }

    @Test
    fun `a key is one object and words are a page`() {
        PathSegments.isId("cus_NffrFeUfNV2Hib") shouldBe true
        PathSegments.isId("forgot_password") shouldBe false
        PathSegments.isId("public_access") shouldBe false
        PathSegments.generalize("/user/forgot_password", "{id}") shouldBe "/user/forgot_password"
    }
}
