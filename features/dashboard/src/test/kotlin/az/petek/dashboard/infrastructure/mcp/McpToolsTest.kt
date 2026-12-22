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

package az.petek.dashboard.infrastructure.mcp

import az.petek.core.ids.AgentId
import az.petek.core.ids.ArtifactId
import az.petek.core.ids.FindingId
import az.petek.core.ids.RunId
import az.petek.core.ids.StepId
import az.petek.core.testing.FakeHarnessClock
import az.petek.core.testing.SequentialIdGenerator
import az.petek.dashboard.demo.DemoPanelBackend
import az.petek.dashboard.domain.BundleEvidenceView
import az.petek.dashboard.domain.FindingBundleView
import az.petek.dashboard.domain.FindingView
import az.petek.dashboard.domain.PanelBackend
import az.petek.dashboard.domain.ScenarioStatus
import az.petek.dashboard.testing.TempDirArtifactStore
import az.petek.evidence.domain.ArtifactRecord
import az.petek.evidence.domain.ArtifactType
import az.petek.evidence.domain.EvidenceTier
import az.petek.evidence.domain.FindingClass
import az.petek.orchestration.domain.RunOutcome
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.time.Instant

/**
 * Each MCP tool once with what it is for and once with a mistake (an unknown id, a question already answered, a write
 * in a read-only session): the host AI always gets the panel's JSON or an `isError` result it can read, never a crash.
 * McpServerTest covers the protocol itself; this covers the tools behind it.
 */
class McpToolsTest {
    @TempDir
    lateinit var dir: Path

    private val jobs = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterEach
    fun stop() = jobs.cancel()

    private val evidence get() = dir.resolve("evidence")

    private suspend fun demo(exploration: Boolean = true): DemoPanelBackend {
        val backend =
            DemoPanelBackend(
                FakeHarnessClock(),
                SequentialIdGenerator(),
                TempDirArtifactStore(evidence),
                jobs,
                { awaitCancellation() },
                evidence,
            ) { _, _ -> CompletableDeferred<RunOutcome>().await() }
        // Without the seeded exploration the demo has none until one is started.
        backend.seed(liveExploration = !exploration)
        return backend
    }

    /** One tool result of a session on [backend]: its JSON payload and whether it is an error. */
    private class Answer(
        val payload: JsonElement,
        val isError: Boolean,
    ) {
        val obj: JsonObject get() = payload.jsonObject

        fun text(key: String) = obj[key]!!.jsonPrimitive.content

        val error: String get() = text("error")
    }

    private suspend fun call(
        backend: PanelBackend,
        tool: String,
        arguments: String = "{}",
        allowWrites: Boolean = false,
        profiles: Map<String, String> = emptyMap(),
    ): Answer {
        val request = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$tool","arguments":$arguments}}"""
        val output = ByteArrayOutputStream()
        McpServer(
            backend,
            McpSettings("https://staging.portal.test", evidence, allowWrites, "0.1.0-test", profiles),
            ByteArrayInputStream((request + "\n").toByteArray()),
            output,
        ).serve()
        val response = Json.parseToJsonElement(output.toString(Charsets.UTF_8).lines().first { it.isNotBlank() }).jsonObject
        val result = response["result"].shouldNotBeNull().jsonObject
        val text =
            result["content"]!!
                .jsonArray
                .single()
                .jsonObject["text"]!!
                .jsonPrimitive.content
        return Answer(Json.parseToJsonElement(text), result["isError"]!!.jsonPrimitive.boolean)
    }

    // --- targets --------------------------------------------------------------------------------------------------

    @Test
    fun `list_targets names the other sites with a profile and the evidence directory by absolute path`() =
        runBlocking<Unit> {
            val answer = call(demo(), "list_targets", profiles = mapOf("shop" to "https://shop.example"))

            answer.obj["profiles"]!!.jsonArray.single().jsonObject.let {
                it["name"]!!.jsonPrimitive.content shouldBe "shop"
                it["url"]!!.jsonPrimitive.content shouldBe "https://shop.example"
            }
            answer.text("evidenceDir") shouldBe evidence.toAbsolutePath().toString()
        }

    // --- explorer -------------------------------------------------------------------------------------------------

