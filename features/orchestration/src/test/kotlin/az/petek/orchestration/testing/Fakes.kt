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

package az.petek.orchestration.testing

import az.petek.agent.application.TesterAgent
import az.petek.agent.application.TesterAgentFactory
import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.SharedRunState
import az.petek.agent.domain.StepContext
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserEngine
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.SessionOptions
import az.petek.browser.testing.FakeBrowserSession
import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.Placeholder
import az.petek.campaign.domain.StepAction
import az.petek.campaign.domain.TemplateContext
import az.petek.campaign.domain.TemplateException
import az.petek.campaign.domain.TemplateRenderer
import az.petek.core.ids.AgentId
import az.petek.core.ids.RunId
import az.petek.core.ids.RunTag
import az.petek.core.model.RegistrationMode
import az.petek.core.model.Role
import az.petek.core.security.Secret
import az.petek.core.time.HarnessClock
import az.petek.core.time.HarnessTimestamp
import az.petek.evidence.domain.AssertionRecord
import az.petek.evidence.domain.EvidenceRecorder
import az.petek.evidence.domain.EvidenceSource
import az.petek.evidence.domain.Verdict
import az.petek.identity.domain.Identity
import az.petek.identity.domain.IdentityPlan
import az.petek.identity.domain.IdentityRegistryGenerator
import az.petek.identity.domain.IdentitySpec
import az.petek.oracle.domain.JsonFieldSelector
import az.petek.oracle.testing.FakeTargetOracle
import az.petek.orchestration.application.RestoringBrowserSession
import az.petek.orchestration.application.RunFinalizer
import az.petek.orchestration.domain.AgentStatus
import az.petek.orchestration.domain.MonitorView
import az.petek.orchestration.domain.PublishedEvent
import az.petek.orchestration.domain.RunPlan
import az.petek.orchestration.domain.RunSummary
import az.petek.orchestration.domain.TaskState
import az.petek.orchestration.domain.TaskUpdate
import az.petek.verification.application.VerifyStepUseCase
import az.petek.verification.domain.ActorResult
import az.petek.verification.domain.AssertionInput
import az.petek.verification.domain.AssertionResult
import az.petek.verification.domain.DefaultAssertionEvaluator
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration

/** Harness clock that follows the test scheduler's virtual time, so durations measured by the runner are real. */
@OptIn(ExperimentalCoroutinesApi::class)
class VirtualClock(
    private val scheduler: TestCoroutineScheduler,
    private val origin: Instant = Instant.parse("2026-01-01T10:00:00Z"),
) : HarnessClock {
    override fun now(): HarnessTimestamp {
        val millis = scheduler.currentTime
        return HarnessTimestamp(origin.plusMillis(millis), millis * 1_000_000)
    }
}

/** a01 = admin; managers one per department; employees round-robin; non-admins alternate invite/company code. */
class SimpleIdentityGenerator : IdentityRegistryGenerator {
    val specs = CopyOnWriteArrayList<IdentitySpec>()

    override fun generate(
        spec: IdentitySpec,
        runTag: RunTag,
    ): IdentityPlan {
        specs += spec
        val identities = mutableListOf<Identity>()

        fun add(
            role: Role,
            department: String?,
        ) {
            val n = identities.size + 1
            val registration =
                when {
                    role == Role.ADMIN -> RegistrationMode.OWNER
                    n % 2 == 0 -> RegistrationMode.INVITE
                    else -> RegistrationMode.COMPANY_CODE
                }
            identities +=
                Identity(
                    agentId = AgentId.of(n),
                    displayName = "Tester $n",
                    email = "t$n.$runTag@${spec.mailDomain}",
                    password = Secret("secret-$n"),
                    phone = "+99450" + n.toString().padStart(7, '0'),
                    role = role,
                    department = department,
                    registration = registration,
                )
        }
        repeat(spec.admins) { add(Role.ADMIN, null) }
        repeat(spec.managers) { add(Role.MANAGER, spec.departments[it % spec.departments.size]) }
        repeat(spec.employees) { add(Role.EMPLOYEE, spec.departments[it % spec.departments.size]) }
        return IdentityPlan(runTag, identities)
    }
}

/** `{last_id}`, `{self.x}`, `{event.x.id}`, `{date.x}`; anything unresolvable throws like the real renderer. */
class SimpleTemplateRenderer : TemplateRenderer {
    private val placeholder = Regex("\\{([a-z_][a-z0-9_.]*)}")

