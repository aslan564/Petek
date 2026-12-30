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

import az.petek.core.ids.ArtifactId
import az.petek.core.ids.RunId
import az.petek.dashboard.domain.ExplorationStatus
import az.petek.dashboard.domain.FieldProblem
import az.petek.dashboard.domain.FindingBundleView
import az.petek.dashboard.domain.FindingView
import az.petek.dashboard.domain.PanelBackend
import az.petek.dashboard.domain.PanelBudget
import az.petek.dashboard.domain.PanelException
import az.petek.dashboard.domain.PanelInstructions
import az.petek.dashboard.domain.PanelNotFoundException
import az.petek.dashboard.domain.PanelRequestException
import az.petek.dashboard.domain.RunRequest
import az.petek.dashboard.domain.TeardownView
import az.petek.dashboard.infrastructure.PanelJson
import az.petek.evidence.domain.RunResult
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val logger = KotlinLogging.logger {}

/**
 * The tools the MCP server offers (R10): the panel's use cases, one tool each, with the same JSON the panel's own API
 * uses ([PanelJson]) as the text content of every result. Tools that change something ([Tool.writes]) are refused
 * unless [McpSettings.allowWrites]; the target policy of the backend applies as everywhere else. A failed tool is an
 * MCP result with `isError` and the panel's Azerbaijani message, never a protocol error, so the host AI can read it.
 */
