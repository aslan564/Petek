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

package az.petek.orchestration.domain

import az.petek.campaign.domain.ActorExpression
import az.petek.campaign.domain.StepPhase
import az.petek.core.ids.AgentId
import az.petek.core.ids.EventId
import az.petek.core.ids.RunId
import az.petek.core.time.HarnessTimestamp
import az.petek.identity.domain.Identity
import java.nio.file.Path
import kotlin.time.Duration

/**
 * An event published by an actor (`emits`). [publishedAt] is taken by the harness when the event is published, after
 * the emitter's whole action; [origin] says when the change it stands for reached the target, so a delivery latency is
 * measured from the write instead of from the publish (Faza 24.10, docs/adr/0006).
 */
data class PublishedEvent(
    val eventId: EventId,
    val name: String,
    val objectId: String?,
    val emitter: AgentId,
    val publishedAt: HarnessTimestamp,
    /** Monotonic publish order within the run. */
    val sequence: Long,
    val origin: EventOrigin? = null,
    /** The execution of the steps the emitter ran in (`{pass}`): 1 in the first pass, the wave's number, the swap's. */
    val pass: Int = 1,
) {
    /** t0 of a delivery latency: the write when the emitter's page showed it, else the publish. */
    val t0: HarnessTimestamp get() = origin?.write?.at ?: publishedAt
}

/**
 * How the change behind an event reached the target, as the emitter's own page saw it: its action began at
 * [actionStartedAt] (the write cannot be earlier), and [write] is the accepted request that made the change, null when
 * the page showed none (another origin's API, a WebSocket message, a session that could not be read).
 */
data class EventOrigin(
    val actionStartedAt: HarnessTimestamp,
    val write: EventWrite?,
)

/**
 * The accepted request behind an event: [request] as `POST /api/announcements -> 201`, answered at harness time [at].
 * [exact] is false when the step named no request (`emits.request`) and its action sent several: [at] is then the first
 * of them, and the real write may be a later one.
 */
data class EventWrite(
    val request: String,
    val at: HarnessTimestamp,
    val exact: Boolean,
)

/**
 * Coordination channel for `emits` / `wait_for` (in-process in the MVP; Redis/NATS later behind this port).
 * Events are retained for the whole run, so a waiter that arrives late still sees an event emitted earlier.
 */
interface EventBus {
    /**
     * Publishes an event now; [origin] is when its change reached the target, when the emitter's page showed it, and
     * [pass] the execution of the steps it was published in.
     */
    suspend fun publish(
        name: String,
        objectId: String?,
        emitter: AgentId,
        origin: EventOrigin? = null,
        pass: Int = 1,
    ): PublishedEvent

    /**
     * Makes [event], published on an earlier bus of the same run, available on this one as it was (same id, object and
     * times) with this bus's next sequence: a setup event goes on serving the waves after its own (Faza 24.11).
     */
    suspend fun carry(event: PublishedEvent): PublishedEvent

    /** Latest event named [name] with sequence > [afterSequence], waiting up to [timeout]; null on timeout. */
    suspend fun await(
        name: String,
        afterSequence: Long,
        timeout: Duration,
    ): PublishedEvent?

    fun latest(name: String): PublishedEvent?

    fun latestAny(): PublishedEvent?
}

/** Resolves an actor expression against the run's identities (pure, deterministic order by agent id). */
fun interface ActorResolver {
    fun resolve(
        expression: ActorExpression,
        identities: List<Identity>,
    ): List<Identity>
}

enum class AgentState { IDLE, WORKING, WAITING, BLOCKED, FAILED, DONE }

data class AgentStatus(
    val agentId: AgentId,
    val displayName: String,
    val role: String,
    val state: AgentState,
    val scenarioStep: String?,
    val lastAction: String?,
    val updatedAt: HarnessTimestamp,
)

/**
 * Port for the live console board (Mordant) or any other observer (the web panel). Must never block the run: every
 * call is made on the run's own coroutines, often from many agents at once, so an implementation only records and
 * returns. A view may ignore what it does not show; the orchestrator's task plan and the event timeline therefore
 * have default no-op bodies.
 */