    @Test
    fun `the explorer's questions are listed with the answers so far, and one is answered only once`() =
        runBlocking<Unit> {
            val backend = demo()

            val unknowns = call(backend, "list_unknowns").payload.jsonArray.map { it.jsonObject }
            unknowns.map { it["id"]!!.jsonPrimitive.content } shouldContainAll listOf("u_1", "u_2")
            unknowns.single { it["id"]!!.jsonPrimitive.content == "u_1" }["answer"] shouldBe JsonNull
            unknowns
                .single { it["id"]!!.jsonPrimitive.content == "u_2" }["answer"]!!
                .jsonPrimitive.content
                .isNotBlank()
                .shouldBeTrue()

            val answered = call(backend, "answer_unknown", """{"unknownId":"u_1","answer":"Only the admin invites"}""")
            answered.isError.shouldBeFalse()
            answered.text("instructions") shouldContain "Only the admin invites"

            val again = call(backend, "answer_unknown", """{"unknownId":"u_1","answer":"again"}""")
            again.isError.shouldBeTrue()
            again.error shouldBe "Bu suala artıq cavab verilib."
            call(backend, "answer_unknown", """{"unknownId":"u_nope","answer":"x"}""").error shouldBe "Belə sual yoxdur."
        }

    @Test
    fun `before any exploration the explorer tools say so instead of failing`() =
        runBlocking<Unit> {
            val backend = demo(exploration = false)

            call(backend, "list_unknowns").let {
                it.isError.shouldBeTrue()
                it.error shouldBe "Hələ kəşfiyyat olmayıb."
            }
            call(backend, "get_exploration").payload shouldBe JsonNull
            call(backend, "compare_explorations").payload shouldBe JsonNull
            call(backend, "generate_scenario").isError.shouldBeTrue()
            call(backend, "cancel_exploration", allowWrites = true)
                .obj["cancelled"]!!
                .jsonPrimitive.boolean
                .shouldBeFalse()
        }

    @Test
    fun `the exploration, what changed on the site, and a draft scenario from it`() =
        runBlocking<Unit> {
            val backend = demo()

            call(backend, "get_exploration").text("id") shouldBe "exp_demo_1"
            call(backend, "compare_explorations")
                .obj["changes"]!!
                .jsonArray
                .isNotEmpty()
                .shouldBeTrue()
            val draft = call(backend, "generate_scenario")
            draft.isError.shouldBeFalse()
            draft.obj["version"]!!
                .jsonObject["status"]!!
                .jsonPrimitive.content shouldBe "DRAFT"
            draft.text("yaml") shouldContain "campaign"
        }

    @Test
    fun `an exploration that writes is refused in a read-only session before anything starts`() =
        runBlocking<Unit> {
            val backend = demo()

            val refused = call(backend, "explore_site", """{"allowWrites":true}""")

            refused.isError.shouldBeTrue()
            refused.obj["problems"]!!
                .jsonArray
                .single()
                .jsonObject["field"]!!
                .jsonPrimitive.content shouldBe "allowWrites"
            refused.payload.toString() shouldContain "--allow-writes"
            backend.exploration()!!.id shouldBe "exp_demo_1"
        }

    @Test
    fun `explore_site starts with the tool's instructions and budget, and cancel_exploration stops it`() =
        runBlocking<Unit> {
            val backend = demo(exploration = false)

            val started = call(backend, "explore_site", """{"instructions":"only the price page","maxPages":3,"maxMinutes":2}""")

            started.isError.shouldBeFalse()
            started.text("status") shouldBe "RUNNING"
            started.text("instructions") shouldContain "only the price page"
            started.text("target") shouldBe "https://staging.portal.test"
            call(backend, "cancel_exploration", allowWrites = true)
                .obj["cancelled"]!!
                .jsonPrimitive.boolean
                .shouldBeTrue()
            backend.exploration()!!.status.name shouldBe "CANCELLED"
        }

    // --- scenarios ------------------------------------------------------------------------------------------------

