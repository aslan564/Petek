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

package az.petek.agent.application

import az.petek.agent.application.runs.ShownList
import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.AgentAction
import az.petek.agent.domain.AgentDecision
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.AgentVariableKeys
import az.petek.agent.domain.ContactPolicy
import az.petek.agent.domain.DecisionParse
import az.petek.agent.domain.DecisionProtocol
import az.petek.agent.domain.EvidenceLevel
import az.petek.agent.domain.FailedRequests
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.LoopDetector
import az.petek.agent.domain.ProblemKind
import az.petek.agent.domain.ScreenshotPolicy
import az.petek.agent.domain.StepContext
import az.petek.agent.domain.UploadFiles
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.FrameView
import az.petek.browser.domain.PageHealth
import az.petek.browser.domain.PageSnapshot
import az.petek.browser.domain.awaitDrawn
import az.petek.browser.domain.isBotCheck
import az.petek.browser.domain.mutationsSeen
import az.petek.browser.domain.saysLoading
import az.petek.browser.domain.staysOnBotCheck
import az.petek.core.error.PetekException
import az.petek.core.ids.IdGenerator
import az.petek.core.ids.StepId
import az.petek.core.security.ProductionHosts
import az.petek.core.time.HarnessClock
import az.petek.core.time.HarnessTimestamp
import az.petek.evidence.domain.ArtifactStore
import az.petek.evidence.domain.EvidenceRecorder
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepStatus
import az.petek.llm.domain.LlmClient
import az.petek.llm.domain.LlmException
import az.petek.llm.domain.LlmMessage
import az.petek.llm.domain.LlmRequest
import az.petek.llm.domain.LlmRole
import az.petek.mail.application.AwaitVerificationUseCase
import az.petek.mail.domain.MailPurpose
import az.petek.mail.domain.MailTimeoutException
import az.petek.mail.domain.MailboxException
import az.petek.oracle.domain.OracleException
import az.petek.oracle.domain.TargetOracle
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI
import java.net.URISyntaxException
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private val logger = KotlinLogging.logger {}

/**
 * The `do` loop: snapshot -> LLM decision -> whitelist action -> evidence, until the model calls `done` /
 * `report_problem`, or a guard stops it. Guards, all decided by code (AGENTS.md rules 2 and 3):
 * - [StepContext.maxSteps] LLM decisions -> `step_limit`; the whole execution runs within [StepContext.timeout] -> `timeout`;
 * - the same action chosen repeatedly on a page that does not change (per [LoopDetector]) -> `loop_detected`, the
 *   repeat is not executed;
 * - a ref that is not on the page, a placeholder that does not resolve, an absolute URL on another host or a typed
 *   e-mail address or phone number that is not the test team's ([ContactPolicy]) is an invalid decision (fed back,
 *   nothing executed);
 * - a page that left the site under test (a link or redirect to a host that is neither the target's nor allowed) is
 *   brought back before the model sees it; one that keeps leaving -> `off_site` (Faza 24.9);
 * - a bot check of the site's guard is waited for and never shown to the model; one that stays -> `bot_check`;
 * - [MAX_INVALID_DECISIONS] invalid decisions in a row -> `invalid_decision`;
 * - [MAX_FAILED_ACTIONS] failed browser/mail actions in a row -> `browser_error`;
 * - no verification e-mail for `get_email_code` -> `mail_timeout`; a test inbox that stayed unreachable for the
 *   whole wait -> `ERROR mail_unavailable` (an environment problem, not a finding about the target);
 * - an LLM that cannot answer -> `ERROR llm_unavailable` at once (retries belong to the LLM decorators).
 *
 * `get_phone_code` reads the agent's newest phone code from the target's test API ([TargetOracle.latestOtp]), asking
 * up to [PHONE_CODE_ATTEMPTS] times because the site may publish it a moment after asking for it. A missing code or an
 * unavailable test API is an observation for the model ("phone code unavailable"), which may then report a problem.
 *
 * `report_problem(permission_denied)` ends the step as BLOCKED/`permission_denied`: for forbidden-action tests that
 * is the expected outcome, and the verdict is left to the assertions. The orchestrator treats any other problem the
 * agent reports in such a step (one whose assertions test the refusal) the same way, so the verdict never depends on
 * the kind the model chose.
 *
 * Evidence per turn: one DO [az.petek.evidence.domain.StepRecord] (readable action, the model's reason, harness
 * timings, the scenario step's correlation id), a screenshot after every executed action (with
 * [ScreenshotPolicy.STEP_END] only of the last turn and of those that did not pass), and the accessibility
 * tree on the first turn, the last turn and every turn that did not pass. JavaScript dialogs the page opened during
 * the turn (the browser accepts them) are added to the turn's observation ([dialogNote]), so the model sees them in
 * its history and the report in the step detail. The password never reaches the model or
 * the evidence: the model types `{self.password}`, and page text going back to it is redacted.
 *
 * Stateless between executions: one instance serves every agent concurrently.
 */
