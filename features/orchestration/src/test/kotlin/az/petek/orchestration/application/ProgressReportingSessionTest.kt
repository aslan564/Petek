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
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.LookRequest
import az.petek.browser.domain.PageLook
import az.petek.browser.domain.Viewport
import az.petek.browser.testing.EveryCall
import az.petek.browser.testing.FakeBrowserSession
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

class ProgressReportingSessionTest {
    private val fake = FakeBrowserSession("a07")
    private var signals = 0
    private val session = ProgressReportingSession(fake) { signals++ }

    @Test
    fun `every browser call is delegated and reports progress when it starts and when it returns`() =
        runTest {
            session.navigate("/tickets")
            session.snapshot()
            session.click(1)
            session.fill(2, "Noutbuk", submit = true)
            session.select(3, "IT")
            session.clickSelector("#a")
            session.fillSelector("#b", "x")
            session.selectSelector("#c", "HR")
            session.readText("#d")
            session.readAttribute("#e", "data-id")
            session.waitForText("Elan", 1.seconds)
            session.waitForSelector("#f", 1.seconds)
            session.isTextVisible("Elan")
            session.isSelectorVisible("#f")
            session.count("#g")
            session.currentUrl() shouldBe "/tickets"
            session.screenshot()
            session.accessibilitySnapshot()
            session.domSnapshot()
            session.saveStorageState(Path.of("a07.json"))
            session.request("POST", "/api/tickets/1/approve")
            session.networkObservation()

            signals shouldBe 22 * 2
            session.label shouldBe "a07"
            fake.actions shouldContainExactly
                listOf(
                    "navigate /tickets",
                    "click 1",
                    "fill 2=Noutbuk +submit",
                    "select 3=IT",
                    "clickSelector #a",
                    "fillSelector #b=x",
                    "selectSelector #c=HR",
                    "saveStorageState a07.json",
                    "request POST /api/tickets/1/approve",
                )
        }

    @Test
    fun `a look reports progress when it starts and ends`() =
        runTest {
            val look =
                PageLook(
                    shots = emptyList(),
                    viewport = Viewport(1366, 768),
                    pageHeight = 768,
                    landedPath = "/",
                    status = 200,
                    renderer = "chromium 153.0; Linux amd64; headless",
                    settled = false,
                    unsettled = listOf("network"),
                    fonts = emptyList(),
                    anchors = emptyList(),
                    rejectedSelectors = emptyList(),
                )
            fake.pageLook = look
            var signalsDuringLook = -1
            val watched =
                object : BrowserSession by fake {
                    override suspend fun look(request: LookRequest): PageLook? = fake.look(request).also { signalsDuringLook = signals }
                }
            val request = LookRequest(maxHeight = 0)

            ProgressReportingSession(watched) { signals++ }.look(request) shouldBe look

            signalsDuringLook shouldBe 1
            signals shouldBe 2
            fake.lookRequests shouldContainExactly listOf(request)
            fake.lookFailure = BrowserActionException("look failed: page crashed")
            shouldThrow<BrowserActionException> { session.look(request) }.message shouldBe "look failed: page crashed"
            signals shouldBe 4
        }

    @Test
    fun `a failing call still counts and its error reaches the agent unchanged`() =
        runTest {
            fake.failOn = { it.startsWith("click") }

            shouldThrow<BrowserActionException> { session.click(3) }.message shouldBe "scripted failure: click 3"
            signals shouldBe 2
        }

    @Test
    fun `closing the session is not progress`() =
        runTest {
            session.close()

            fake.closed shouldBe true
            signals shouldBe 0
        }

    @Test
    fun `every call reaches the browser underneath and is a sign of life, but for what asks the browser nothing`() {
        val told = EveryCall.through { ProgressReportingSession(it) {} }
        told.filter { (name, call) -> name !in call.reached }.keys.shouldBeEmpty()

        val signs =
            told.keys.associateWith { name ->
                var signs = 0
                EveryCall.through(only = name) { inner -> ProgressReportingSession(inner) { signs++ } }
                signs
            }
        signs.filterValues { it != 2 }.keys shouldBe setOf("getLabel", "takeDownloadNote", "close")
    }
}