    override fun render(
        template: String,
        context: TemplateContext,
    ): String =
        placeholder.replace(template) { match ->
            val name = match.groupValues[1]
            resolve(name, context) ?: throw TemplateException(
                "Cannot resolve placeholder {$name}",
                missingObject = name == "last_id" || name.startsWith("event."),
            )
        }

    override fun placeholders(template: String): Set<String> = placeholder.findAll(template).map { it.groupValues[1] }.toSet()

    private fun resolve(
        name: String,
        context: TemplateContext,
    ): String? =
        when {
            name == "last_id" -> context.lastId
            name == "pass" -> context.pass
            name.startsWith("date.") -> date(name, context)
            name.startsWith("self.") -> context.self[name.removePrefix("self.")]
            name.startsWith("event.") && name.endsWith(".id") -> context.eventIds[name.removePrefix("event.").removeSuffix(".id")]
            else -> null
        }

    private fun date(
        name: String,
        context: TemplateContext,
    ): String? = (Placeholder.parse(name) as? Placeholder.Date)?.let { context.today?.plusDays(it.offsetDays.toLong())?.toString() }
}

/** Dotted-path selector over JSON objects (enough for id sources in tests). */
class DottedFieldSelector : JsonFieldSelector {
    override fun select(
        root: JsonElement,
        path: String,
    ): JsonElement? = path.split('.').fold<String, JsonElement?>(root) { node, key -> (node as? JsonObject)?.get(key) }
}

/**
 * Evaluates assertions like the real use case in miniature and records them: visible_text looks at the fake session's
 * visible texts and measures latency from t0; latency_max reads that latency; oracle renders its path (so template
 * errors surface) and asks [oracleVerdict]; everything else passes. A race (`only_one_succeeds`) gets the real verdict,
 * which is pure code over the actors' results, so runner tests see the real race rules; its oracle condition is not
 * asked. With [realScreenChecks] visible_text and latency_max get the real verdicts too: the receiver's watch, the
 * write the event stands for and the range of the delay.
 */
