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
import az.petek.agent.application.UploadFolder
import az.petek.agent.application.runs.RunFunctionSettings
import az.petek.agent.application.runs.RunFunctions
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.AgentVariables
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.JsonDecisionProtocol
import az.petek.agent.domain.RepeatedStateLoopDetector
import az.petek.agent.domain.StepContext
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.SessionOptions
import az.petek.browser.infrastructure.PlaywrightBrowserEngine
import az.petek.campaign.domain.Flow
import az.petek.campaign.domain.FlowStep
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
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Attaching a test file on a real Chromium (2026-12-07): a flow's `upload` step fills a plain file field and also one
 * hidden behind a button that opens the file chooser; the AI's `upload_file` attaches a file by its name; a file
 * outside the test files folder is never attached.
 */
@Tag("e2e")
class UploadEndToEndTest {
    @TempDir
    lateinit var dir: Path

    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                val body = PAGE.toByteArray()
                exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            start()
        }
    private val base = URI("http://127.0.0.1:${server.address.port}/")
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())

    private val uploads by lazy {
        val folder = Files.createDirectories(dir.resolve("uploads"))
        Files.writeString(folder.resolve("report.pdf"), "%PDF-1.4 test")
        Files.writeString(dir.resolve("secret.key"), "not for the site")
        UploadFolder(folder)
    }

    @AfterEach
    fun stop() {
        runBlocking { engine.stop() }
        server.stop(0)
    }

    @Test
    fun `a flow attaches a test file to a plain file field and to one behind a button`() =
        runBlocking {
            val brick =
                Flow(
                    listOf(
                        FlowStep.Goto("/"),
                        FlowStep.Upload("#plain", "{args.file}"),
                        FlowStep.Upload("#choose", "{args.file}"),
                    ),
                    params = listOf("file"),
                )
            val target = TargetProfile.DEFAULT.copy(flows = TargetProfile.DEFAULT_FLOWS + ("attach" to brick))
            val session = open()

            val outcome = brick(session, target, mapOf("file" to "report.pdf"))

            outcome.status shouldBe ActionStatus.SUCCEEDED
            session.readText("#plain-name") shouldBe "report.pdf 13"
            session.readText("#hidden-name") shouldBe "report.pdf 13"

            val refused = brick(session, target, mapOf("file" to "../secret.key"))
            refused.failureReason shouldBe FailureReason.MISSING_PREREQUISITE
            refused.summary shouldContain "leaves the test files folder"
            session.close()
        }

    @Test
    fun `the AI attaches a test file by its name and is refused a file of the machine`() =
        runBlocking {
            val session = open()
            val answers =
                ArrayDeque(
                    listOf(
                        """{"reason": "r", "tool": "upload_file", "ref": 1, "file": "${dir.resolve("secret.key")}"}""",
                        """{"reason": "r", "tool": "upload_file", "ref": 1, "file": "report.pdf"}""",
                        """{"reason": "r", "tool": "done", "summary": "attached"}""",
                    ),
                )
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
                    uploads = uploads,
                )
            session.navigate(base.toString())

            val outcome = loop.execute(runtime(session, TargetProfile.DEFAULT), "Hesabatı qoş", step())

            outcome.status shouldBe ActionStatus.SUCCEEDED
            session.readText("#plain-name") shouldBe "report.pdf 13"
            val history =
                llm.requests
                    .last()
                    .messages
                    .single()
                    .content
            history shouldContain "is a path of the machine"
            history shouldContain "OK: attached \"report.pdf\"."
            session.close()
        }

    private suspend fun open(): BrowserSession = engine.start(BrowserEngineConfig()).open(SessionOptions("a02", base))

    private suspend fun brick(
        session: BrowserSession,
        target: TargetProfile,
        args: Map<String, String>,
    ) = RunFunctions
        .standard(
            oracle = FakeTargetOracle(),
            verification = NoMail,
            recorder = InMemoryEvidence(),
            artifacts = InMemoryArtifactStore(),
            clock = SystemHarnessClock(),
            ids = SequentialIdGenerator(),
            settings = RunFunctionSettings(uploads = uploads),
        ).find("attach", target)!!
        .execute(runtime(session, target), args, step())

    private fun runtime(
        session: BrowserSession,
        target: TargetProfile,
    ) = AgentRuntime(
        runId = RunId("run_upload"),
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
        target = target,
        variables = AgentVariables(),
        shared = InMemorySharedRunState(),
        runStartedAt = Instant.now(),
        storageStatePath = dir.resolve("a02.json"),
        siteHosts = setOf("127.0.0.1"),
    )

    private fun step() =
        StepContext(
            scenarioStep = "attach",
            correlationId = CorrelationId("cor_upload"),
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
        /** A plain file field first (element [1] for the AI), then a hidden one opened by a button. */
        const val PAGE =
            """<!doctype html><html lang="az"><body><h1>Sənəd</h1>
            <label>Fayl <input id="plain" type="file"
              onchange="document.getElementById('plain-name').textContent = this.files[0].name + ' ' + this.files[0].size"></label>
            <p id="plain-name"></p>
            <input id="hidden" type="file" style="display:none"
              onchange="document.getElementById('hidden-name').textContent = this.files[0].name + ' ' + this.files[0].size">
            <button id="choose" onclick="document.getElementById('hidden').click()">Fayl seç</button>
            <p id="hidden-name"></p></body></html>"""
    }
}
