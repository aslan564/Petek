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

package az.petek.app.campaign

import az.petek.agent.application.DefaultAgentLoop
import az.petek.agent.application.InMemorySharedRunState
import az.petek.agent.application.PlaceholderResolver
import az.petek.agent.application.PromptBuilder
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.AgentVariables
import az.petek.agent.domain.JsonDecisionProtocol
import az.petek.agent.domain.RepeatedStateLoopDetector
import az.petek.agent.domain.StepContext
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.SessionOptions
import az.petek.browser.infrastructure.PlaywrightBrowserEngine
import az.petek.campaign.domain.TargetProfile
import az.petek.campaign.domain.TemplateContext
import az.petek.core.ids.AgentId
import az.petek.core.ids.CorrelationId
import az.petek.core.ids.RunId
import az.petek.core.model.RegistrationMode
import az.petek.core.model.Role
import az.petek.core.security.Secret
import az.petek.core.testing.SequentialIdGenerator
import az.petek.core.time.SystemHarnessClock
import az.petek.evidence.testing.InMemoryArtifactStore
import az.petek.evidence.testing.InMemoryEvidence
import az.petek.identity.domain.Identity
import az.petek.llm.testing.ScriptedLlmClient
import az.petek.mail.application.AwaitVerificationUseCase
import az.petek.mail.domain.MailPurpose
import az.petek.mail.domain.MailTimeoutException
import az.petek.mail.domain.VerificationCode
import az.petek.oracle.testing.FakeTargetOracle
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.Executors
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.measureTimedValue

/**
 * A site whose answers come late, with a real Chromium: a save that is refused after [LATE_MS], a list that a form
 * asks for, and a page that keeps a long poll open. What the site answered must be in the AI's very next question, or
 * the AI decides on a page that no longer holds; and a long poll must not hold the tester (2026-12-29).
 */
@Tag("e2e")
class LateAnswerEndToEndTest {
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newVirtualThreadPerTaskExecutor()
            createContext("/") { it.answer(PAGE, "text/html; charset=utf-8") }
            createContext("/api/save") {
                Thread.sleep(LATE_MS)
                it.answer("Bu ad artıq var")
            }
            createContext("/api/poll") {
                Thread.sleep(POLL_MS)
                it.answer("")
            }
            start()
        }
    private val base = URI("http://127.0.0.1:${server.address.port}/")
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())

    @AfterEach
    fun stop() {
        runBlocking { engine.stop() }
        server.stop(0)
    }

    private fun HttpExchange.answer(
        body: String,
        type: String = "text/plain; charset=utf-8",
    ) {
        val bytes = body.toByteArray()
        responseHeaders.add("Content-Type", type)
        sendResponseHeaders(200, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    /** Runs the task with [first] as the AI's only action; what the AI read next, and how long the task took. */
    private fun afterFirst(
        first: String,
        query: String = "",
    ): Pair<String, Duration> =
        runBlocking {
            val session = engine.start(BrowserEngineConfig()).open(SessionOptions("a02", base))
            val answers = ArrayDeque(listOf(first, DONE))
            val llm = ScriptedLlmClient { _ -> Json.parseToJsonElement(answers.removeFirst()).jsonObject }
            val loop =
                DefaultAgentLoop(
                    llm = llm,
                    protocol = JsonDecisionProtocol(),
                    loopDetectorFactory = { RepeatedStateLoopDetector() },
                    recorder = InMemoryEvidence(),
                    artifacts = InMemoryArtifactStore(),
                    verification = NoMail,
                    oracle = FakeTargetOracle(),
                    prompts = PromptBuilder(JsonDecisionProtocol()),
                    resolver = PlaceholderResolver(),
                    clock = SystemHarnessClock(),
                    ids = SequentialIdGenerator(),
                )
            session.navigate("$base$query")
            val (outcome, took) = measureTimedValue { loop.execute(runtime(session), "Yadda saxla", step()) }
            outcome.status shouldBe ActionStatus.SUCCEEDED
            session.close()
            llm.requests[1]
                .messages
                .single()
                .content to took
        }

    @Test
    fun `a late refusal of a click is in the AI's next question`() {
        val (question, _) = afterFirst("""{"reason": "save", "tool": "click", "ref": 2}""")

        question shouldContain "OK: clicked. The address stayed the same. New text: Bu ad artıq var."
    }

    @Test
    fun `a late refusal of a form is in the AI's next question`() {
        val (question, _) =
            afterFirst("""{"reason": "save", "tool": "fill_form", "fields": [{"ref": 1, "text": "Qeyd"}], "submit_ref": 2}""")

        question shouldContain "New text: Bu ad artıq var."
    }

    @Test
    fun `a long poll open since before the click does not hold the tester`() {
        val (question, took) = afterFirst("""{"reason": "local", "tool": "click", "ref": 3}""", query = "?poll")

        question shouldContain "New text: Açıldı."
        took shouldBeLessThan DefaultAgentLoop.ANSWER_TIMEOUT
    }

    private fun runtime(session: az.petek.browser.domain.BrowserSession) =
        AgentRuntime(
            runId = RunId("run_late_answer"),
            identity =
                Identity(
                    agentId = AgentId.of(2),
                    displayName = "Tester 2",
                    email = "tester.a02@test.portal.example",
                    password = Secret("Pw-2-Secret-9x!"),
                    phone = "+994501000002",
                    role = Role.EMPLOYEE,
                    department = "IT",
                    registration = RegistrationMode.INVITE,
                ),
            roster = emptyList(),
            session = session,
            target = TargetProfile.DEFAULT,
            variables = AgentVariables(),
            shared = InMemorySharedRunState(),
            runStartedAt = Instant.now(),
            storageStatePath = Path.of("build", "test-state", "a02.json"),
            siteHosts = setOf("127.0.0.1"),
        )

    private fun step() =
        StepContext(
            scenarioStep = "save",
            correlationId = CorrelationId("cor_late_answer"),
            templates = TemplateContext(lastId = null, self = emptyMap(), eventIds = emptyMap()),
            maxSteps = 10,
            timeout = 2.minutes,
        )

    /** No step here reads mail. */
    private object NoMail : AwaitVerificationUseCase {
        override suspend fun await(
            to: String,
            since: Instant,
            purpose: MailPurpose,
            timeout: Duration,
            pollInterval: Duration,
        ): VerificationCode = throw MailTimeoutException(to, timeout)
    }

    private companion object {
        const val LATE_MS = 700L

        /** Longer than the tester ever waits for an answer. */
        const val POLL_MS = 20_000L
        const val DONE = """{"reason": "seen", "tool": "done", "summary": "seen"}"""
        const val PAGE =
            """<!doctype html><html lang="az"><body><h1>Qeyd</h1>
            <input aria-label="Ad">
            <button onclick="fetch('/api/save', {method: 'POST'}).then(r => r.text()).then(t => s.textContent = t)">Yadda saxla</button>
            <button onclick="s.textContent = 'Açıldı'">Aç</button>
            <p id="s"></p><script>if (location.search) fetch('/api/poll')</script></body></html>"""
    }
}