class FakeVerify(
    private val recorder: EvidenceRecorder,
    private val clock: HarnessClock,
    private val renderer: TemplateRenderer,
) : VerifyStepUseCase {
    val actorCalls = CopyOnWriteArrayList<Pair<List<AssertionSpec>, AssertionInput>>()
    val groupCalls = CopyOnWriteArrayList<List<ActorResult>>()
    val groupInputs = CopyOnWriteArrayList<AssertionInput>()
    private val races = DefaultAssertionEvaluator(FakeTargetOracle(isAvailable = false), renderer, DottedFieldSelector(), clock)

    @Volatile
    var oracleVerdict: (String, AssertionInput) -> Verdict = { _, _ -> Verdict.PASSED }

    /** The verdict of a `db` check, by the check and its input. */
    @Volatile
    var dbVerdict: (AssertionSpec.Db, AssertionInput) -> Verdict = { _, _ -> Verdict.PASSED }

    /** Judge visible_text and latency_max with the real evaluator (see the class KDoc). */
    @Volatile
    var realScreenChecks: Boolean = false

    override suspend fun verifyActor(
        specs: List<AssertionSpec>,
        input: AssertionInput,
    ): List<AssertionRecord> {
        actorCalls += specs to input
        val screen = specs.filter { it is AssertionSpec.VisibleText || it is AssertionSpec.LatencyMax }
        val real = if (realScreenChecks) races.evaluate(screen, input).iterator() else null
        var latencyMs: Long? = null
        return specs.map { spec ->
            val record =
                when (spec) {
                    is AssertionSpec.VisibleText -> {
                        real?.let { recordOf(input, it.next()) } ?: run {
                            val page = (input.session as? RestoringBrowserSession)?.active ?: input.session
                            val seen = (page as? FakeBrowserSession)?.visibleTexts?.contains(spec.text) == true
                            latencyMs =
                                if (seen) {
                                    input.eventTime
                                        ?.t0
                                        ?.elapsedUntil(clock.now())
                                        ?.inWholeMilliseconds
                                } else {
                                    null
                                }
                            record(input, spec, EvidenceSource.RECEIVER, spec.text, if (seen) Verdict.PASSED else Verdict.FAILED, latencyMs)
                        }
                    }

                    is AssertionSpec.LatencyMax -> {
                        real?.let { recordOf(input, it.next()) } ?: run {
                            val ok = latencyMs?.let { it <= spec.max.inWholeMilliseconds } == true
                            record(
                                input,
                                spec,
                                EvidenceSource.HARNESS,
                                "${spec.max}",
                                if (ok) Verdict.PASSED else Verdict.FAILED,
                                latencyMs,
                            )
                        }
                    }

                    is AssertionSpec.Oracle -> {
                        try {
                            val path = renderer.render(spec.path, input.templates)
                            record(input, spec, EvidenceSource.ORACLE, path, oracleVerdict(path, input), null)
                        } catch (e: TemplateException) {
                            record(input, spec, EvidenceSource.ORACLE, spec.path, Verdict.FAILED, null, e.message)
                        }
                    }

                    is AssertionSpec.Db -> {
                        record(input, spec, EvidenceSource.ORACLE, spec.query, dbVerdict(spec, input), null)
                    }

                    else -> {
                        record(input, spec, EvidenceSource.RECEIVER, spec.type, Verdict.PASSED, null)
                    }
                }
            recorder.assertion(record)
            record
        }
    }

    override suspend fun verifyGroup(
        specs: List<AssertionSpec>,
        input: AssertionInput,
        results: List<ActorResult>,
    ): List<AssertionRecord> {
        groupCalls += results
        groupInputs += input
        return specs.filterIsInstance<AssertionSpec.OnlyOneSucceeds>().map { spec ->
            val judged = races.evaluateOnlyOneSucceeds(spec, results, input)
            record(input, spec, EvidenceSource.SENDER, judged.expected, judged.verdict, null, judged.note)
                .also { recorder.assertion(it) }
        }
    }

    private fun recordOf(
        input: AssertionInput,
        result: AssertionResult,
    ) = AssertionRecord(
        stepId = input.stepId,
        runId = input.runId,
        agentId = input.agentId,
        scenarioStep = input.scenarioStep,
        type = result.spec.type,
        source = result.source,
        expected = result.expected,
        observed = result.observed,
        verdict = result.verdict,
        latencyMs = result.latency?.inWholeMilliseconds,
        note = result.note,
        artifactIds = emptyList(),
        knownIssue = result.spec.knownIssue,
    )

    private fun record(
        input: AssertionInput,
        spec: AssertionSpec,
        source: EvidenceSource,
        expected: String,
        verdict: Verdict,
        latencyMs: Long?,
        note: String? = null,
    ) = AssertionRecord(
        stepId = input.stepId,
        runId = input.runId,
        agentId = input.agentId,
        scenarioStep = input.scenarioStep,
        type = spec.type,
        source = source,
        expected = expected,
        observed = verdict.name,
        verdict = verdict,
        latencyMs = latencyMs,
        note = note,
        artifactIds = emptyList(),
        knownIssue = spec.knownIssue,
    )
}

class FakeBrowserEngine(
    private val clock: HarnessClock,
) : BrowserEngine {
    val sessions = ConcurrentHashMap<String, FakeBrowserSession>()
    val opened = CopyOnWriteArrayList<SessionOptions>()
    val starts = AtomicInteger()
    val stops = AtomicInteger()

    @Volatile
    var failStart = false

    @Volatile
    var failOpenFor: Set<String> = emptySet()

    /** What opening a session listed in [failOpenFor] throws. */
    @Volatile
    var openError: (String) -> Exception = { label -> BrowserActionException("context for $label crashed") }

    @Volatile
    var configure: (FakeBrowserSession) -> Unit = {}

    /** What the factory hands out for each new session (e.g. one that loses its context); the fake itself by default. */
    @Volatile
    var wrap: (FakeBrowserSession) -> BrowserSession = { it }

    override suspend fun start(config: BrowserEngineConfig): BrowserSessionFactory {
        starts.incrementAndGet()
        if (failStart) throw BrowserActionException("chromium could not start")
        return BrowserSessionFactory { options ->
            if (options.label in failOpenFor) throw openError(options.label)
            opened += options
            val fake =
                FakeBrowserSession(options.label, clock).also {
                    configure(it)
                    sessions[options.label] = it
                }
            wrap(fake)
        }
    }

    override suspend fun stop() {
        stops.incrementAndGet()
    }

    fun session(agent: String): FakeBrowserSession = sessions.getValue(agent)
}

