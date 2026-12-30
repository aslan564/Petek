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

package az.petek.agent.application.runs

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.FailureReason
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.ButtonSite
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.SessionOptions
import az.petek.browser.infrastructure.PlaywrightBrowserEngine
import az.petek.core.time.SystemHarnessClock
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.net.URI
import kotlin.time.Duration.Companion.seconds

/** `control_checks` against [ButtonSite] in real Chromium: a healthy page has nothing to tell. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ControlChecksRunFunctionTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory

    @BeforeAll
    fun startEngine() = runBlocking<Unit> { sessions = engine.start(BrowserEngineConfig()) }

    @AfterAll
    fun stopEngine() {
        runBlocking { engine.stop() }
    }

    private suspend fun run(
        site: URI,
        function: String,
        args: Map<String, String>,
    ): ActionOutcome {
        val session = sessions.open(SessionOptions("tester", site, defaultTimeout = 5.seconds))
        return try {
            RunFunctionFixture(AgentTestData.itEmployee, contractSite = false, session = { session }).run(function, args)
        } finally {
            session.close()
        }
    }

    private suspend fun press(
        site: ButtonSite,
        pages: String = "/",
    ): ActionOutcome = site.use { run(it.baseUrl, "control_checks", mapOf("pages" to pages)) }

    private fun ActionOutcome.fine() = withClue(summary) { status shouldBe ActionStatus.SUCCEEDED }

    private fun ActionOutcome.told(
        reason: FailureReason,
        vararg words: String,
    ) = withClue(summary) {
        failureReason shouldBe reason
        words.forEach { summary shouldContain it }
    }

    @Test
    fun `buttons that each do something in their own way are fine, and nothing they send reaches the site`() =
        runBlocking<Unit> {
            val site = ButtonSite()
            val outcome = press(site)
            outcome.fine()
            withClue(outcome.summary) { outcome.summary shouldContain "each did something" }
            site.writes.shouldBeEmpty()
        }

    @Test
    fun `a page that moves by itself or answers late has no silent button`() =
        runBlocking<Unit> {
            listOf(
                "moves by itself",
                "answers late",
            ).map { async { press(ButtonSite(habits = setOf(it))) } }.awaitAll().forEach { it.fine() }
        }

    @Test
    fun `a button, a link and cards that do nothing are told, a clock beside them is no answer`() =
        runBlocking<Unit> {
            val outcome = press(ButtonSite(defects = setOf("button", "link", "cards"), habits = setOf("moves by itself")))
            outcome.told(
                FailureReason.CONTROL_DEAD,
                "3 problem(s)",
                "/: 'Shop now' does nothing when it is pressed",
                "/: 'Forgot your password?' does nothing",
                "'Blue mug', 'Red mug' (and 1 more like it) looks like something to press",
            )
        }

    @Test
    fun `a silent link of the menu is told once however many pages carry it`() =
        runBlocking<Unit> {
            val outcome = press(ButtonSite(defects = setOf("menu")), pages = "/,/help")
            outcome.told(FailureReason.CONTROL_DEAD, "1 problem(s): /: 'Our story'")
        }

    @Test
    fun `a page that cannot live without writing is not judged`() =
        runBlocking<Unit> {
            val outcome = press(ButtonSite(habits = setOf("writes at once"), defects = setOf("button")))
            outcome.fine()
            withClue(outcome.summary) { outcome.summary shouldNotContain "each did something" }
        }
}