class DefaultAgentLoop(
    private val llm: LlmClient,
    private val protocol: DecisionProtocol,
    private val loopDetectorFactory: () -> LoopDetector,
    recorder: EvidenceRecorder,
    artifacts: ArtifactStore,
    private val verification: AwaitVerificationUseCase,
    /** Source of phone codes for `get_phone_code`; the target's test mode sends no SMS. */
    private val oracle: TargetOracle,
    private val prompts: PromptBuilder,
    private val resolver: PlaceholderResolver,
    clock: HarnessClock,
    ids: IdGenerator,
    /** Measures the gap between a tester's requests (`campaign.pacing.action_gap_ms`); tests pass their virtual time. */
    private val timeSource: TimeSource = TimeSource.Monotonic,
    /** The test files `upload_file` may attach (`PETEK_UPLOADS_DIR`); none by default. */
    private val uploads: UploadFiles = UploadFiles.NONE,
    /** Which turns leave a screenshot (`PETEK_SCREENSHOTS`, else the [level]'s). */
    private val screenshots: ScreenshotPolicy = ScreenshotPolicy.EVERY_ACTION,
    /** How much else a step keeps: accessibility trees and the prompts of failed decisions (`PETEK_EVIDENCE`). */
    private val level: EvidenceLevel = EvidenceLevel.STANDARD,
    /** True while the evidence disk is nearly full: every step then keeps only the [EvidenceLevel.MINIMAL] evidence. */
    private val nearlyFull: () -> Boolean = { false },
) : AgentLoop {
    private val warnedFull =
        java.util.concurrent.atomic
            .AtomicBoolean(false)

    /** The level and screenshot rule in force now: the configured ones, or the minimum on a nearly full disk. */
    private fun keeping(): Pair<EvidenceLevel, ScreenshotPolicy> {
        if (!nearlyFull()) return level to screenshots
        if (warnedFull.compareAndSet(false, true)) {
            logger.warn { "The evidence disk is nearly full: steps keep only the minimum evidence (PETEK_EVIDENCE=minimal) from now on." }
        }
        return EvidenceLevel.MINIMAL to ScreenshotPolicy.STEP_END
    }

    private val evidence = StepEvidence(recorder, artifacts, clock, ids)

    override suspend fun execute(
        runtime: AgentRuntime,
        instruction: String,
        step: StepContext,
    ): ActionOutcome {
        val execution = Execution(runtime, instruction, step)
        val outcome = withTimeoutOrNull(step.timeout) { execution.run() } ?: execution.interrupted()
        logger.info {
            "${runtime.identity.agentId}/${step.scenarioStep}: do finished ${outcome.status}" +
                (outcome.failureReason?.let { " (${it.key})" } ?: "") + " after ${outcome.stepsTaken} decisions" +
                (execution.pageChanges.takeIf { it > 0 }?.let { ", the page changed after $it of its actions" } ?: "")
        }
        return outcome
    }

    /** State of one `do` execution. Confined to the coroutine that runs it. */
    private inner class Execution(
        private val runtime: AgentRuntime,
        private val task: String,
        private val step: StepContext,
    ) {
        private val detector = loopDetectorFactory()
        private val contacts = ContactPolicy(runtime.identity, runtime.roster, runtime.testMail)
        private val history = mutableListOf<ActionHistoryEntry>()
        private val system: String by lazy { runtime.redact(prompts.system(runtime)) }
        private val label = "${runtime.identity.agentId}/${step.scenarioStep}"
        private var decisions = 0
        private var turns = 0
        private var invalidStreak = 0
        private var failedActionStreak = 0

        /** When this tester last did something that can send the site a request; the action gap counts from there. */
        private var lastSend: TimeMark? = null

        /** How long the last `429 Too Many Requests` was waited out; doubles while the site keeps answering 429. */
        private var rateLimitWait = Duration.ZERO

        /** Since when the site's answers have not been looked at for a 429 yet. */
        private var rateLimitSince: HarnessTimestamp? = null

        /** The outcome of the turn that ended the loop, set before that turn's evidence is written. */
        private var concluded: ActionOutcome? = null

        /** The page fingerprint written in the same step row as the status. A later mismatch is logged and the step continues. */
        private var announcedHash: String? = null
        private var announcedVersion: Int? = null

        /** After how many actions the page was no longer the one the decision was made on: the normal course of a step. */
        var pageChanges = 0
            private set

        /** The page the last action was decided on, until the next decision's page is compared with it. */
        private var actedOn: PageSnapshot? = null

        /** The page's unanswered calls before this decision's first action; null while it has none. */
        private var openBefore: Int? = null

        /** When this decision's first action on the page began; null while it has none. */
        private var actedAt: HarnessTimestamp? = null

        /** The page's own script errors the model was already told about in this step. */
        private val toldScriptErrors = mutableSetOf<String>()

        /** The site's requests that failed and that the model was already told about in this step. */
        private val toldRequests = mutableSetOf<String>()

        /** What this step met on its pages that fails nothing by itself: a page left blank by a request that failed. */
        private val metOnPages = linkedSetOf<String>()

        /** The blank pages already recorded in this step, by address. */
        private val toldBlank = mutableSetOf<String>()

        /** When the step's first turn started: what failed since then may be why a page stayed blank. */
        private var stepStartedAt: HarnessTimestamp? = null

        /** How many looks in a row must find the actions answered; 0 when there is nothing to wait for. */
        private var quietChecks = 0

        private var snapshotSeq = 0

        private fun announce(snapshot: PageSnapshot) {
            snapshotSeq += 1
            announcedHash = snapshot.fingerprint()
            announcedVersion = snapshotSeq
        }

        /** The last `find_element` text and the address it was asked on; another page forgets it. */
        private var sought: Pair<String, String>? = null

        /** The part of a long page's text `read_page` came to and the address it was asked on; an action on the page forgets it. */
        private var reading: Pair<Int, String>? = null

        private fun textPart(snapshot: PageSnapshot): Int = reading?.takeIf { it.second == snapshot.address }?.first ?: 1

        /** The last page of the site under test the agent was on: where a page that left the site is brought back to. */
        private var lastOnSite: String? = null
        private var returns = 0

        /** The prompt of the decision being made, until its turn is recorded. */
        private var pendingPrompt: String? = null

        /** The last decisions' prompts with the steps they led to, written when the step fails ([EvidenceLevel]). */
        private val promptWindow = ArrayDeque<Pair<StepId, String>>()

        /** When the current turn started: before its snapshot and its AI call, which its first record includes. */
        private lateinit var turnStartedAt: HarnessTimestamp

        suspend fun run(): ActionOutcome {
            while (decisions < step.maxSteps) {
                overBudget()?.let { return finishWithoutTurn("cost limit", it) }
                turnStartedAt = evidence.now()
                if (stepStartedAt == null) stepStartedAt = turnStartedAt
                val turn = nextTurn()
                awaitAnswers()
                noteWhatFailed(turn)
                conclude(turn, turnStartedAt)?.let { return it.copy(pageErrors = metOnPages.toList()) }
            }
            return finishWithoutTurn("step limit", failed(FailureReason.STEP_LIMIT, "Task not finished within ${step.maxSteps} decisions."))
        }

        /**
         * The step timeout fired. When the loop had already ended (the timeout hit while the last turn's evidence
         * was being captured), that ending stands: the model finished within its budget. Otherwise it is `timeout`.
         */
        suspend fun interrupted(): ActionOutcome =
            concluded ?: finishWithoutTurn(
                "timeout",
                failed(FailureReason.TIMEOUT, "Task not finished within ${step.timeout} ($decisions decisions made)."),
            )

        /**
         * The page as the model sees it. A single-page application answers `load` with an empty shell and draws the
         * page afterwards (seen on a real single-page application, 2026-09-26): an empty snapshot is retried every [PAGE_SETTLE_POLL] for at most
         * [PAGE_SETTLE_TIMEOUT], so the model's first decision and the step's first screenshot show the page, not the
         * shell. One that says "Loading…" is waited for the same way, until one turn waited in vain. A page that stays empty is shown as it is; the model then reports what it sees. A blank tab
         * (`about:blank`, where a tester's browser starts) never draws anything, so it is shown at once.
         */
        private suspend fun settledSnapshot(): PageSnapshot {
            var snapshot = runtime.session.snapshot()
            if (snapshot.url == BLANK_PAGE || (snapshot.hasContent && (alwaysLoading || !snapshot.saysLoading))) return snapshot
            withTimeoutOrNull(PAGE_SETTLE_TIMEOUT) {
                do {
                    delay(PAGE_SETTLE_POLL)
                    snapshot = runtime.session.snapshot()
                } while (!snapshot.hasContent || snapshot.saysLoading)
            }
            if (snapshot.saysLoading) alwaysLoading = true
            return snapshot
        }

        /** The page behind a bot check, once the check has passed by itself; null when it stays. The model never sees the check. */
        private suspend fun behindBotCheck(): PageSnapshot? {
            val snapshot = settledSnapshot()
            if (!snapshot.isBotCheck) return snapshot
            return if (runtime.session.staysOnBotCheck()) null else settledSnapshot()
        }

        private fun botCheckStop(): Turn {
            val message = "The page is a bot check that did not pass by itself; it is never answered, so nothing behind it was tested."
            return Turn("wait for the bot check", StepStatus.FAILED, message, outcome = failed(FailureReason.BOT_CHECK, message))
        }

        /** The page still said "Loading…" after a whole wait: it is part of the page, and no turn waits for it again. */
        private var alwaysLoading = false

        private val PageSnapshot.hasContent: Boolean get() =
            reachable.isNotEmpty() || visibleText.isNotBlank() ||
                frames.any { it.holdsSomething }

        /** Stops the agent when recorded model cost has reached the campaign cap. Null cost never stops a run. */
        private fun overBudget(): ActionOutcome? {
            val cap = step.maxCostUsd ?: return null
            val spent = step.spentUsd() ?: return null
            if (spent < cap) return null
            return failed(FailureReason.COST_LIMIT, "Recorded model cost $$spent reached the cap of $$cap.")
        }

        /**
         * What an action asked the site for is given at most [ANSWER_TIMEOUT] to be answered, before the step's evidence
         * is kept and before the model reads the page: a message that comes a moment after a click is then in the
         * screenshot and in the very next decision, not one decision later. An action that can send a request is also
         * given [ANSWER_POLL] times [ANSWER_CHECKS] - 1 to send it and the page as long to draw the answer; one that only
         * fills a field is waited for when it did send something. A call that was open before the action (a long poll)
         * is not its answer and is not waited for. A slower answer is left to the model, which sees a page that loads.
         */
        private suspend fun awaitAnswers() {
            val before = openBefore
            var needed = quietChecks
            openBefore = null
            quietChecks = 0
            if (before == null || needed == 0) return
            var quiet = 0
            withTimeoutOrNull(ANSWER_TIMEOUT) {
                while (true) {
                    if ((pendingCalls() ?: before) <= before) {
                        if (++quiet >= needed) break
                    } else {
                        quiet = 0
                        needed = ANSWER_CHECKS
                    }
                    delay(ANSWER_POLL)
                }
            }
        }

        /**
         * An uncaught error of the page's own code after an action is invisible on the page: a button that does nothing
         * looks like one that was not pressed. It joins the action's observation, so the step's evidence and the model's
         * next question both have it. The same error is told once a step; what it means for the task stays the model's
         * decision, since many pages throw errors nobody notices. So do the requests the site broke on or never answered
         * and an error the page itself was answered with, which a page often shows as nothing at all.
         */
        private suspend fun noteWhatFailed(turn: Turn) {
            val since = actedAt ?: return
            actedAt = null
            val health = healthSince(since) ?: return
            noteScriptErrors(turn, health.consoleErrors)
            val page = health.lastPage?.takeIf { it.failed }
            val requests =
                FailedRequests
                    .brokenOff(health.failedRequests)
                    .filter { request -> page == null || !request.startsWith("${page.method} ${page.address} -> ") }
            val news = (listOfNotNull(page?.describe()) + requests).filter(toldRequests::add)
            if (news.isNotEmpty()) turn.observation += " The site did not serve this as it should: ${news.joinToString(" | ")}."
        }

        private suspend fun healthSince(since: HarnessTimestamp): PageHealth? =
            try {
                runtime.session.health(since, Duration.INFINITE)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }

        private fun noteScriptErrors(
            turn: Turn,
            errors: List<String>,
        ) {
            val news =
                errors
                    .filter { it.startsWith(UNCAUGHT) }
                    .map {
                        it
                            .removePrefix(UNCAUGHT)
                            .lineSequence()
                            .first()
                            .trim()
                            .clip(MAX_SCRIPT_ERROR_CHARS)
                    }.filter { it.isNotEmpty() && toldScriptErrors.add(it) }
                    .take(MAX_SCRIPT_ERRORS)
            if (news.isEmpty()) return
            turn.observation +=
                " The page's own code failed after this: ${news.joinToString(" | ")}. Name this error in your summary; if the page " +
                "does not show what the action should have done, call report_problem."
        }

        /** The page's calls without an answer yet, or null when the browser cannot say. */
        private suspend fun pendingCalls(): Int? =
            try {
                runtime.session.networkObservation().pendingCalls
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }

        /**
         * When the last action kept the address and changed the visible page, the model reads that difference with the
         * action. [live] is the page of the next decision, so the page is read once a decision. The loop detector still
         * sees the page it already fingerprinted.
         */
        private fun noteChange(live: PageSnapshot) {
            val before = actedOn ?: return
            actedOn = null
            if (live.fingerprint() != before.fingerprint()) {
                pageChanges++
                logger.debug {
                    "snapshot mismatch announced=${before.fingerprint()} live=${live.fingerprint()} reaction=log-and-continue"
                }
            }
            val sentence = ObservationDiff.sentence(before.withOwnFrames(), live.withOwnFrames()) ?: return
            val last = history.removeLastOrNull() ?: return
            history += last.copy(observation = "${last.observation} ${runtime.redact(sentence)}")
        }

        /**
         * A page that shows nothing after [settledSnapshot]'s whole wait opened as far as the browser is concerned
         * ("OK: opened /settings"), so it is recorded on its own, once an address, with the requests that failed; the model
         * reads it with its last action. Only a request that failed makes it a problem of the page: one that is all
         * picture (a canvas) has no text and no element either.
         */
        private suspend fun noteBlank(snapshot: PageSnapshot) {
            if (snapshot.hasContent || snapshot.url == BLANK_PAGE || !toldBlank.add(snapshot.address)) return
            val health = healthSince(stepStartedAt ?: turnStartedAt)
            val failed =
                listOfNotNull(health?.lastPage?.takeIf { it.failed }?.describe()) +
                    FailedRequests.brokenOff(health?.failedRequests.orEmpty())
            val what = "the page ${ShownList.pathOf(snapshot.url)} is blank: no text and no element to use"
            val told = if (failed.isEmpty()) what else "$what; failed: ${failed.distinct().joinToString(" | ")}"
            if (failed.isNotEmpty()) metOnPages += told
            val record = evidence.record(runtime, step, StepKind.SYSTEM, BLANK_PAGE_ACTION, null, turnStartedAt, StepStatus.SKIPPED, told)
            evidence.capture(runtime, record, screenshot = true, accessibility = false)
            val last = history.removeLastOrNull() ?: return
            history += last.copy(observation = "${last.observation} But ${runtime.redact(told)}.")
        }

        private suspend fun nextTurn(): Turn {
            val snapshot =
                try {
                    behindBotCheck() ?: return botCheckStop()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    actedOn = null
                    return Turn("snapshot", StepStatus.ERROR, "ERROR: could not read the page: ${describe(e)}", actionFailed = true)
                }
            noteChange(snapshot)
            noteBlank(snapshot)
            offSite(snapshot.url)?.let { return it }
            val request = request(snapshot)
            val output =
                try {
                    llm.complete(request).output
                } catch (e: CancellationException) {
                    throw e
                } catch (e: LlmException.InvalidOutput) {
                    decisions++
                    return invalid("Your answer was not a JSON object matching the schema (${describe(e)}).", reason = null)
                } catch (e: Exception) {
                    return llmUnavailable(e)
                }
            decisions++
            return when (val parsed = protocol.parse(output)) {
                is DecisionParse.Invalid -> invalid(parsed.error, output.reason())
                is DecisionParse.Valid -> decide(parsed.decision, snapshot)
            }
        }

        private fun request(snapshot: PageSnapshot): LlmRequest {
            val turn =
                PromptBuilder.Turn(
                    task = task,
                    history = history.toList(),
                    snapshot = snapshot,
                    decisionNumber = decisions + 1,
                    maxDecisions = step.maxSteps,
                    placeholders = resolver.available(runtime),
                    sought = sought?.takeIf { it.second == snapshot.address }?.first,
                    textPart = textPart(snapshot),
                )
            val user = prompts.user(runtime, turn)
            pendingPrompt = "# System\n\n$system\n\n# User (decision ${decisions + 1})\n\n$user"
            return LlmRequest(
                system = system,
                messages = listOf(LlmMessage(LlmRole.USER, user)),
                responseSchema = protocol.responseSchema(),
                label = label,
            )
        }

        /**
         * A page that left the site under test (a link or a redirect to another host, or a page that could not be shown)
         * is brought back to the last page of the site before the model sees it, so the model never decides anything on
         * another site (AGENTS.md rule 8, Faza 24.9). The turn records the return and the model reads it in its history.
         * A page that leaves again at once, or more than [MAX_OFF_SITE_RETURNS] times, ends the task with `off_site`.
         */
        private suspend fun offSite(url: String): Turn? {
            val scheme = url.substringBefore(':', missingDelimiterValue = "").lowercase()
            val web = scheme == "http" || scheme == "https"
            val host = if (web) hostOf(url) else null
            when {
                web && host != null && (runtime.siteHosts.isEmpty() || host in runtime.siteHosts) -> {
                    lastOnSite = url
                    return null
                }

                // No scheme is a page of the site as the session names it; about:blank is where a session starts.
                !web && (scheme.isEmpty() || scheme == ABOUT || lastOnSite == null) -> {
                    return null
                }
            }
            val away = host ?: scheme
            val back = lastOnSite ?: "/"
            if (++returns > MAX_OFF_SITE_RETURNS) return offSiteStop(away, "left it $returns times")
            return try {
                runtime.session.navigate(back)
                val landed = hostOf(runtime.session.currentUrl())
                if (landed != null && runtime.siteHosts.isNotEmpty() && landed !in runtime.siteHosts) {
                    offSiteStop(away, "the site sends it on to $landed")
                } else {
                    Turn(
                        "return to the site",
                        StepStatus.PASSED,
                        "The page left the site under test for $away; it was brought back to $back. " +
                            "Only pages of the site under test can be used.",
                        actionFailed = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Turn(
                    "return to the site",
                    StepStatus.ERROR,
                    "ERROR: the page left the site under test for $away and could not be brought back: ${describe(e)}",
                    actionFailed = true,
                )
            }
        }

        private fun offSiteStop(
            away: String,
            why: String,
        ): Turn {
            val message =
                "The page left the site under test for $away and $why. If $away is the site's own sign-in or mail, " +
                    "add it to allowed_hosts of the target profile (PETEK_ALLOWED_HOSTS)."
            return Turn("return to the site", StepStatus.FAILED, message, outcome = failed(FailureReason.OFF_SITE, message))
        }

        private suspend fun decide(
            decision: AgentDecision,
            snapshot: PageSnapshot,
        ): Turn {
            val action = decision.action
            val described = action.describe(snapshot)
            val reason = decision.reason
            return when (action) {
                is AgentAction.Done -> {
                    done(action, described, reason)
                }

                is AgentAction.ReportProblem -> {
                    problem(action, described, reason)
                }

                is AgentAction.FillForm -> {
                    fillForm(action, snapshot, described, reason)
                }

                is AgentAction.Suspect -> {
                    suspect(action, described, reason)
                }

                is AgentAction.FindElement -> {
                    if (detector.register(action, snapshot.fingerprint())) {
                        loopDetected(described, reason)
                    } else {
                        findElement(action, snapshot, described, reason)
                    }
                }

                AgentAction.ReadPage -> {
                    // Another part is progress; the same part asked for again and again is a loop.
                    if (detector.register(action, "${snapshot.fingerprint()}|${textPart(snapshot)}")) {
                        loopDetected(described, reason)
                    } else {
                        readPage(snapshot, described, reason)
                    }
                }

                else -> {
                    when (val preparation = prepare(action, snapshot)) {
                        is Preparation.Rejected -> {
                            invalid(preparation.message, reason, described)
                        }

                        is Preparation.Ready -> {
                            // Waiting again on the same page is patience, not a loop.
                            if (action !is AgentAction.Pause && detector.register(action, snapshot.fingerprint())) {
                                loopDetected(described, reason)
                            } else {
                                perform(action, preparation.typedText, described, reason, snapshot)
                            }
                        }
                    }
                }
            }
        }

        /** What the desk found is an observation: the tester goes on, and what counts is what code confirmed. */
        private suspend fun suspect(
            action: AgentAction.Suspect,
            described: String,
            reason: String,
        ): Turn {
            val desk = step.desk ?: return invalid("This step takes no suspicions.", reason, described)
            // The page is opened anew by the check, so nothing seen before it is what an action changed.
            actedOn = null
            reading = null
            detector.reset()
            val observation =
                try {
                    desk.check(action.claim)
                } catch (e: BrowserActionException) {
                    return Turn(described, StepStatus.ERROR, "ERROR: ${describe(e)}", reason, validDecision = true, actionFailed = true)
                }
            return Turn(described, StepStatus.PASSED, observation, reason, validDecision = true, actionFailed = false)
        }

        /** The page as it was read for this decision is searched; the next turn's list holds what was found. */
        private suspend fun findElement(
            action: AgentAction.FindElement,
            snapshot: PageSnapshot,
            described: String,
            reason: String,
        ): Turn {
            announce(snapshot)
            var searched = snapshot
            if (snapshot.matching(action.text).isEmpty()) redrawn()?.let { searched = it }
            val found = searched.matching(action.text)
            sought = action.text to searched.address
            val (status, observation) =
                if (found.isEmpty()) {
                    StepStatus.FAILED to "No element's name contains ${quote(action.text)}."
                } else {
                    StepStatus.PASSED to found(found.size, searched.listed(action.text))
                }
            return Turn(described, status, observation, reason, validDecision = true, actionFailed = false)
        }

        /** The page once it has drawn itself: what is not there yet is no answer. Null when it always loads, or can not be read. */
        private suspend fun redrawn(): PageSnapshot? =
            try {
                if (alwaysLoading) {
                    null
                } else {
                    runtime.session.awaitDrawn()
                    runtime.session.snapshot()
                }
            } catch (e: BrowserActionException) {
                logger.debug { "$label: the page could not be read again: ${e.message}" }
                null
            }

        /** The next turn shows the next part of the page's text, after the last part the first one again. */
        private fun readPage(
            snapshot: PageSnapshot,
            described: String,
            reason: String,
        ): Turn {
            announce(snapshot)
            val parts = snapshot.textParts()
            val next = textPart(snapshot).coerceAtMost(parts) % parts + 1
            reading = next to snapshot.address
            val observation =
                if (parts == 1) {
                    "OK: the whole text of the page is shown already."
                } else {
                    "OK: part $next of $parts of the page's text is shown now."
                }
            return Turn(described, StepStatus.PASSED, observation, reason, validDecision = true, actionFailed = false)
        }

        private fun found(
            matching: Int,
            listed: Int,
        ): String =
            if (listed == matching) {
                "OK: $matching matching, shown in the Elements list now."
            } else {
                "OK: $matching matching, but only $listed of them fit into the Elements list; look for a more exact name."
            }

        private val PageSnapshot.address: String get() = url.substringBefore('#')

        /**
         * Checks what the protocol cannot know: the ref exists on this page, every placeholder resolves, and an
         * absolute URL stays on the site under test (the target policy of AGENTS.md rule 8 is checked once for the
         * target; an agent must not wander to another host, such as production, because a page or its task says so).
         */
        private suspend fun prepare(
            action: AgentAction,
            snapshot: PageSnapshot,
        ): Preparation {
            if (action is AgentAction.Navigate && !staysOnSite(action.url, runtime.siteHosts)) {
                return Preparation.Rejected(
                    "Only pages of the site under test can be opened. Use a path such as /tickets" +
                        (
                            runtime.siteHosts.sorted().takeIf { it.isNotEmpty() }?.let {
                                " or an absolute URL on ${it.joinToString(
                                    " or ",
                                )}"
                            }
                                ?: ""
                        ) +
                        ".",
                )
            }
            val ref =
                when (action) {
                    is AgentAction.Click -> action.ref
                    is AgentAction.Press -> action.ref
                    is AgentAction.Type -> action.ref
                    is AgentAction.Select -> action.ref
                    is AgentAction.UploadFile -> action.ref
                    else -> null
                }
            if (ref != null && snapshot.reachable.none { it.ref == ref }) {
                return Preparation.Rejected("Element [$ref] is not on the current page. Use a ref from the Elements list.")
            }
            if (ref != null) strangeFrame(ref, snapshot)?.let { return Preparation.Rejected(it) }
            step.desk?.refusal(action, snapshot)?.let { return Preparation.Rejected(it) }
            if (action is AgentAction.UploadFile) {
                // The resolved path travels as the action's "typed text"; only a file of the test files folder.
                return when (val found = uploads.find(action.file)) {
                    is UploadFiles.Lookup.Found -> Preparation.Ready(found.path.toString())
                    is UploadFiles.Lookup.Refused -> Preparation.Rejected("Cannot attach ${quote(action.file)}: ${found.reason}.")
                }
            }
            if (action is AgentAction.Press && !PressKeys.allowed(action.key)) {
                return Preparation.Rejected(PressKeys.REFUSAL)
            }
            if (action !is AgentAction.Type) return Preparation.Ready(null)
            contacts.refusal(action.text)?.let { return Preparation.Rejected(it) }
            return when (val resolution = resolver.resolve(action.text, runtime)) {
                is PlaceholderResolver.Resolution.Resolved -> Preparation.Ready(resolution.text)
                is PlaceholderResolver.Resolution.Unresolved -> Preparation.Rejected(resolution.message)
            }
        }

        /** Whether a tester may act in [frame]: the site's own, or of a host the owner allowed. */
        private fun isOurs(frame: FrameView): Boolean =
            runtime.siteHosts.isEmpty() ||
                ProductionHosts.hostOf(frame.address).let { host ->
                    host != null && runtime.siteHosts.any { ProductionHosts.hostOf("https://$it") == host }
                }

        /**
         * The page as a key for the loop detector: the address without its fragment and the whole page, not only what the
         * model was shown of it, so a change beyond the listed elements (a dialog, a new row) is progress too. The text of
         * another site's frame is left out: an advertisement there changes by itself and would hide that the tester is stuck.
         */
        private fun PageSnapshot.fingerprint(): String =
            url.substringBefore('#') + "|" +
                copy(frames = frames.map { if (isOurs(it)) it else it.copy(text = "") })
                    .render(maxElements = Int.MAX_VALUE, maxTextChars = Int.MAX_VALUE)
                    .hashCode()

        /** The page with the text of the frames a tester works in: what an action changed there is told as well. */
        private fun PageSnapshot.withOwnFrames(): PageSnapshot =
            copy(
                visibleText = (listOf(visibleText) + frames.filter(::isOurs).map { it.text }).filter { it.isNotEmpty() }.joinToString("\n"),
            )

        /**
         * Why nothing may be done with [ref] when it is inside a frame of another site (a payment, chat or sign-in service):
         * the page around it is the site's, but a click or a typed password would go to somebody nobody asked. Null when
         * it may; the text of such a frame is read all the same.
         */
        private fun strangeFrame(
            ref: Int,
            snapshot: PageSnapshot,
        ): String? {
            val frame = snapshot.frames.firstOrNull { view -> view.elements.any { it.ref == ref } } ?: return null
            if (isOurs(frame)) return null
            val whose =
                ProductionHosts.hostOf(frame.address)
                    ?: return "Element [$ref] is inside a frame that does not say whose it is, so nothing may be clicked or typed there. " +
                        "If the task needs it, call report_problem."
            return "Element [$ref] is inside a frame of another site ($whose), where nothing may be clicked or typed. " +
                "If the task needs it, call report_problem and say that $whose has to be added to allowed_hosts."
        }

        /**
         * One decision, several fields: every field (and the submit element) is checked as its own `type` or `click`
         * would be before any of them runs, so one bad field types nothing. The parts then run in order, a field shown
         * as a `<select>` is chosen in, any other is typed into. Every part is recorded as its own evidence; the model
         * reads one summary turn. A part that fails, or a page that moved to another address before the form was done,
         * stops the rest, and the summary says how far the form got.
         */
        private suspend fun fillForm(
            form: AgentAction.FillForm,
            snapshot: PageSnapshot,
            described: String,
            reason: String,
        ): Turn {
            announce(snapshot)
            val parts = mutableListOf<FormPart>()
            for (field in form.fields) {
                when (val preparation = prepare(AgentAction.Type(field.ref, field.text, submit = false), snapshot)) {
                    is Preparation.Rejected -> {
                        return invalid(preparation.message, reason, described)
                    }

                    is Preparation.Ready -> {
                        val text = requireNotNull(preparation.typedText)
                        val select =
                            snapshot.reachable
                                .firstOrNull { it.ref == field.ref }
                                ?.tag
                                .equals(SELECT_TAG, ignoreCase = true)
                        parts +=
                            if (select) {
                                FormPart(AgentAction.Select(field.ref, field.text), text, field.ref)
                            } else {
                                FormPart(AgentAction.Type(field.ref, field.text, submit = false), text, field.ref)
                            }
                    }
                }
            }
            form.submitRef?.let { ref ->
                (prepare(AgentAction.Click(ref), snapshot) as? Preparation.Rejected)?.let { return invalid(it.message, reason, described) }
                parts += FormPart(AgentAction.Click(ref), null, ref)
            }
            if (detector.register(form, snapshot.fingerprint())) return loopDetected(described, reason)
            val fields = form.fields.size
            val page = snapshot.url.substringBefore('#')
            parts.forEachIndexed { index, part ->
                val startedAt = if (index == 0) turnStartedAt else evidence.now()
                val action = "fill_form ${index + 1}/${parts.size}: ${part.action.describe(snapshot)}"
                val done = minOf(index, fields)
                val observation =
                    try {
                        act(part.action, part.text).second.also { step.desk?.did(part.action, part.text, snapshot) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val what = if (part.action is AgentAction.Click) "clicking [${part.ref}]" else "field [${part.ref}]"
                        val rest = if (index == parts.lastIndex) "" else "; the rest was not done"
                        return Turn(
                            action,
                            StepStatus.ERROR,
                            "ERROR: filled $done of ${count(fields)}, then $what failed: ${describe(e)}$rest.",
                            reason,
                            validDecision = true,
                            actionFailed = true,
                            historyAction = described,
                            startedAt = startedAt,
                        )
                    }
                if (index == parts.lastIndex) {
                    actedOn = snapshot
                    val clicked = form.submitRef?.let { " and clicked [$it]" }.orEmpty()
                    return Turn(
                        action,
                        StepStatus.PASSED,
                        "OK: filled ${count(fields)}$clicked.",
                        reason,
                        validDecision = true,
                        actionFailed = false,
                        historyAction = described,
                        startedAt = startedAt,
                    )
                }
                val now = runtime.session.currentUrl().substringBefore('#')
                if (now != page) {
                    val progress = "filled ${done + 1} of ${count(fields)}"
                    return Turn(
                        action,
                        StepStatus.PASSED,
                        "OK: $progress. The page changed to $now after field [${part.ref}]; the rest was not done.",
                        reason,
                        validDecision = true,
                        actionFailed = false,
                        historyAction = described,
                        startedAt = startedAt,
                    )
                }
                record(Turn(action, StepStatus.PASSED, observation, reason, validDecision = true, actionFailed = false), startedAt)
            }
            error("a form has at least one field")
        }

        private fun count(fields: Int) = if (fields == 1) "1 field" else "$fields fields"

        private suspend fun perform(
            action: AgentAction,
            typedText: String?,
            described: String,
            reason: String,
            seen: PageSnapshot,
        ): Turn =
            try {
                announce(seen)
                when (action) {
                    AgentAction.GetEmailCode -> {
                        fetchEmailCode(described, reason)
                    }

                    AgentAction.GetPhoneCode -> {
                        fetchPhoneCode(described, reason)
                    }

                    else -> {
                        val (status, observation) = act(action, typedText)
                        if (status == StepStatus.PASSED) {
                            actedOn = seen
                            step.desk?.did(action, typedText, seen)
                        }
                        Turn(described, status, observation, reason, validDecision = true, actionFailed = false)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Turn(described, StepStatus.ERROR, "ERROR: ${describe(e)}", reason, validDecision = true, actionFailed = true)
            }

        /**
         * One action on the page. A [AgentAction.Pause] only waits. Before any other, the tester looks whether the site
         * answered `429 Too Many Requests` since its last look (a page's request may be answered after the click that
         * sent it returned): then it waits before it acts (5 s, doubling up to 60 s while the 429s go on) and the
         * observation says so, so a rate limit slows the tester down instead of failing its task. An action that can
         * send the site a request also keeps the campaign's action gap after the tester's previous one.
         */
        private suspend fun act(
            action: AgentAction,
            typedText: String?,
        ): Pair<StepStatus, String> {
            if (action is AgentAction.Pause) {
                delay(action.duration)
                return StepStatus.PASSED to "OK: waited ${action.duration.inWholeSeconds} s."
            }
            val browser =
                action is AgentAction.Navigate || action is AgentAction.Click || action is AgentAction.Press ||
                    action is AgentAction.Type || action is AgentAction.Select || action is AgentAction.UploadFile
            val waited = if (browser) waitOutRateLimit() else null
            if (browser) reading = null
            val sends = sendsRequest(action)
            if (sends) keepActionGap()
            if (browser && openBefore == null) openBefore = pendingCalls()
            if (browser && actedAt == null) actedAt = evidence.now()
            val result = browserAction(action, typedText)
            if (sends) lastSend = timeSource.markNow()
            if (browser) quietChecks = maxOf(quietChecks, if (sends) ANSWER_CHECKS else 1)
            return if (waited ==
                null
            ) {
                result
            } else {
                result.first to
                    "${result.second} $RATE_LIMITED_NOTE waited ${waited.inWholeSeconds} s before this action."
            }
        }

        private fun sendsRequest(action: AgentAction): Boolean =
            action is AgentAction.Navigate || action is AgentAction.Click || action is AgentAction.Press ||
                (action is AgentAction.Type && action.submit)

        private suspend fun keepActionGap() {
            val last = lastSend ?: return
            val left = step.actionGap - last.elapsedNow()
            if (left > Duration.ZERO) delay(left)
        }

        /** Waits when the site answered 429 since the last look; how long it waited, or null when it did not. */
        private suspend fun waitOutRateLimit(): Duration? {
            val since = rateLimitSince ?: turnStartedAt
            rateLimitSince = evidence.now()
            val session = runtime.session
            val limited =
                try {
                    session.mutationsSeen(since).any { it.status == TOO_MANY_REQUESTS } ||
                        session.health(since, Duration.INFINITE).failedRequests.any { it.endsWith("-> $TOO_MANY_REQUESTS") }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
            if (!limited) {
                rateLimitWait = Duration.ZERO
                return null
            }
            rateLimitWait = if (rateLimitWait == Duration.ZERO) FIRST_RATE_LIMIT_WAIT else minOf(rateLimitWait * 2, MAX_RATE_LIMIT_WAIT)
            delay(rateLimitWait)
            return rateLimitWait
        }

        private suspend fun browserAction(
            action: AgentAction,
            typedText: String?,
        ): Pair<StepStatus, String> {
            val session = runtime.session
            return when (action) {
                is AgentAction.Navigate -> {
                    session.navigate(action.url)
                    StepStatus.PASSED to "OK: opened ${action.url}."
                }

                is AgentAction.Click -> {
                    session.click(action.ref)
                    val download = session.takeDownloadNote()
                    StepStatus.PASSED to if (download == null) "OK: clicked." else "OK: clicked. $download"
                }

                is AgentAction.Press -> {
                    session.press(action.ref, action.key)
                    StepStatus.PASSED to "OK: pressed ${quote(action.key)}."
                }

                is AgentAction.Type -> {
                    session.fill(action.ref, requireNotNull(typedText), action.submit)
                    StepStatus.PASSED to if (action.submit) "OK: typed and pressed Enter." else "OK: typed."
                }

                is AgentAction.Select -> {
                    // A select of a form is chosen with its resolved text; one of its own has none.
                    val wanted = typedText ?: action.option
                    val chosen = session.select(action.ref, wanted)
                    StepStatus.PASSED to
                        if (chosen == wanted) {
                            "OK: selected ${quote(action.option)}."
                        } else {
                            "OK: selected ${quote(chosen)}, the option that fits ${quote(action.option)}."
                        }
                }

                is AgentAction.UploadFile -> {
                    session.upload(action.ref, Path.of(requireNotNull(typedText)))
                    StepStatus.PASSED to "OK: attached ${quote(action.file)}."
                }

                is AgentAction.ReadText -> {
                    val text =
                        session.readText(action.selector)
                            ?: redrawn()?.let { session.readText(action.selector) }
                    if (text == null) {
                        StepStatus.FAILED to "No element matches ${action.selector}."
                    } else {
                        StepStatus.PASSED to "OK: text is \"${text.trim().replace("\n", " ").clip(MAX_READ_CHARS)}\"."
                    }
                }

                is AgentAction.WaitText -> {
                    if (session.waitForText(action.text, action.timeout, action.exact).found) {
                        StepStatus.PASSED to "OK: ${quote(action.text)} is visible.${insideLongerWords(action)}"
                    } else {
                        StepStatus.FAILED to "${quote(action.text)} did not appear within ${action.timeout.inWholeSeconds}s."
                    }
                }

                AgentAction.GetEmailCode, AgentAction.GetPhoneCode, is AgentAction.Done, is AgentAction.ReportProblem,
                is AgentAction.FillForm, is AgentAction.Suspect, is AgentAction.Pause, is AgentAction.FindElement, AgentAction.ReadPage,
                -> {
                    error("${action.toolName} is not a single browser action")
                }
            }
        }

        /**
         * What to add when the text is on the page only as a part of longer words: `Ad boş` seen in `Soyad boş` is
         * another message. The third look tells a text that has gone meanwhile from one that is a part of a word.
         */
        private suspend fun insideLongerWords(action: AgentAction.WaitText): String {
            val session = runtime.session
            if (action.exact || session.isTextVisible(action.text, exact = true) || !session.isTextVisible(action.text)) return ""
            return " But it stands only inside longer words, which may be another text; to look for the words themselves, " +
                "use wait_text with exact=true."
        }

        private suspend fun fetchEmailCode(
            described: String,
            reason: String,
        ): Turn {
            val code =
                try {
                    verification.await(runtime.identity.email, runtime.runStartedAt, MailPurpose.CODE)
                } catch (e: MailTimeoutException) {
                    val message = "No verification e-mail arrived within ${e.timeout}."
                    return Turn(
                        described,
                        StepStatus.FAILED,
                        message,
                        reason,
                        validDecision = true,
                        actionFailed = false,
                        outcome = failed(FailureReason.MAIL_TIMEOUT, message),
                    )
                } catch (e: MailboxException) {
                    val message = "Test inbox unreachable: ${describe(e)}"
                    return Turn(
                        described,
                        StepStatus.ERROR,
                        "ERROR: $message",
                        reason,
                        validDecision = true,
                        actionFailed = true,
                        outcome = ActionOutcome(ActionStatus.ERROR, message, failureReason = FailureReason.MAIL_UNAVAILABLE),
                    )
                }
            val value =
                code.code
                    ?: return Turn(
                        described,
                        StepStatus.ERROR,
                        "ERROR: the newest verification e-mail contains no code.",
                        reason,
                        validDecision = true,
                        actionFailed = true,
                    )
            runtime.variables[AgentVariableKeys.EMAIL_CODE] = value
            return Turn(
                described,
                StepStatus.PASSED,
                "OK: verification code stored; type {vars.${AgentVariableKeys.EMAIL_CODE}} to enter it.",
                reason,
                validDecision = true,
                actionFailed = false,
            )
        }

        /**
         * Stores the newest phone code as `{vars.phone_code}`. A code that is not there yet, a test API that fails or
         * one this run cannot use is told to the model; none of them ends the step by itself.
         */
        private suspend fun fetchPhoneCode(
            described: String,
            reason: String,
        ): Turn {
            fun turn(
                status: StepStatus,
                observation: String,
            ) = Turn(described, status, observation, reason, validDecision = true, actionFailed = status == StepStatus.ERROR)

            if (!oracle.isAvailable) {
                return turn(
                    StepStatus.FAILED,
                    "Phone code unavailable: this run has no access to the site's test API, the only source of phone codes.",
                )
            }
            var failure: OracleException? = null
            for (attempt in 1..PHONE_CODE_ATTEMPTS) {
                if (attempt > 1) delay(PHONE_CODE_RETRY_DELAY)
                val code =
                    try {
                        oracle.latestOtp(runtime.identity.phone).also { failure = null }
                    } catch (e: OracleException) {
                        failure = e
                        null
                    }
                if (!code.isNullOrBlank()) {
                    runtime.variables[AgentVariableKeys.PHONE_CODE] = code.trim()
                    return turn(StepStatus.PASSED, "OK: phone code stored; type {vars.${AgentVariableKeys.PHONE_CODE}} to enter it.")
                }
            }
            return failure?.let { turn(StepStatus.ERROR, "ERROR: phone code unavailable: ${describe(it)}") }
                ?: turn(
                    StepStatus.FAILED,
                    "No phone code has been sent to your phone yet (the test API was asked $PHONE_CODE_ATTEMPTS times).",
                )
        }

        private fun done(
            action: AgentAction.Done,
            described: String,
            reason: String,
        ): Turn {
            // Who only looks around has made nothing: an id seen on the page is somebody else's.
            if (action.success && step.desk == null) action.objectId?.let { runtime.variables[AgentVariableKeys.LAST_OBJECT_ID] = it }
            val outcome =
                if (action.success) {
                    ActionOutcome(ActionStatus.SUCCEEDED, action.summary, action.objectId)
                } else {
                    ActionOutcome(ActionStatus.FAILED, action.summary, action.objectId, FailureReason.PROBLEM_REPORTED)
                }
            val status = if (action.success) StepStatus.PASSED else StepStatus.FAILED
            return Turn(described, status, "Finished: ${action.summary}", reason, validDecision = true, outcome = outcome)
        }

        private fun problem(
            action: AgentAction.ReportProblem,
            described: String,
            reason: String,
        ): Turn {
            val denied = action.kind == ProblemKind.PERMISSION_DENIED
            val outcome =
                ActionOutcome(
                    status = if (denied) ActionStatus.BLOCKED else ActionStatus.FAILED,
                    // The failure reason already says permission_denied; other kinds are kept in front of the note.
                    summary = if (denied) action.note else "${action.kind.key}: ${action.note}",
                    failureReason = if (denied) FailureReason.PERMISSION_DENIED else FailureReason.PROBLEM_REPORTED,
                )
            val status = if (denied) StepStatus.BLOCKED else StepStatus.FAILED
            return Turn(described, status, "Problem reported: ${outcome.summary}", reason, validDecision = true, outcome = outcome)
        }

        private fun loopDetected(
            described: String,
            reason: String,
        ): Turn =
            Turn(
                described,
                StepStatus.FAILED,
                "Stopped: the same action was chosen again without progress; it was not executed.",
                reason,
                validDecision = true,
                outcome = failed(FailureReason.LOOP_DETECTED, "Loop detected: '$described' was chosen repeatedly on the same page."),
            )

        private fun invalid(
            message: String,
            reason: String?,
            described: String = "invalid decision",
        ): Turn = Turn(described, StepStatus.FAILED, "INVALID: $message", reason, validDecision = false)

        private fun llmUnavailable(e: Exception): Turn {
            val message = "LLM unavailable: ${describe(e)}"
            return Turn(
                "llm decision",
                StepStatus.ERROR,
                message,
                outcome = ActionOutcome(ActionStatus.ERROR, message, failureReason = FailureReason.LLM_UNAVAILABLE),
            )
        }

        /** Updates the guards, records the turn with its artifacts and returns the outcome when the loop ends. */
        private suspend fun conclude(
            turn: Turn,
            startedAt: HarnessTimestamp,
        ): ActionOutcome? {
            turns++
            when (turn.validDecision) {
                true -> invalidStreak = 0
                false -> invalidStreak++
                null -> Unit
            }
            when (turn.actionFailed) {
                true -> failedActionStreak++
                false -> failedActionStreak = 0
                null -> Unit
            }
            val outcome =
                (turn.outcome ?: guardOutcome(turn))
                    ?.let { it.copy(summary = runtime.redact(it.summary), stepsTaken = decisions) }
                    ?.also { concluded = it }
            val observation = withNote(turn.observation, runtime.session.dialogNote())
            val detail =
                if (outcome == null) {
                    observation
                } else {
                    "$observation | outcome: ${outcome.status}${outcome.failureReason?.let {
                        " ${it.key}"
                    } ?: ""}: ${outcome.summary}"
                }
            val stepId =
                evidence.record(
                    runtime,
                    step,
                    StepKind.DO,
                    turn.action,
                    turn.reason,
                    turn.startedAt ?: startedAt,
                    turn.status,
                    detail,
                    announcedHash,
                    announcedVersion,
                )
            val last = outcome != null
            val passed = turn.status == StepStatus.PASSED
            val (level, screenshots) = keeping()
            evidence.capture(
                runtime,
                stepId,
                screenshot = last || (turn.actionFailed != null && (screenshots == ScreenshotPolicy.EVERY_ACTION || !passed)),
                accessibility = level.keepsTree(first = turns == 1, last = last, passed = passed),
            )
            keepPrompt(stepId, failed = !passed || (outcome != null && outcome.status != ActionStatus.SUCCEEDED), level)
            history += ActionHistoryEntry(turns, runtime.redact(turn.historyAction ?: turn.action), runtime.redact(observation))
            logger.debug { "$label turn $turns: ${runtime.redact(turn.action)} -> ${turn.status}" }
            return outcome
        }

        /**
         * Records a part of a decision that went on (a `fill_form` field before the last): its evidence and screenshot,
         * no history entry (the model reads the decision's one summary) and no guard (the decision is not over yet).
         */
        private suspend fun record(
            turn: Turn,
            startedAt: HarnessTimestamp,
        ) {
            turns++
            failedActionStreak = 0
            val detail = withNote(turn.observation, runtime.session.dialogNote())
            val stepId =
                evidence.record(
                    runtime,
                    step,
                    StepKind.DO,
                    turn.action,
                    turn.reason,
                    startedAt,
                    turn.status,
                    detail,
                    announcedHash,
                    announcedVersion,
                )
            val (level, screenshots) = keeping()
            evidence.capture(
                runtime,
                stepId,
                screenshot = screenshots == ScreenshotPolicy.EVERY_ACTION,
                accessibility = level == EvidenceLevel.FULL || (level == EvidenceLevel.STANDARD && turns == 1),
            )
            logger.debug { "$label turn $turns: ${runtime.redact(turn.action)} -> ${turn.status}" }
        }

        private fun guardOutcome(turn: Turn): ActionOutcome? =
            when {
                invalidStreak >= MAX_INVALID_DECISIONS -> {
                    failed(
                        FailureReason.INVALID_DECISION,
                        "$invalidStreak invalid decisions in a row; last: ${turn.observation}",
                    )
                }

                failedActionStreak >= MAX_FAILED_ACTIONS -> {
                    failed(FailureReason.BROWSER_ERROR, "$failedActionStreak failed actions in a row; last: ${turn.observation}")
                }

                decisions >= step.maxSteps -> {
                    failed(FailureReason.STEP_LIMIT, "Task not finished within ${step.maxSteps} decisions.")
                }

                else -> {
                    null
                }
            }

        private suspend fun finishWithoutTurn(
            action: String,
            outcome: ActionOutcome,
        ): ActionOutcome {
            val result = outcome.copy(stepsTaken = decisions)
            val detail = withNote(result.summary, runtime.session.dialogNote())
            val stepId =
                evidence.record(
                    runtime,
                    step,
                    StepKind.DO,
                    action,
                    null,
                    evidence.now(),
                    StepStatus.FAILED,
                    detail,
                    announcedHash,
                    announcedVersion,
                )
            evidence.capture(runtime, stepId, screenshot = true, accessibility = true)
            keepPrompt(stepId, failed = true, keeping().first)
            return result
        }

        /**
         * Keeps the prompt of the decision recorded as [stepId]: at once at [EvidenceLevel.FULL], else in the window of the
         * last decisions, which is written when the step [failed] (the decision that failed and those that led to it).
         */
        private suspend fun keepPrompt(
            stepId: StepId,
            failed: Boolean,
            level: EvidenceLevel,
        ) {
            pendingPrompt?.let { prompt ->
                pendingPrompt = null
                if (level == EvidenceLevel.FULL) return evidence.prompt(runtime, stepId, prompt)
                promptWindow.addLast(stepId to prompt)
                while (promptWindow.size > level.promptWindow) promptWindow.removeFirst()
            }
            if (!failed) return
            while (promptWindow.isNotEmpty()) {
                val (id, prompt) = promptWindow.removeFirst()
                evidence.prompt(runtime, id, prompt)
            }
        }

        private fun failed(
            reason: FailureReason,
            summary: String,
        ) = ActionOutcome(ActionStatus.FAILED, runtime.redact(summary), failureReason = reason)

        private fun describe(e: Throwable): String {
            val message = e.message ?: "no message"
            val text = if (e is PetekException) message else "${e::class.simpleName}: $message"
            return runtime.redact(text).clip(MAX_ERROR_CHARS)
        }
    }

    /** One turn of the loop as it is recorded and replayed to the model. */
    private class Turn(
        val action: String,
        val status: StepStatus,
        /** What the model reads and the step records; [noteWhatFailed] may add to it before either. */
        var observation: String,
        val reason: String? = null,
        /** true: a valid decision; false: an invalid one; null: no decision was made. */
        val validDecision: Boolean? = null,
        /** true: the executed action failed; false: it ran; null: nothing was executed. */
        val actionFailed: Boolean? = null,
        /** Set when this turn ends the loop. */
        val outcome: ActionOutcome? = null,
        /** What the model reads in its history instead of [action]: the whole decision a part of it ended. */
        val historyAction: String? = null,
        /** When the recorded part started, if not when the turn did (a later part of one decision). */
        val startedAt: HarnessTimestamp? = null,
    )

    /** A checked part of a `fill_form`: [text] is the resolved text (it may hold the password), [ref] its element. */
    private class FormPart(
        val action: AgentAction,
        val text: String?,
        val ref: Int,
    )

    private sealed interface Preparation {
        /** [typedText] is the resolved `type` text; it may contain the password and must never be logged. */
        class Ready(
            val typedText: String?,
        ) : Preparation

        class Rejected(
            val message: String,
        ) : Preparation
    }

    private fun JsonObject.reason(): String? = (this["reason"] as? JsonPrimitive)?.contentOrNull

    /**
     * A path always resolves against the session's base URL (a `//host` or `/\host` form is another host, not a path);
     * an absolute URL must be on one of the site's [hosts] (Faza 24.9), not merely on the host the page happens to be on.
     */
    private fun staysOnSite(
        url: String,
        hosts: Set<String>,
    ): Boolean {
        if (url.startsWith("/")) return url.getOrNull(1).let { it != '/' && it != '\\' }
        return hostOf(url)?.let { it in hosts } == true
    }

    private fun hostOf(url: String): String? =
        try {
            URI(url).host?.lowercase()?.takeIf { it.isNotEmpty() }
        } catch (_: URISyntaxException) {
            null
        }

    companion object {
        /** Consecutive invalid decisions that end the loop. */
        const val MAX_INVALID_DECISIONS = 2

        /** Times a page that left the site under test is brought back before the task ends with `off_site`. */
        const val MAX_OFF_SITE_RETURNS = 3

        private const val ABOUT = "about"

        /** Consecutive failed browser or mail actions that end the loop. */
        const val MAX_FAILED_ACTIONS = 3

        private const val SELECT_TAG = "select"

        /** How often `get_phone_code` asks the test API before telling the model there is no code. */
        const val PHONE_CODE_ATTEMPTS = 5

        /** How long an empty page (a single-page application's shell) is given to draw before the model sees it. */
        val PAGE_SETTLE_TIMEOUT: Duration = 4.seconds
        val PAGE_SETTLE_POLL: Duration = 250.milliseconds

        /** How long an action's own requests are given to be answered before the page is read. */
        val ANSWER_TIMEOUT: Duration = 2.seconds
        val ANSWER_POLL: Duration = 50.milliseconds

        /** Looks in a row, [ANSWER_POLL] apart, that must find nothing unanswered. */
        const val ANSWER_CHECKS = 3

        /** The page of a tab nothing was opened in yet: it never draws, so it is not waited for. */
        const val BLANK_PAGE = "about:blank"

        /** The record of a page that opened and showed nothing. */
        const val BLANK_PAGE_ACTION = "blank_page"

        /** Pause between two `get_phone_code` lookups: the site may publish the code a moment after asking for it. */
        val PHONE_CODE_RETRY_DELAY: Duration = 1.seconds

        /** The first wait after a `429 Too Many Requests`; it doubles while the site keeps answering 429, up to the max. */
        val FIRST_RATE_LIMIT_WAIT: Duration = 5.seconds
        val MAX_RATE_LIMIT_WAIT: Duration = 60.seconds

        private const val TOO_MANY_REQUESTS = 429
        private const val RATE_LIMITED_NOTE = "The site answered 429 Too Many Requests;"
        private const val MAX_READ_CHARS = 500
        private const val MAX_ERROR_CHARS = 500

        /** How [az.petek.browser.domain.PageHealth.consoleErrors] marks an uncaught error of the page's code. */
        private const val UNCAUGHT = "uncaught: "
        private const val MAX_SCRIPT_ERRORS = 2
        private const val MAX_SCRIPT_ERROR_CHARS = 200
    }
}
