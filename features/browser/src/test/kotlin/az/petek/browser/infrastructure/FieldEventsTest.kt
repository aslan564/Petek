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

import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.BrowserTopology
import az.petek.browser.domain.SessionOptions
import az.petek.core.time.SystemHarnessClock
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.net.InetSocketAddress
import java.net.URI
import kotlin.time.Duration.Companion.seconds

/** Fields of a page that reads each one only when the visitor leaves it, in real Chromium. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FieldEventsTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory

    private val site =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                val page = PAGE.toByteArray()
                exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                exchange.sendResponseHeaders(200, page.size.toLong())
                exchange.responseBody.write(page)
                exchange.close()
            }
            start()
        }

    @BeforeAll
    fun startEngine() =
        runBlocking<Unit> {
            sessions = engine.start(BrowserEngineConfig(topology = BrowserTopology.SHARED_SERVER))
        }

    @AfterAll
    fun stopEngine() {
        runBlocking { engine.stop() }
        site.stop(0)
    }

    private fun read(fill: suspend (BrowserSession) -> Unit): String? =
        runBlocking {
            val url = URI("http://127.0.0.1:${site.address.port}")
            val session = sessions.open(SessionOptions("tester", url, defaultTimeout = 5.seconds))
            try {
                session.navigate("/")
                fill(session)
                session.clickSelector("#send")
                session.readText("#read")
            } finally {
                session.close()
            }
        }

    @Test
    fun `a chosen option is there when the next field is used`() {
        read {
            it.selectSelector("#subject", "Billing")
            it.fillSelector("#name", "Aysel")
        } shouldBe "subject=billing name=Aysel"
    }

    @Test
    fun `a chosen option is there when the form is sent right after`() {
        read { it.selectSelector("#subject", "Billing") } shouldBe "subject=billing"
        read { session ->
            val subject = session.snapshot().elements.first { it.role == "combobox" }
            session.select(subject.ref, "Delivery")
        } shouldBe "subject=delivery"
    }

    @Test
    fun `boxes, a slider, a date and a colour are left like a visitor leaves them`() {
        read {
            it.clickSelector("#terms")
            it.clickSelector("#card")
            it.fillSelector("#amount", "70")
            it.fillSelector("#day", "2030-01-02")
            it.fillSelector("#paint", "#ff0000")
        } shouldBe "terms=true card=true amount=70 day=2030-01-02 paint=#ff0000"
    }

    private companion object {
        val PAGE =
            """
            <!doctype html><title>Contact</title>
            <select id=subject aria-label=Subject><option value="">Choose<option value=billing>Billing<option value=delivery>Delivery</select>
            <input id=name aria-label=Name><input id=terms type=checkbox><input id=card type=radio name=pay>
            <input id=amount type=range min=0 max=100 value=10><input id=day type=date><input id=paint type=color>
            <button id=send>Send</button><p id=read></p>
            <script>
            const read = [];
            document.addEventListener('focusout', ({target}) => {
              if (target.id === 'send') return;
              read.push(target.id + '=' + (['checkbox', 'radio'].includes(target.type) ? target.checked : target.value));
            });
            document.getElementById('send').onclick = () => { document.getElementById('read').textContent = read.join(' ') };
            </script>
            """.trimIndent()
    }
}