interface MonitorView {
    fun runStarted(
        runId: RunId,
        agents: List<AgentStatus>,
    )

    fun agentUpdated(status: AgentStatus)

    fun stepStarted(scenarioStep: String)

    fun message(text: String)

    fun runFinished(summary: RunSummary)

    /**
     * The orchestrator's task plan: every step with the agents who act in it. Sent once the identities and their
     * browser sessions are ready, and again whenever the resolution changes (an agent failed and is excluded from
     * later steps); steps already run keep the agents that ran them. Every step × agent pair starts as
     * [TaskState.PENDING] (reported through [taskUpdated]).
     */
    fun planReady(plan: RunPlan) = Unit

    /** One step × agent task changed its state; sent for every transition, in the order they happened per task. */
    fun taskUpdated(update: TaskUpdate) = Unit

    /** An actor's `emits` published [event]; its t0 is the write it stands for, or the publish when that was not seen. */
    fun eventPublished(event: PublishedEvent) = Unit

    /**
     * [agentId] was waiting for [eventName]: [received] with the measured delivery latency (t1 − t0) when a
     * `visible_text` measured it, or missed (not seen, not published in time).
     */
    fun eventReceived(
        eventName: String,
        agentId: AgentId,
        latencyMs: Long?,
        received: Boolean,
    ) = Unit
}

/** What a planned step makes its actors do. */
enum class PlannedActionKind { DO, RUN, NONE }

/**
 * One step of a [RunPlan] as a live view shows it. [actorsRaw] is the actor expression as written, [actionText] the
 * `do` instruction or the `run` function with its arguments (templates unrendered; campaign files never contain
 * secrets), [emits] and [waitFor] event names, and [resolvedAgents] the agents that act in it, by agent id.
 */
data class PlannedStep(
    val id: String,
    val phase: StepPhase,
    val actorsRaw: String,
    val actionKind: PlannedActionKind,
    val actionText: String,
    val emits: String?,
    val waitFor: String?,
    val parallel: Boolean,
    val assertionTypes: List<String>,
    val resolvedAgents: List<AgentId>,
)

/** The orchestrator's plan of one run: setup steps, then main steps, in execution order. */
data class RunPlan(
    val runId: RunId,
    val steps: List<PlannedStep>,
)

/**
 * State of one step × agent task. [WAITING_EVENT] waits for a `wait_for` event, [RUNNING] performs the action; the
 * others are final: [PASSED] (also an expected permission refusal), [FAILED], [BLOCKED] (no progress, cancelled by
 * the watchdog), [SKIPPED] (agent failed earlier, run aborted, step never reached) and [LOST_RACE] (the agent lost a
 * `parallel` race, which is the expected outcome for every agent but the winner).
 */
enum class TaskState {
    PENDING,
    WAITING_EVENT,
    RUNNING,
    PASSED,
    FAILED,
    BLOCKED,
    SKIPPED,
    LOST_RACE,
    ;

    /** Nothing follows a final state for the same task. */
    val isFinal: Boolean get() = this != PENDING && this != WAITING_EVENT && this != RUNNING
}

/** A task's new [state] at harness time [at]; [detail] says why, e.g. `wait_for ticket_created` or `lost_race: ...`. */
data class TaskUpdate(
    val stepId: String,
    val agentId: AgentId,
    val state: TaskState,
    val detail: String?,
    val at: HarnessTimestamp,
)

/** The paths of the site under test that are closed to testers; [isClosed] gets a raw path, with its query if any. */
fun interface ClosedPaths {
    fun isClosed(path: String): Boolean

    companion object {
        val NONE: ClosedPaths = ClosedPaths { false }
    }
}

