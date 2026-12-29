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

package az.petek.browser.infrastructure

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.net.URI

class EnvironmentProxyTest {
    private val site = URI("https://shop.test/cart")

    private fun server(
        site: URI,
        vararg environment: Pair<String, String>,
    ): String? = EnvironmentProxy.forSite(site, mapOf(*environment))?.proxy?.server

    @Test
    fun `the site's scheme picks its proxy, in either spelling`() {
        server(site, "HTTPS_PROXY" to "http://proxy.test:3128") shouldBe "http://proxy.test:3128"
        server(site, "https_proxy" to "proxy.test:3128") shouldBe "http://proxy.test:3128"
        server(site, "HTTP_PROXY" to "http://proxy.test:3128").shouldBeNull()
        server(URI("http://shop.test"), "HTTP_PROXY" to "http://proxy.test:80") shouldBe "http://proxy.test:80"
        server(site, "ALL_PROXY" to "socks5://proxy.test:1080") shouldBe "socks5://proxy.test:1080"
        server(site).shouldBeNull()
        server(site, "HTTPS_PROXY" to " ").shouldBeNull()
    }

    @Test
    fun `a site on this machine and the hosts NO_PROXY names are reached directly`() {
        val proxy = "HTTPS_PROXY" to "http://proxy.test:3128"
        listOf(
            "https://localhost:8443",
            "https://127.0.0.1:8443",
            "https://app.localhost",
        ).forEach { server(URI(it), proxy).shouldBeNull() }
        listOf("shop.test", ".test", "*.test", "*", "other.example, shop.test:443").forEach { direct ->
            server(site, proxy, "NO_PROXY" to direct).shouldBeNull()
        }
        server(site, proxy, "NO_PROXY" to "op.test,shop.test.example") shouldBe "http://proxy.test:3128"
    }

    @Test
    fun `the hosts reached directly go to the browser too, and the password is never printed`() {
        val found =
            EnvironmentProxy.forSite(
                site,
                mapOf("HTTPS_PROXY" to "http://user:p%40ss@proxy.test:3128", "NO_PROXY" to "*.intern.test,10.0.0.0/8"),
            )!!

        found.bypass shouldBe "localhost,127.0.0.1,[::1],.intern.test"
        found.proxy.username shouldBe "user"
        found.proxy.password?.reveal() shouldBe "p@ss"
        found.toString() shouldNotContain "p@ss"
    }
}
