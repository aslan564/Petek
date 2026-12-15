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

class ProductionHostsTest {
    private val hosts = ProductionHosts(setOf(" Portal.Example ", "app.portal.example."))

    @Test
    fun `a request to a production host is covered whatever the case, a trailing dot, a port or credentials`() {
        hosts.covers("https://portal.example/orders") shouldBe true
        hosts.covers("https://PORTAL.example./orders") shouldBe true
        hosts.covers("https://portal.example:8443/orders?x=1") shouldBe true
        hosts.covers("https://user:pw@portal.example/") shouldBe true
        hosts.covers("https://app.portal.example/") shouldBe true
    }

    @Test
    fun `an address the strict URI parser refuses is still read, so it cannot slip past the block`() {
        hosts.covers("https://portal.example/a b|c{d}") shouldBe true
        hosts.covers("https://portal.example/%zz") shouldBe true
        hosts.covers("https://portal.example?q=1") shouldBe true
        hosts.covers("https://portal.example#top") shouldBe true
    }

    @Test
    fun `a web address whose host cannot be read at all counts as production, so the block fails closed`() {
        hosts.covers("https:///orders") shouldBe true
        hosts.covers("https://[broken/orders") shouldBe true
        hosts.covers("http://") shouldBe true
    }

    @Test
    fun `other hosts, subdomains and addresses that are not web requests are not covered`() {
        hosts.covers("https://staging.portal.example/orders") shouldBe false
        hosts.covers("https://portal.example.evil.test/") shouldBe false
        hosts.covers("data:text/plain,hello") shouldBe false
        hosts.covers("blob:https://staging.portal.example/1234") shouldBe false
        ProductionHosts(emptySet()).covers("https:///orders") shouldBe false
    }

    @Test
    fun `a host is compared in its ASCII form, as the browser sends it`() {
        ProductionHosts(setOf("bölmə.example")).covers("https://xn--blm-sna19o.example/") shouldBe true
    }
}