    @Test
    fun `two scenario versions are diffed, a plan is read, and only an approved version is frozen`() =
        runBlocking<Unit> {
            val backend = demo()
            val versions = backend.scenarios()
            val approved = versions.first { it.status == ScenarioStatus.APPROVED }.id
            val draft = versions.first { it.status == ScenarioStatus.DRAFT }.id

            call(backend, "diff_scenarios", """{"fromId":"$approved","toId":"$draft"}""").obj.keys shouldContainAll
                setOf("from", "to", "lines")
            call(backend, "diff_scenarios", """{"fromId":"scn_nope","toId":"$draft"}""").error shouldBe "Ssenari tapılmadı."
            call(backend, "get_run_plan", """{"scenarioId":"$approved"}""")
                .obj["steps"]!!
                .jsonArray
                .isNotEmpty()
                .shouldBeTrue()
            call(backend, "get_run_plan", """{"scenarioId":"scn_nope"}""").error shouldBe "Bu ssenarinin planı yoxdur."

            call(backend, "freeze_scenario", """{"id":"$draft"}""", allowWrites = true).let {
                it.isError.shouldBeTrue()
                it.error shouldBe "Yalnız təsdiqlənmiş versiya dondurula bilər."
            }
            call(backend, "freeze_scenario", """{"id":"$approved"}""", allowWrites = true).text("status") shouldBe "FROZEN"
        }

    // --- runs -----------------------------------------------------------------------------------------------------

    @Test
    fun `a run's status, its stability across repeats, its triage and its teardown`() =
        runBlocking<Unit> {
            val backend = demo()
            val runs = backend.runs()
            val finished = runs.first { it.result.name == "FAILED" }.runId.value
            val group = runs.first { it.repeatGroup != null }.repeatGroup!!

            call(backend, "get_run_status", """{"runId":"$finished"}""").let {
                it.text("runId") shouldBe finished
                it.obj.keys shouldContainAll setOf("reportDirectory", "waitedToEnd")
                it.obj["waitedToEnd"] shouldBe JsonNull
            }
            call(backend, "get_run_status", """{"runId":"run_nope"}""").error shouldBe "Run tapılmadı."
            call(backend, "get_stability", """{"repeatGroup":"$group"}""").text("repeatGroup") shouldBe group
            call(backend, "get_stability", """{"repeatGroup":"rg_nope"}""").payload shouldBe JsonNull
            call(backend, "run_triage", """{"runId":"$finished"}""").text("runId") shouldBe finished
            call(backend, "get_triage", """{"runId":"$finished"}""")
                .obj["verdicts"]!!
                .jsonArray
                .isNotEmpty()
                .shouldBeTrue()
            call(backend, "run_triage", """{"runId":"run_nope"}""").error shouldBe "Run tapılmadı."

            call(backend, "teardown", """{"runId":"$finished"}""", allowWrites = true).let {
                it.text("runId") shouldBe finished
                it.obj["removed"]!!.jsonArray.size shouldBe 1
                it.obj["failures"]!!.jsonArray.size shouldBe 0
            }
            call(backend, "teardown", """{"runId":"$finished"}""").isError.shouldBeTrue()
            call(backend, "cancel_run", allowWrites = true)
                .obj["cancelled"]!!
                .jsonPrimitive.boolean
                .shouldBeFalse()
        }

    /** The demo with one judged finding on [RUN], its bundle and its screenshot. */
    private class WithFinding(
        demo: DemoPanelBackend,
    ) : PanelBackend by demo {
        val finding =
            FindingView(
                findingId = FindingId("fnd_1"),
                findingClass = FindingClass.DELIVERY_UI,
                scenarioStep = "chat",
                agentId = AgentId("a03"),
                a = "sent at 10:00:01",
                b = "a05 never saw it",
                c = "the API has the message",
                note = "Delivery failed in the UI.",
                artifactIds = listOf(SHOT),
                evidenceTier = EvidenceTier.UI_NETWORK,
            )

        override suspend fun findings(runId: RunId): List<FindingView> = if (runId == RUN) listOf(finding) else emptyList()

        override suspend fun findingBundles(
            runId: RunId,
            findingId: String?,
        ): List<FindingBundleView> =
            if (runId != RUN || (findingId != null && findingId != finding.findingId.value)) {
                emptyList()
            } else {
                listOf(
                    FindingBundleView(
                        finding = finding,
                        target = "https://staging.portal.test",
                        stepAction = "wait_text",
                        stepStatus = "FAILED",
                        stepDetail = "the message did not show within 10s",
                        stepStartedAt = Instant.parse("2026-12-21T10:00:01Z"),
                        stepDurationMs = 10_000,
                        correlationId = "cor_7",
                        evidence = listOf(BundleEvidenceView(SHOT.value, "SCREENSHOT", "/evidence/run_f/a05/0001.png", null)),
                        serverLog = listOf("POST /messages 201"),
                    ),
                )
            }

        override suspend fun explorationArtifact(artifactId: ArtifactId): ArtifactRecord? =
            if (artifactId != SHOT) {
                null
            } else {
                ArtifactRecord(SHOT, RUN, StepId("stp_1"), ArtifactType.SCREENSHOT, "run_f/a05/0001.png", "ab12", 2_048)
            }

        companion object {
            val RUN = RunId("run_f")
            val SHOT = ArtifactId("art_1")
        }
    }

