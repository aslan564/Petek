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

import az.petek.core.time.HarnessTimestamp
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.net.URI
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

class HealthRecorderTest {
    private val at = HarnessTimestamp(Instant.EPOCH, 0)
    private val recorder = HealthRecorder(SiteOrigins(URI("https://shop.test"), URI("https://api.shop.test")))

    @Test
    fun `a resource that failed to load is named by its address, without its query`() {
        recorder.consoleError(
            "Failed to load resource: net::ERR_CERT_AUTHORITY_INVALID",
            at,
            "https://ads.example:8443/pixel.gif?uid=secret",
        )
        // Refused by the tester's own proxy: not the site's to mend.
        recorder.consoleError("Failed to load resource: net::ERR_TUNNEL_CONNECTION_FAILED", at, "https://stats.example/x.js")
        recorder.consoleError("TypeError: x is undefined", at, "https://shop.test/app.js")
        recorder.consoleError("Failed to load resource: the server responded with a status of 404 ()", at, null)

        recorder.since(at, 3.seconds) { it }.consoleErrors shouldContainExactly
            listOf(
                "Failed to load resource: net::ERR_CERT_AUTHORITY_INVALID (https://ads.example:8443/pixel.gif)",
                "TypeError: x is undefined",
                "Failed to load resource: the server responded with a status of 404 ()",
            )
    }

    private val hiddenAnswer = "POST" to "https://api.shop.test/pay?token=x"

    private fun failures() = recorder.since(at, 3.seconds) { it }.failedRequests

    @Test
    fun `the answer to a posted form stays in the tab after an answer that shows nothing or is a file`() {
        recorder.pageAnswered("POST", "https://shop.test/order", 200, at)
        recorder.pageAnswered("GET", "https://shop.test/ping", 204, at)
        recorder.pageAnswered("GET", "https://shop.test/bill.pdf", 200, at, isFile = true)
        recorder.answersPost shouldBe true

        recorder.pageAnswered("GET", "https://shop.test/", 200, at)
        recorder.answersPost shouldBe false
    }

    @Test
    fun `a hidden answer and the failure without a status are one failed request, whichever comes first`() {
        val (method, url) = hiddenAnswer
        recorder.answeredHidden(method, url, 500, at)
        recorder.failed(method, url, "net::ERR_FAILED", at)
        recorder.failed(method, url, "net::ERR_FAILED", at)
        recorder.answeredHidden(method, url, 429, at)

        failures() shouldContainExactly listOf("POST https://api.shop.test/pay -> 500", "POST https://api.shop.test/pay -> 429")
    }

    @Test
    fun `a request the browser called off as the page changed is no failure of the site, an error status before it is`() {
        val (method, url) = hiddenAnswer
        recorder.failed(method, url, "net::ERR_ABORTED", at)
        recorder.failed(method, url, "net::ERR_ABORTED", at, answered = 200)
        failures() shouldBe emptyList()

        recorder.answered(method, url, 500, at)
        recorder.failed(method, url, "net::ERR_ABORTED", at, answered = 500)
        failures() shouldContainExactly listOf("POST https://api.shop.test/pay -> 500")
    }

    @Test
    fun `what broke when the tester's own network changed is no failure of the site`() {
        val page = "https://shop.test/app.js"
        recorder.consoleError("uncaught: TypeError: Failed to fetch", at)
        failures() shouldBe emptyList()
        recorder.since(at, 3.seconds) { it }.consoleErrors shouldContainExactly listOf("uncaught: TypeError: Failed to fetch")

        recorder.failed("GET", page, "net::ERR_NETWORK_CHANGED", at)
        recorder.failed("GET", page, "net::ERR_INTERNET_DISCONNECTED", at)
        recorder.consoleError("Failed to load resource: net::ERR_NETWORK_CHANGED", at, page)
        recorder.consoleError("Failed to load resource: net::ERR_INTERNET_DISCONNECTED", at, page)
        recorder.consoleError("TypeError: x is undefined", at)

        failures() shouldBe emptyList()
        // The page's own words for a call that did not get through are the same network's.
        recorder.since(at, 3.seconds) { it }.consoleErrors shouldContainExactly listOf("TypeError: x is undefined")
    }

    @Test
    fun `the address the tester's own proxy refused is kept, one nobody knows is not`() {
        recorder.failed("GET", "https://pictures.example/a.png?size=2", "net::ERR_TUNNEL_CONNECTION_FAILED", at)
        recorder.failed("GET", "https://gone.example/b.png", "net::ERR_NAME_NOT_RESOLVED", at)

        recorder.since(at, 3.seconds) { it }.keptAway shouldBe setOf("https://pictures.example/a.png?size=2")
    }

    @Test
    fun `a request without an answer keeps the browser's reason`() {
        recorder.failed("GET", "https://api.shop.test/a", "net::ERR_CONNECTION_REFUSED", at)
        recorder.failed("GET", "https://stats.example/a", "net::ERR_CONNECTION_REFUSED", at)

        failures() shouldContainExactly listOf("GET https://api.shop.test/a -> net::ERR_CONNECTION_REFUSED")
    }
}
