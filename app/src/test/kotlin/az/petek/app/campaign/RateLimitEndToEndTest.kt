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
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * A site that answers `429 Too Many Requests` (a per-user limit such as 100 requests a minute), with a real Chromium:
 * the tester's agent sees the 429 the page's own request got and waits it out before its next action, longer while the
 * 429s go on, with the campaign's action gap kept too. Nothing of it turns into a failed step (2026-12-07).
 */
@Tag("e2e")
class RateLimitEndToEndTest {
    private val hits = AtomicInteger()
    private val hitTimes = CopyOnWriteArrayList<Long>()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                val body = PAGE.toByteArray()
                exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            // The first two saves are refused as a rate-limited site would, the third is saved.
            createContext("/api/save") { exchange ->
                hitTimes += System.nanoTime()
                val status = if (hits.incrementAndGet() <= 2) 429 else 200
                exchange.sendResponseHeaders(status, -1)
                exchange.close()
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

    @Test
    fun `a tester waits out the site's 429 answers and keeps its action gap, and the task still succeeds`() =
        runBlocking {
            val session = engine.start(BrowserEngineConfig()).open(SessionOptions("a02", base))
            val answers = ArrayDeque<String>(listOf(SAVE, SAVE, SAVE, DONE))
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
            session.navigate(base.toString())

            val outcome = loop.execute(runtime(session), "Yadda saxla", step(actionGap = 2.seconds))

            withTimeout(5.seconds) { while (hits.get() < 3) delay(50) }
            outcome.status shouldBe ActionStatus.SUCCEEDED
            val history =
                llm.requests
                    .last()
                    .messages
                    .single()
                    .content
            history shouldContain "OK: clicked. The site answered 429 Too Many Requests; waited 5 s before this action."
            history shouldContain "OK: clicked. The site answered 429 Too Many Requests; waited 10 s before this action."
            // The page's own requests: the first two refused, then 5 s and 10 s of waiting before the next save.
            val apart = hitTimes.zipWithNext { a, b -> (b - a) / 1_000_000 }
            apart[0] shouldBeGreaterThanOrEqual 5_000L
            apart[1] shouldBeGreaterThanOrEqual 10_000L
            session.close()
        }

    private fun runtime(session: az.petek.browser.domain.BrowserSession) =
        AgentRuntime(
            runId = RunId("run_rate_limit"),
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

    private fun step(actionGap: Duration) =
        StepContext(
            scenarioStep = "save",
            correlationId = CorrelationId("cor_rate_limit"),
            templates = TemplateContext(lastId = null, self = emptyMap(), eventIds = emptyMap()),
            maxSteps = 10,
            timeout = 2.minutes,
            actionGap = actionGap,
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
        const val SAVE = """{"reason": "save", "tool": "click", "ref": 1}"""
        const val DONE = """{"reason": "saved", "tool": "done", "summary": "saved"}"""
        const val PAGE =
            """<!doctype html><html lang="az"><body><h1>Qeyd</h1>
            <button onclick="fetch('/api/save', {method: 'POST'}).then(r => document.getElementById('s').textContent = r.status)">Yadda saxla</button>
            <p id="s"></p></body></html>"""
    }
}