    @Test
    fun `a finding comes with its three sources, its bundle with step and server log, and its evidence by path`() =
        runBlocking<Unit> {
            val backend = WithFinding(demo())

            val finding =
                call(backend, "get_findings", """{"runId":"run_f"}""")
                    .payload.jsonArray
                    .single()
                    .jsonObject
            finding["class"]!!.jsonPrimitive.content shouldBe "DELIVERY_UI"
            finding["c"]!!.jsonPrimitive.content shouldBe "the API has the message"
            finding["artifactIds"]!!
                .jsonArray
                .single()
                .jsonPrimitive.content shouldBe "art_1"
            call(backend, "get_findings", """{"runId":"run_other"}""").payload shouldBe JsonArray(emptyList())

            val bundle =
                call(
                    backend,
                    "get_finding_bundle",
                    """{"runId":"run_f","findingId":"fnd_1"}""",
                ).payload.jsonArray.single().jsonObject
            bundle["finding"]!!.jsonObject["findingId"]!!.jsonPrimitive.content shouldBe "fnd_1"
            bundle["step"]!!.jsonObject.let {
                it["action"]!!.jsonPrimitive.content shouldBe "wait_text"
                it["durationMs"]!!.jsonPrimitive.long shouldBe 10_000
                it["correlationId"]!!.jsonPrimitive.content shouldBe "cor_7"
            }
            bundle["serverLog"]!!
                .jsonArray
                .single()
                .jsonPrimitive.content shouldBe "POST /messages 201"
            bundle["evidence"]!!
                .jsonArray
                .single()
                .jsonObject["type"]!!
                .jsonPrimitive.content shouldBe "SCREENSHOT"
            call(backend, "get_finding_bundle", """{"runId":"run_f","findingId":"fnd_nope"}""").payload shouldBe JsonArray(emptyList())

            val shot = call(backend, "get_evidence", """{"artifactId":"art_1"}""")
            shot.text("path") shouldBe evidence.toAbsolutePath().resolve("run_f/a05/0001.png").toString()
            shot.text("type") shouldBe "SCREENSHOT"
            shot.obj["sizeBytes"]!!.jsonPrimitive.long shouldBe 2_048
            call(backend, "get_evidence", """{"artifactId":"art_nope"}""").error shouldBe "Sübut tapılmadı və ya göstərilməyib."
        }

    @Test
    fun `an unexpected failure behind a tool is a readable tool error that leaks nothing of the exception`() =
        runBlocking<Unit> {
            val demo = demo()
            val broken =
                object : PanelBackend by demo {
                    override suspend fun runs() = throw IllegalStateException("db password=hunter2 at /secret/path")
                }

            val answer = call(broken, "list_runs")

            answer.isError.shouldBeTrue()
            answer.error shouldBe "Gözlənilməz xəta baş verdi; ətraflı məlumat loqdadır."
            answer.payload
                .toString()
                .contains("hunter2")
                .shouldBeFalse()
        }

    @Test
    fun `get_test before any test points to test_site`() =
        runBlocking<Unit> {
            call(demo(), "get_test").let {
                it.isError.shouldBeTrue()
                it.error shouldContain "test_site"
            }
            call(demo(), "cancel_test", allowWrites = true)
                .obj["cancelled"]!!
                .jsonPrimitive.boolean
                .shouldBeFalse()
        }
}
