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

import az.petek.agent.application.InMemorySharedRunState
import az.petek.agent.application.runs.RunFunctions
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.AgentVariables
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.StepContext
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.SessionOptions
import az.petek.browser.infrastructure.PlaywrightBrowserEngine
import az.petek.campaign.domain.Campaign
import az.petek.campaign.domain.DefaultCampaignValidator
import az.petek.campaign.domain.StepAction
import az.petek.campaign.domain.TemplateContext
import az.petek.campaign.infrastructure.YamlCampaignSource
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
import az.petek.mail.application.AwaitVerificationUseCase
import az.petek.mail.domain.MailPurpose
import az.petek.mail.domain.MailTimeoutException
import az.petek.mail.domain.VerificationCode
import az.petek.oracle.testing.FakeTargetOracle
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * A brick (a flow of the site's own, run by name from a scenario step) on a real Chromium: the README's example,
 * loaded and validated as a campaign file, fills a form with the step's argument, pauses, saves and sees its ticket,
 * without the AI; a brick waiting for something the page never shows fails as `flow_failed` (2026-12-07).
 */
@Tag("e2e")
class BrickEndToEndTest {
    @TempDir
    lateinit var dir: Path

    private val saves = CopyOnWriteArrayList<Long>()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                if (exchange.requestURI.path == "/api/tickets") saves += System.nanoTime()
                val body = PAGE.toByteArray()
                exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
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
    fun `the README's brick runs from a campaign file on a real browser, with its argument and its pause`() =
        runBlocking {
            val campaign = load(README_BRICK)
            DefaultCampaignValidator().validate(campaign, RunFunctions.NAMES).shouldBeEmpty()
            val run = campaign.steps.single().action as StepAction.Run
            run.args shouldBe mapOf("title" to "Printer {self.agent_id}")
            val session = engine.start(BrowserEngineConfig()).open(SessionOptions("a02", base))
            val started = System.nanoTime()

            val outcome = brick(campaign, session, run.function, mapOf("title" to "Printer a02"))

            outcome.status shouldBe ActionStatus.SUCCEEDED
            session.readText("#list") shouldBe "Printer a02"
            // The pause of 2 s came between the click and the check, so the run took at least that long.
            ((System.nanoTime() - started) / 1_000_000) shouldBeGreaterThanOrEqual 2_000L
            session.close()
        }

    @Test
    fun `a brick whose expected text never shows fails as flow_failed`() =
        runBlocking {
            val campaign =
                load(
                    README_BRICK.replace("""- wait_for: {text: "{args.title}"}""", """- wait_for: {text: "Saxlanmadı", timeout_s: 1}"""),
                )
            val session = engine.start(BrowserEngineConfig()).open(SessionOptions("a02", base))

            val outcome = brick(campaign, session, "create_ticket", mapOf("title" to "Printer a02"))

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.FLOW_FAILED
            session.close()
        }

    private fun load(bricks: String): Campaign {
        val file = dir.resolve("bricks.yaml")
        Files.writeString(file, HEADER.trimIndent().replace("TARGET", base.toString()) + "\n" + bricks.trimIndent())
        return YamlCampaignSource().load(file)
    }

    private suspend fun brick(
        campaign: Campaign,
        session: BrowserSession,
        name: String,
        args: Map<String, String>,
    ) = RunFunctions
        .standard(
            oracle = FakeTargetOracle(),
            verification = NoMail,
            recorder = InMemoryEvidence(),
            artifacts = InMemoryArtifactStore(),
            clock = SystemHarnessClock(),
            ids = SequentialIdGenerator(),
        ).find(name, campaign.target)!!
        .execute(runtime(session, campaign), args, step())

    private fun runtime(
        session: BrowserSession,
        campaign: Campaign,
    ) = AgentRuntime(
        runId = RunId("run_bricks"),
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
        target = campaign.target,
        variables = AgentVariables(),
        shared = InMemorySharedRunState(),
        runStartedAt = Instant.now(),
        storageStatePath = dir.resolve("a02.json"),
        siteHosts = setOf("127.0.0.1"),
    )

    private fun step() =
        StepContext(
            scenarioStep = "tickets",
            correlationId = CorrelationId("cor_bricks"),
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
        val HEADER =
            """
            campaign:
              target: TARGET
              testers: 3
              seed: 7
              tenant: none
              roles: {admin: 1, manager: 0, employee: 2}
              departments: [IT]
              budget: {max_steps_per_agent: 10, max_minutes: 5}
            """

        /** The example of README.md and README.az.md, word for word. */
        val README_BRICK =
            """
            target_profile:
              flows:
                create_ticket:
                  params: [title]
                  steps:
                    - goto: /tickets/new
                    - fill: {selector: "#title", value: "{args.title}"}
                    - click: "#save"
                    - pause: 2            # seconds; for a site that needs time between requests
                    - wait_for: {text: "{args.title}"}
            steps:
              - {id: tickets, actor: "employee[*]", run: {function: create_ticket, args: {title: "Printer {self.agent_id}"}}}
            """

        const val PAGE =
            """<!doctype html><html lang="az"><body><h1>Yeni bilet</h1>
            <input id="title" aria-label="Başlıq">
            <button id="save" onclick="fetch('/api/tickets', {method: 'POST'}).then(() =>
              document.getElementById('list').textContent = document.getElementById('title').value)">Saxla</button>
            <p id="list"></p></body></html>"""
    }
}