data class RunOptions(
    val repeatGroup: String? = null,
    val repeatIndex: Int? = null,
    /** Keep the test company after the run (debugging). Teardown is the default. */
    val keepData: Boolean = false,
    /** Seconds without progress before an agent is marked `blocked` and moves on. */
    val inactivityTimeout: Duration = Duration.parse("120s"),
    /**
     * The person running the test allowed the account swap (Faza 18, `--swap-accounts`): once the main steps are done,
     * the testers that finished without failing hand their accounts on in a ring, and the main steps run once more,
     * each account in a fresh browser with a fresh agent that has not used it before, so the site is seen from new
     * eyes. An account is only ever in one browser at a time; the evidence records which tester holds which account.
     */
    val swapAccounts: Boolean = false,
    /**
     * The site's owner proved it is theirs, or it is local (ADR-0012): only then do testers go out through the owner's
     * proxies (`PETEK_PROXIES`, Faza 21). A visitor run on an unproved site runs from the machine's own IP, so no one
     * spreads load on a site that is not theirs over many addresses. Off unless the caller checked the proof.
     */
    val ownSite: Boolean = false,
    /**
     * The site is not the caller's, but it is there for anyone to test: the address of the page that shows it.
     * Stored with the run, so its report says why Pətək wrote there. Null: the caller's own site, or only read.
     */
    val openTesting: String? = null,
    /** Paths no tester may use on a site that is not the caller's: closed by its `robots.txt`, or not the part open for testing. */
    val closedPaths: ClosedPaths = ClosedPaths.NONE,
    /** The site's release this run tests, as the owner names it (`--release`); stored with the run for comparing releases. */
    val release: String? = null,
    /**
     * How many testers this machine is advised to carry at once (`petek capacity`), when the caller knows it. Recorded
     * as evidence at the run's start next to the run's own count (`capacity`), so a run over it is never silent; it
     * changes no verdict. Null: the runner asks its own settings (the app probes this machine), else nothing is recorded.
     */
    val capacityAdvice: Int? = null,
    /**
     * How many testers this machine's memory carries at once (`petek capacity`'s memory bound), when the caller knows it.
     * A run with more live at once stops before a browser opens unless [overCapacity] allows it (2026-12-07): too many
     * browsers run the machine out of memory and can take the site's server, when it runs on the same machine, down with
     * them. Only memory guards: too few cores make a run slow, not crash. Null: the runner asks its own settings, else
     * nothing is checked.
     */
    val memoryCapacity: Int? = null,
    /** The owner allows a run over [memoryCapacity] (`--over-capacity`, `PETEK_OVER_CAPACITY=true`). */
    val overCapacity: Boolean = false,
    /** Directory of the campaign file. Local `before_run` and `after_run` programs run there. */
    val campaignDirectory: Path? = null,
)

enum class RunOutcome { PASSED, FAILED, ABORTED }

/** A `known_issue` note ([id]) and the step whose check carries it. */
data class NotedIssue(
    val id: String,
    val scenarioStep: String,
)

/**
 * Why a run ended as [RunOutcome.ABORTED]. With [machineLimit] this machine could not carry it (its memory): that says
 * nothing about the site or the scenario, so `petek` exits with a code of its own for it.
 */
data class RunAbort(
    val reason: String,
    val machineLimit: Boolean = false,
)

data class RunSummary(
    val runId: RunId,
    val outcome: RunOutcome,
    val stepsPassed: Int,
    val stepsFailed: Int,
    val assertionsFailed: Int,
    val failedAgents: Int,
    val reportDirectory: String?,
    val durationMs: Long,
    /** Checks whose evidence could not decide them (Faza 24.12); a run with any is not PASSED. */
    val assertionsInconclusive: Int = 0,
    /** Checks that failed only on what their `known_issue` note says; they do not fail the run. */
    val knownIssues: List<NotedIssue> = emptyList(),
    /** Checks with a `known_issue` note that pass now: the note should leave the scenario. */
    val fixedKnownIssues: List<NotedIssue> = emptyList(),
    /** Why the run was aborted; null for a run that ended on its own. */
    val abort: RunAbort? = null,
) {
    /** Not PASSED only because checks could not be decided: no step and no check failed ([assertionsInconclusive] > 0). */
    val undecidedOnly: Boolean
        get() = outcome == RunOutcome.FAILED && stepsFailed == 0 && assertionsFailed == 0 && assertionsInconclusive > 0
}
