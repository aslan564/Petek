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

package az.petek.orchestration.application

import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.FrameView
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.PageSnapshot
import az.petek.browser.testing.FakeBrowserSession
import az.petek.orchestration.domain.ClosedPaths
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.net.URI

class ClosedPathsBrowserSessionTest {
    private val page = FakeBrowserSession().also { it.url = "https://practice.example/" }
    private val session =
        ClosedPathsBrowserSession(page, URI("https://practice.example/"), ClosedPaths { it.startsWith("/auth") })

    @Test
    fun `a closed page is never opened, by path or by address`() =
        runTest {
            shouldThrow<BrowserActionException> { session.navigate("/auth/login") }.message.orEmpty() shouldContain
                "/auth/login is closed to testers"
            shouldThrow<BrowserActionException> { session.navigate("https://practice.example/auth?next=1") }

            page.actions.shouldBeEmpty()
        }

    @Test
    fun `a closed page inside a frame is not read, so nothing in it can be used`() =
        runTest {
            val button = PageElement(1, "button", "Sign in", "button", null, null, true)
            val frames =
                listOf(
                    "/auth/login",
                    "/products",
                ).map { FrameView(it, listOf(button), "text", address = "https://practice.example$it") }
            page.snapshotProvider = { PageSnapshot(page.url, "", emptyList(), "", frames = frames) }

            val seen = session.snapshot().frames

            seen.map { it.readable to it.elements.size } shouldBe listOf(false to 0, true to 1)
        }

    @Test
    fun `open pages and other hosts work as before`() =
        runTest {
            session.navigate("/products")
            session.fillSelector("#q", "saw")
            session.clickSelector("#go")
            session.navigate("https://login.example/auth")

            page.actions shouldHaveSize 4
        }

    @Test
    fun `a click that leads to a closed page is answered by going back home and fails with the reason`() =
        runTest {
            page.onAction = { if (it.startsWith("click")) page.url = "https://practice.example/auth/login" }

            shouldThrow<BrowserActionException> { session.clickSelector("#sign-in") }.message.orEmpty() shouldContain "/auth/login"

            page.actions.last() shouldContain "navigate /"
        }

    @Test
    fun `no request goes to a closed path, and the page's links to one are not told`() =
        runTest {
            page.pageLinks[page.url] = listOf("/products", "/auth/login")

            session.links() shouldContainExactly listOf("/products")
            shouldThrow<BrowserActionException> { session.request("POST", "/auth/reset") }
            session.request("GET", "/products")

            page.actions shouldContainExactly listOf("request GET /products")
        }

    @Test
    fun `where only a part of the host is open, a tester that leaves it is brought back to that part`() =
        runTest {
            val part =
                ClosedPathsBrowserSession(page, URI("https://practice.example/lab"), ClosedPaths { !it.startsWith("/lab") })
            page.url = "https://practice.example/lab/shop"
            page.onAction = { if (it.startsWith("click")) page.url = "https://practice.example/contact" }

            shouldThrow<BrowserActionException> { part.navigate("/lab/../contact") }
            shouldThrow<BrowserActionException> { part.clickSelector("#owner") }

            page.actions.last() shouldBe "navigate /lab"
        }

    @Test
    fun `nothing is typed on a closed page the site moved to by itself`() =
        runTest {
            page.url = "https://practice.example/auth/login"

            shouldThrow<BrowserActionException> { session.fillSelector("#email", "a@b.test") }

            page.actions shouldContainExactly listOf("navigate /")
        }
}