data class AgentCall(
    val agentId: AgentId,
    val scenarioStep: String,
    val action: StepAction,
    val context: StepContext,
)

/** Agents whose outcome comes from [script]; every call is recorded in [calls]. */
class ScriptedAgentFactory : TesterAgentFactory {
    val runtimes = ConcurrentHashMap<AgentId, AgentRuntime>()
    val calls = CopyOnWriteArrayList<AgentCall>()

    @Volatile
    var script: suspend (AgentCall, AgentRuntime) -> ActionOutcome = { _, _ -> ActionOutcome(ActionStatus.SUCCEEDED, "ok") }

    override fun create(runtime: AgentRuntime): TesterAgent {
        runtimes[runtime.identity.agentId] = runtime
        return object : TesterAgent {
            override val runtime: AgentRuntime = runtime

            override suspend fun perform(
                action: StepAction,
                step: StepContext,
            ): ActionOutcome {
                val call = AgentCall(runtime.identity.agentId, step.scenarioStep, action, step)
                calls += call
                return script(call, runtime)
            }
        }
    }

    fun callsFor(scenarioStep: String): List<AgentCall> = calls.filter { it.scenarioStep == scenarioStep }
}

class TestSharedRunState : SharedRunState {
    private val values = MutableStateFlow<Map<String, String>>(emptyMap())

    override fun get(key: String): String? = values.value[key]

    override fun put(
        key: String,
        value: String,
    ): Boolean = values.updateAndGet { if (key in it) it else it + (key to value) }[key] == value

    override suspend fun await(
        key: String,
        timeout: Duration,
    ): String? = withTimeoutOrNull(timeout) { values.first { key in it }[key] }
}

/**
 * Records every monitor call. [events] keeps the board's calls (run, steps, messages); [timeline] has every call in
 * order as one readable line, task updates as `task <step> <agent> <STATE>`.
 */
class RecordingMonitor : MonitorView {
    val events = CopyOnWriteArrayList<String>()
    val statuses = CopyOnWriteArrayList<AgentStatus>()
    val summaries = CopyOnWriteArrayList<RunSummary>()
    val plans = CopyOnWriteArrayList<RunPlan>()
    val tasks = CopyOnWriteArrayList<TaskUpdate>()
    val published = CopyOnWriteArrayList<PublishedEvent>()
    val received = CopyOnWriteArrayList<String>()
    val timeline = CopyOnWriteArrayList<String>()

    override fun runStarted(
        runId: RunId,
        agents: List<AgentStatus>,
    ) {
        events += "runStarted ${agents.size}"
        timeline += "runStarted ${agents.size}"
    }

    override fun agentUpdated(status: AgentStatus) {
        statuses += status
    }

    override fun stepStarted(scenarioStep: String) {
        events += "step $scenarioStep"
        timeline += "step $scenarioStep"
    }

    override fun message(text: String) {
        events += "message $text"
        timeline += "message $text"
    }

    override fun runFinished(summary: RunSummary) {
        summaries += summary
        events += "runFinished ${summary.outcome}"
        timeline += "runFinished ${summary.outcome}"
    }

    override fun planReady(plan: RunPlan) {
        plans += plan
        timeline += "plan " + plan.steps.joinToString(" ") { step -> "${step.id}=${step.resolvedAgents.joinToString(",")}" }
    }

    override fun taskUpdated(update: TaskUpdate) {
        tasks += update
        timeline += "task ${update.stepId} ${update.agentId} ${update.state}"
    }

    override fun eventPublished(event: PublishedEvent) {
        published += event
        timeline += "published ${event.name} by ${event.emitter}"
    }

    override fun eventReceived(
        eventName: String,
        agentId: AgentId,
        latencyMs: Long?,
        received: Boolean,
    ) {
        val line = "${if (received) "received" else "missed"} $eventName by $agentId"
        this.received += line
        timeline += line
    }

    /** The states one task went through, in order. */
    fun statesOf(
        stepId: String,
        agent: String,
    ): List<TaskState> = tasks.filter { it.stepId == stepId && it.agentId == AgentId(agent) }.map { it.state }
}

class CountingFinalizer(
    private val failure: Exception? = null,
) : RunFinalizer {
    val calls = CopyOnWriteArrayList<RunId>()

    override suspend fun finalize(runId: RunId): Path? {
        calls += runId
        failure?.let { throw it }
        return Path.of("evidence", runId.value, "report")
    }
}