internal class McpTools(
    private val backend: PanelBackend,
    private val settings: McpSettings,
) {
    private class Tool(
        val name: String,
        val description: String,
        val writes: Boolean = false,
        val schema: SchemaBuilder.() -> Unit = {},
        val run: suspend (JsonObject) -> JsonElement,
    )

    private val tools: List<Tool> = listOf(listTargets(), capacity()) + test() + explorer() + scenarios() + runs()

    private val byName = tools.associateBy { it.name }

    /** The `tools/list` entries: name, description and JSON Schema of the arguments. */
    fun descriptors(): List<JsonElement> =
        tools.map { tool ->
            buildJsonObject {
                put("name", tool.name)
                val writes = if (tool.writes) " Changes state: needs a session that allows writes." else ""
                put("description", tool.description + writes)
                putJsonObject("inputSchema") {
                    put("type", "object")
                    val required = mutableListOf<String>()
                    putJsonObject("properties") { SchemaBuilder(this, required).apply(tool.schema) }
                    if (required.isNotEmpty()) putJsonArray("required") { required.forEach { add(it) } }
                }
            }
        }

    /** `tools/call`: the tool's JSON as text content, or an `isError` result with the failure's message. */
    suspend fun call(params: JsonObject): JsonElement {
        val name = params.stringArgument("name")!!
        val tool = byName[name] ?: throw JsonRpcException(JsonRpcError.INVALID_PARAMS, "unknown tool $name")
        val arguments = params.objectArgument("arguments") ?: JsonObject(emptyMap())
        return try {
            if (tool.writes) requireWrites(name)
            content(tool.run(arguments), isError = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: JsonRpcException) {
            throw e
        } catch (e: PanelRequestException) {
            content(error(e.message.orEmpty(), e.problems), isError = true)
        } catch (e: PanelException) {
            content(error(e.message.orEmpty()), isError = true)
        } catch (e: Exception) {
            logger.error(e) { "MCP tool $name failed" }
            content(error("Gözlənilməz xəta baş verdi; ətraflı məlumat loqdadır."), isError = true)
        }
    }

    // --- the tools ------------------------------------------------------------------------------------------------

    private fun listTargets() =
        Tool(
            name = "list_targets",
            description =
                "The site under test this Pətək instance is configured for, whether writes are allowed here, and where " +
                    "evidence is stored.",
        ) {
            buildJsonObject {
                put("target", settings.target)
                putJsonArray("profiles") {
                    settings.profiles.forEach { (name, url) ->
                        addJsonObject {
                            put("name", name)
                            put("url", url)
                        }
                    }
                }
                put("allowWrites", settings.allowWrites)
                put("evidenceDir", settings.evidenceDir.toAbsolutePath().toString())
            }
        }

    private fun capacity() =
        Tool(
            name = "get_capacity",
            description =
                "How many tester agents this machine can run at once for a wanted count; a run above its memory stops unless allowed.",
            schema = { integer("testers", "wanted tester count (default 30)") },
        ) { args -> PanelJson.capacity(backend.capacity(args.intArgument("testers") ?: DEFAULT_CAPACITY_TESTERS)) }

    /** "Test et" (Faza 25.3): the main path, exploring, drafting from what was found, approving and running in one go. */
    private fun test(): List<Tool> =
        listOf(
            Tool(
                name = "test_site",
                description =
                    "Test the site in one go, the main path: the explorer learns the site, the scenario is drafted only " +
                        "from what it found (its pages, forms, operations and ways in), approved and run with the tester " +
                        "agents; no scenario file is written by hand. Runs in the background; poll get_test, or set " +
                        "wait=true to return when the test has ended. Ask the owner before starting it: it signs up and " +
                        "writes on the site. allowWrites also lets the explorer submit each create form once.",
                writes = true,
                schema = {
                    string("target", "site URL (default: the configured target)")
                    string("instructions", "what to test, what matters, what to avoid (free text)")
                    integer("testers", "how many tester agents run the drafted scenario (default 6)")
                    strings("departments", "department names for a drafted company (default: the ones the explorer saw)")
                    integer("maxPages", "the explorer's page budget (default 10)")
                    integer("maxMinutes", "the explorer's time budget in minutes (default 5)")
                    boolean("allowWrites", "let the explorer submit each create form once (test targets only)")
                    boolean("wait", "return only when the test has ended")
                },
            ) { args ->
                val instructions = instructions(args, args.booleanArgument("allowWrites"))
                val started = backend.startTest(instructions)
                if (!args.booleanArgument("wait")) return@Tool PanelJson.testFlow(started)
                val ended =
                    withTimeoutOrNull(instructions.budget.maxMinutes.minutes + WAIT_GRACE + RUN_WAIT) {
                        while (backend.testFlow()?.stage?.isFinal != true) delay(RUN_POLL)
                        true
                    } ?: false
                testStatus(ended)
            },
            Tool(
                name = "get_test",
                description =
                    "The current (or last) test of test_site: stage (EXPLORING, DRAFTING, RUNNING, FINISHED, STOPPED), " +
                        "its exploration, scenario version and run, the run's result, a note for the owner, the report " +
                        "directory once written, and nextScenarioId: the next run's scenario, drafted from what the explorer " +
                        "found going on during the run and waiting for approval (null when it found nothing new).",
            ) { testStatus() },
            Tool(
                name = "cancel_test",
                description = "Stop the running test: its exploration keeps what it learned, its run is still torn down and reported.",
                writes = true,
            ) { buildJsonObject { put("cancelled", backend.cancelTest()) } },
        )

    private fun explorer(): List<Tool> =
        listOf(
            Tool(
                name = "explore_site",
                description =
                    "Start the explorer on the site: it walks the pages as a visitor, learns pages, forms and actions, " +
                        "records findings, lists what it could not decide (unknowns) and proposes test ideas and a " +
                        "scenario draft. Runs in the background; poll get_exploration, or set wait=true to return when it " +
                        "ends. allowWrites lets it submit each create form once and needs a session that allows writes.",
                schema = {
                    string("target", "site URL (default: the configured target)")
                    string("instructions", "what to test, what matters, what to avoid (free text)")
                    integer("testers", "how many tester agents the drafted campaign plans for (default 6)")
                    strings("departments", "department names for a drafted company (default: the ones the explorer saw)")
                    integer("maxPages", "page budget (default 10)")
                    integer("maxMinutes", "time budget in minutes (default 5)")
                    boolean("allowWrites", "let the explorer submit each create form once (test targets only)")
                    boolean("wait", "return only when the exploration has ended")
                },
            ) { args ->
                val writes = args.booleanArgument("allowWrites")
                if (writes) requireWrites("explore_site with allowWrites")
                val instructions = instructions(args, writes)
                val started = backend.startExploration(instructions)
                if (!args.booleanArgument("wait")) return@Tool PanelJson.exploration(started)
                val budget = instructions.budget.maxMinutes.minutes + WAIT_GRACE
                val ended =
                    withTimeoutOrNull(budget) {
                        backend.explorationUpdates.first { it.status != ExplorationStatus.RUNNING }
                    }
                PanelJson.exploration(ended ?: backend.exploration())
            },
            Tool(
                name = "get_exploration",
                description =
                    "The current (or last) exploration: status, pages visited, site model, findings, unknowns, ideas, " +
                        "draft YAML.",
            ) { PanelJson.exploration(backend.exploration()) },
            Tool(
                name = "cancel_exploration",
                description = "Stop the running exploration, keeping what it learned.",
                writes = true,
            ) { buildJsonObject { put("cancelled", backend.cancelExploration()) } },
            Tool(
                name = "list_unknowns",
                description =
                    "The questions the explorer could not answer from the site, with the answers given so far. Ask the " +
                        "owner, then answer_unknown.",
            ) {
                val view = backend.exploration() ?: throw PanelNotFoundException("Hələ kəşfiyyat olmayıb.")
                JsonArray(
                    view.unknowns.map {
                        buildJsonObject {
                            put("id", it.id)
                            put("question", it.question)
                            put("context", it.context)
                            put("answer", it.answer)
                        }
                    },
                )
            },
            Tool(
                name = "answer_unknown",
                description = "Answer one of the explorer's questions with what the owner said; the answer joins the instructions.",
                schema = {
                    string("unknownId", "id from list_unknowns", required = true)
                    string("answer", "the owner's answer (1–2000 characters)", required = true)
                },
            ) { args ->
                PanelJson.exploration(backend.answerUnknown(args.stringArgument("unknownId")!!, args.stringArgument("answer")!!))
            },
            Tool(
                name = "compare_explorations",
                description =
                    "What changed on the site since the previous exploration of the same target; null when there is " +
                        "nothing to compare.",
            ) { PanelJson.modelDiff(backend.compareWithPrevious()) },
        )

    private fun scenarios(): List<Tool> =
        listOf(
            Tool(
                name = "generate_scenario",
                description =
                    "Turn the current exploration's draft into a new DRAFT scenario version in the catalog (the owner " +
                        "approves it).",
            ) { PanelJson.scenario(backend.generateScenario()) },
            Tool(
                name = "list_scenarios",
                description =
                    "Every scenario version in the catalog: name, version, status (DRAFT, APPROVED, FROZEN, SUPERSEDED), " +
                        "source.",
            ) { PanelJson.scenarioVersions(backend.scenarios()) },
            Tool(
                name = "get_scenario",
                description = "A scenario version with its campaign YAML.",
                schema = { string("id", "scenario version id", required = true) },
            ) { args ->
                val scenario = backend.scenario(args.stringArgument("id")!!)
                PanelJson.scenario(scenario ?: throw PanelNotFoundException("Ssenari tapılmadı."))
            },
            Tool(
                name = "diff_scenarios",
                description = "The unified diff between two scenario versions.",
                schema = {
                    string("fromId", "older version id", required = true)
                    string("toId", "newer version id", required = true)
                },
            ) { args -> PanelJson.diff(backend.diff(args.stringArgument("fromId")!!, args.stringArgument("toId")!!)) },
            Tool(
                name = "get_run_plan",
                description = "The plan a run of the scenario would follow: steps, actors, agents, emits and waits, assertions.",
                schema = { string("scenarioId", "scenario version id", required = true) },
            ) { args ->
                val plan = backend.runPlan(args.stringArgument("scenarioId")!!)
                PanelJson.plan(plan ?: throw PanelNotFoundException("Bu ssenarinin planı yoxdur."))
            },
            Tool(
                name = "approve_scenario",
                description = "DRAFT → APPROVED (supersedes the name's previous approved version). Only after the owner agreed.",
                writes = true,
                schema = { string("id", "scenario version id", required = true) },
            ) { args -> PanelJson.scenarioVersion(backend.approve(args.stringArgument("id")!!)) },
            Tool(
                name = "freeze_scenario",
                description = "APPROVED → FROZEN; a frozen version never changes again.",
                writes = true,
                schema = { string("id", "scenario version id", required = true) },
            ) { args -> PanelJson.scenarioVersion(backend.freeze(args.stringArgument("id")!!)) },
        )

    private fun runs(): List<Tool> =
        listOf(
            Tool(
                name = "run_campaign",
                description =
                    "Run an approved scenario with its tester agents against the configured target (one run at a time). " +
                        "Runs in the background; poll get_run_status, or set wait=true to return the run's summary when it ends. " +
                        "The answer's warnings name what the run's make-up leaves undone (steps nobody can run, receivers or " +
                        "racers a wave leaves alone); tell the owner.",
                writes = true,
                schema = {
                    string("scenarioId", "an APPROVED or FROZEN scenario version id", required = true)
                    integer("testers", "override the scenario's tester count")
                    string("release", "the site's release this run tests, e.g. v1.4.2 (compare_runs compares releases)")
                    boolean("wait", "return only when the run has ended")
                },
            ) { args ->
                val request =
                    RunRequest(
                        scenarioId = args.stringArgument("scenarioId"),
                        testers = args.intArgument("testers"),
                        release = args.stringArgument("release", required = false),
                    )
                request.problems().takeIf { it.isNotEmpty() }?.let { throw PanelRequestException(it) }
                val started = backend.startRun(request)
                if (!args.booleanArgument("wait")) return@Tool PanelJson.runStarted(started)
                waitForRun(started.runId)
            },
            Tool(
                name = "cancel_run",
                description = "Cancel the running run; its teardown and report still happen.",
                writes = true,
            ) { buildJsonObject { put("cancelled", backend.cancelRun()) } },
            Tool(
                name = "list_runs",
                description = "Past and current runs, newest first: result, counts, findings, tokens, report availability.",
            ) { PanelJson.runs(backend.runs()) },
            Tool(
                name = "get_run_status",
                description = "One run's summary and, when written, the absolute path of its report directory.",
                schema = { string("runId", "run id", required = true) },
            ) { args -> runStatus(RunId(args.stringArgument("runId")!!)) },
            Tool(
                name = "get_findings",
                description =
                    "The judged findings of a run: class (BACKEND, DELIVERY_UI, SITE_CHECK, INVESTIGATE, FLAKY, AGENT_FAILURE, " +
                        "INCONCLUSIVE: the evidence could not decide it), step, " +
                        "agent, the three sources A (what the sender did), B (what receivers saw), C (what the target's API " +
                        "says), and the evidence artifact ids for get_evidence. A root-cause investigation starts here.",
                schema = { string("runId", "run id", required = true) },
            ) { args -> findings(backend.findings(RunId(args.stringArgument("runId")!!))) },
            Tool(
                name = "get_finding_bundle",
                description =
                    "Everything about a run's findings for a root-cause search in this repository: each finding (class, " +
                        "sources A/B/C, evidence tier), its step (action, status, detail, time, correlation id) and its " +
                        "evidence (type, absolute path, and the text of HTTP exchanges, oracle answers, mails and logs).",
                schema = {
                    string("runId", "run id", required = true)
                    string("findingId", "one finding's id; all findings when left out")
                },
            ) { args ->
                bundles(backend.findingBundles(RunId(args.stringArgument("runId")!!), args.stringArgument("findingId")))
            },
            Tool(
                name = "get_evidence",
                description =
                    "An evidence artifact (screenshot, capture) by id: its type and absolute path, for reading with your " +
                        "own file tools.",
                schema = { string("artifactId", "artifact id from a finding, a triage verdict or an exploration page", required = true) },
            ) { args ->
                val id = ArtifactId(args.stringArgument("artifactId")!!)
                val record =
                    backend.explorationArtifact(id) ?: throw PanelNotFoundException("Sübut tapılmadı və ya göstərilməyib.")
                buildJsonObject {
                    put("artifactId", record.artifactId.value)
                    put("runId", record.runId.value)
                    put("stepId", record.stepId.value)
                    put("type", record.type.name)
                    put(
                        "path",
                        settings.evidenceDir
                            .toAbsolutePath()
                            .resolve(record.relativePath)
                            .toString(),
                    )
                    put("sha256", record.sha256)
                    put("sizeBytes", record.sizeBytes)
                }
            },
            Tool(
                name = "get_triage",
                description =
                    "The stored triage of a run (system bug / model gap / scenario bug per surprise); null when not " +
                        "triaged.",
                schema = { string("runId", "run id", required = true) },
            ) { args -> PanelJson.triage(backend.triage(RunId(args.stringArgument("runId")!!))) },
            Tool(
                name = "run_triage",
                description = "Triage a finished run's surprises (one AI question per surprise; may take a while).",
                schema = { string("runId", "run id", required = true) },
            ) { args -> PanelJson.triage(backend.runTriage(RunId(args.stringArgument("runId")!!))) },
            Tool(
                name = "compare_runs",
                description =
                    "A finished run against an earlier run of its scenario (another release of the site): the steps the site " +
                        "broke, fixed and still fails, what it made slower, and which pages look different on which screen " +
                        "(where the scenario took page looks). baseline: 'previous' (default), a run id, or a release named when " +
                        "the run started.",
                schema = {
                    string("runId", "run id", required = true)
                    string("baseline", "'previous', a run id, or a release name")
                    string(
                        "visual",
                        "'report' (default): a page that looks different is shown, not counted as worse; 'fail': it makes the " +
                            "comparison worse",
                    )
                },
            ) { args ->
                PanelJson.comparison(
                    backend.compare(
                        RunId(args.stringArgument("runId")!!),
                        args.stringArgument("baseline", required = false),
                        args.stringArgument("visual", required = false),
                    ),
                )
            },
            Tool(
                name = "get_stability",
                description = "How the steps of a --repeat group behaved across its runs (flaky steps).",
                schema = { string("repeatGroup", "repeat group id", required = true) },
            ) { args -> PanelJson.stability(backend.stability(args.stringArgument("repeatGroup")!!)) },
            Tool(
                name = "teardown",
                description =
                    "Delete the test data a finished run created on the target (its test companies, through the " +
                        "target's test API).",
                writes = true,
                schema = { string("runId", "run id", required = true) },
            ) { args -> teardown(backend.teardown(RunId(args.stringArgument("runId")!!))) },
        )

    // --- helpers --------------------------------------------------------------------------------------------------

    private fun requireWrites(what: String) {
        if (!settings.allowWrites) {
            throw PanelRequestException(
                listOf(
                    FieldProblem(
                        "allowWrites",
                        "$what changes state, and this MCP session is read-only; start `petek mcp --allow-writes` to permit it.",
                    ),
                ),
            )
        }
    }

    /** The instruction form of a tool call: no team of its own, so the draft takes the roles and ways in the explorer saw. */
    private fun instructions(
        args: JsonObject,
        writes: Boolean,
    ): PanelInstructions =
        PanelInstructions(
            target = args.stringArgument("target", required = false) ?: settings.target,
            instructions = args.stringArgument("instructions", required = false).orEmpty(),
            testers = args.intArgument("testers") ?: DEFAULT_TESTERS,
            departments = args.stringsArgument("departments").orEmpty(),
            budget =
                PanelBudget(
                    maxMinutes = args.intArgument("maxMinutes") ?: DEFAULT_MINUTES,
                    maxStepsPerAgent = DEFAULT_STEPS,
                    maxPages = args.intArgument("maxPages") ?: DEFAULT_PAGES,
                ),
            allowWrites = writes,
            testersChosen = args.intArgument("testers") != null,
        )

    /** The current test with the run's report directory once written; [ended] says whether a wait saw it end. */
    private suspend fun testStatus(ended: Boolean? = null): JsonElement {
        val view = backend.testFlow() ?: throw PanelNotFoundException("Hələ test olmayıb: test_site ilə başladın.")
        val flow = PanelJson.testFlow(view) as JsonObject
        val report =
            view.runId
                ?.let { backend.reportDirectory(it) }
                ?.toAbsolutePath()
                ?.toString()
        return JsonObject(
            flow +
                mapOf(
                    "reportDirectory" to (report?.let(::JsonPrimitive) ?: JsonNull),
                    "waitedToEnd" to (ended?.let(::JsonPrimitive) ?: JsonNull),
                ),
        )
    }

    /** Polls only the run's result (one row), not the history with every run's counts; the summary is read once at the end. */
    private suspend fun waitForRun(runId: RunId): JsonElement {
        val ended =
            withTimeoutOrNull(RUN_WAIT) {
                while (backend.runResult(runId).let { it == null || it == RunResult.RUNNING }) {
                    delay(RUN_POLL)
                }
                true
            } ?: false
        return runStatus(runId, ended)
    }

    private suspend fun runStatus(
        runId: RunId,
        ended: Boolean? = null,
    ): JsonElement {
        val run = backend.runSummary(runId) ?: throw PanelNotFoundException("Run tapılmadı.")
        val summary = (PanelJson.runs(listOf(run)) as JsonArray).single() as JsonObject
        val report = backend.reportDirectory(runId)?.toAbsolutePath()?.toString()
        return JsonObject(
            summary +
                mapOf(
                    "reportDirectory" to (report?.let(::JsonPrimitive) ?: JsonNull),
                    "waitedToEnd" to (ended?.let(::JsonPrimitive) ?: JsonNull),
                ),
        )
    }

    private fun bundles(views: List<FindingBundleView>): JsonElement =
        JsonArray(
            views.map { bundle ->
                buildJsonObject {
                    put("finding", findings(listOf(bundle.finding)).jsonArray.single())
                    put("target", bundle.target)
                    putJsonObject("step") {
                        put("action", bundle.stepAction)
                        put("status", bundle.stepStatus)
                        put("detail", bundle.stepDetail)
                        put("startedAt", bundle.stepStartedAt?.toString())
                        bundle.stepDurationMs?.let { put("durationMs", it) }
                        put("correlationId", bundle.correlationId)
                    }
                    putJsonArray("serverLog") { bundle.serverLog.forEach { add(it) } }
                    putJsonArray("evidence") {
                        bundle.evidence.forEach { evidence ->
                            addJsonObject {
                                put("artifactId", evidence.artifactId)
                                put("type", evidence.type)
                                put("path", evidence.path)
                                put("text", evidence.text)
                            }
                        }
                    }
                }
            },
        )

    private fun findings(views: List<FindingView>): JsonElement =
        JsonArray(
            views.map {
                buildJsonObject {
                    put("findingId", it.findingId.value)
                    put("class", it.findingClass.name)
                    put("step", it.scenarioStep)
                    put("agentId", it.agentId?.value)
                    put("a", it.a)
                    put("b", it.b)
                    put("c", it.c)
                    put("note", it.note)
                    put("evidenceTier", it.evidenceTier.name)
                    putJsonArray("artifactIds") { it.artifactIds.forEach { id -> add(id.value) } }
                }
            },
        )

    private fun teardown(view: TeardownView): JsonElement =
        buildJsonObject {
            put("runId", view.runId.value)
            putJsonArray("removed") { view.removed.forEach { add(it) } }
            putJsonArray("failures") { view.failures.forEach { add(it) } }
        }

    private fun error(
        message: String,
        problems: List<FieldProblem> = emptyList(),
    ): JsonElement =
        buildJsonObject {
            put("error", message)
            putJsonArray("problems") {
                problems.forEach { problem ->
                    addJsonObject {
                        put("field", problem.field)
                        put("message", problem.message)
                    }
                }
            }
        }

    private fun content(
        payload: JsonElement,
        isError: Boolean,
    ): JsonElement =
        buildJsonObject {
            putJsonArray("content") {
                addJsonObject {
                    put("type", "text")
                    put("text", PanelJson.encode(payload))
                }
            }
            put("structuredContent", payload as? JsonObject ?: buildJsonObject { put("items", payload) })
            put("isError", isError)
        }

    /** JSON Schema properties of a tool's arguments; [required] collects the names marked so. */
    private class SchemaBuilder(
        private val properties: JsonObjectBuilder,
        private val required: MutableList<String>,
    ) {
        fun string(
            name: String,
            description: String,
            required: Boolean = false,
        ) = property(name, "string", description, required)

        fun integer(
            name: String,
            description: String,
        ) = property(name, "integer", description, false)

        fun boolean(
            name: String,
            description: String,
        ) = property(name, "boolean", description, false)

        fun strings(
            name: String,
            description: String,
        ) {
            properties.putJsonObject(name) {
                put("type", "array")
                put("description", description)
                putJsonObject("items") { put("type", "string") }
            }
        }

        private fun property(
            name: String,
            type: String,
            description: String,
            isRequired: Boolean,
        ) {
            properties.putJsonObject(name) {
                put("type", type)
                put("description", description)
            }
            if (isRequired) required += name
        }
    }

    private companion object {
        const val DEFAULT_TESTERS = 6
        const val DEFAULT_CAPACITY_TESTERS = 30
        const val DEFAULT_MINUTES = 5
        const val DEFAULT_STEPS = 20
        const val DEFAULT_PAGES = 10
        val WAIT_GRACE: Duration = 1.minutes
        val RUN_WAIT: Duration = 60.minutes
        val RUN_POLL: Duration = 1.seconds
    }
}
