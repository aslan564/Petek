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

package az.petek.verification.domain

import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.SessionOptions
import az.petek.browser.infrastructure.PlaywrightBrowserEngine
import az.petek.core.time.SystemHarnessClock
import az.petek.verification.testing.assertionInput
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.net.URI
import kotlin.time.Duration.Companion.seconds

/** In real Chromium: a form the browser itself holds back is told apart from one nobody sent. */
class HeldBackFormTest {
    @Test
    fun `the field that kept the form back is named, another form's needed field is not`() =
        runBlocking<Unit> {
            val clock = SystemHarnessClock()
            val engine = PlaywrightBrowserEngine(clock)
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                val page = PAGE.toByteArray()
                exchange.responseHeaders.add("Content-Type", "text/html")
                exchange.sendResponseHeaders(200, page.size.toLong())
                exchange.responseBody.use { it.write(page) }
            }
            server.start()
            try {
                val address = "http://127.0.0.1:${server.address.port}"
                val session = engine.start(BrowserEngineConfig()).open(SessionOptions("tester", URI(address)))
                session.navigate("/")
                val input = assertionInput(session).copy(actionStartedAt = clock.now())

                SavedOnceCheck().nothingSent(input)!! shouldNotContain "held the form back"
                session.clickSelector("#save")

                SavedOnceCheck().nothingSent(input)!! shouldContain "its field 'amount' is empty or wrong"
                session.fillSelector("[name=amount]", "3")
                session.clickSelector("#save")
                session.waitForSelector("#save", 5.seconds)
                SavedOnceCheck().nothingSent(input) shouldBe null
                session.close()
            } finally {
                engine.stop()
                server.stop(0)
            }
        }

    private companion object {
        const val PAGE =
            "<form method=post><input name=news type=email required><button>Subscribe</button></form>" +
                "<form method=post><input name=title><input name=amount required><button id=save>Save</button></form>"
    }
}
