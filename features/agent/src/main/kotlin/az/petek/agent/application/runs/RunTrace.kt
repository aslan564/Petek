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

import az.petek.agent.application.StepEvidence
import az.petek.agent.application.clip
import az.petek.agent.application.dialogNote
import az.petek.agent.application.quote
import az.petek.agent.application.redact
import az.petek.agent.application.withNote
import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.StepContext
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.ClosedPageException
import az.petek.browser.domain.LookRequest
import az.petek.browser.domain.LookShotKind
import az.petek.browser.domain.OwnNetwork
import az.petek.browser.domain.PageLook
import az.petek.browser.domain.PageTiming
import az.petek.browser.domain.awaitDrawn
import az.petek.browser.domain.isBotCheck
import az.petek.browser.domain.staysOnBotCheck
import az.petek.core.ids.StepId
import az.petek.core.model.PathSegments
import az.petek.core.time.HarnessTimestamp
import az.petek.evidence.domain.LOOK_ACTION
import az.petek.evidence.domain.PageProblems
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepStatus
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private val logger = KotlinLogging.logger {}

/**
 * One execution of a run function: the browser primitives it may use, each recorded as a RUN step
 * (`login: fill login.email "…"`), and the concluding `run <name>` step with a screenshot (plus the
 * accessibility tree when it did not succeed). Elements are addressed by selector references (see
 * [az.petek.campaign.domain.Flow]): a [az.petek.campaign.domain.TargetProfile] key such as `login.email`, whose selector
 * the campaign may override while the evidence keeps reading the same, or a literal selector, shown as written. Secret
 * values are typed only through [fillPassword] and [fillMasked] and show as `***`. JavaScript dialogs a sub-action
 * made the page open (the browser accepts them) are noted in that sub-action's detail, and any left over in the
 * concluding step's detail.
 */
internal class RunTrace(
    private val evidence: StepEvidence,
    val runtime: AgentRuntime,
    private val step: StepContext,
    val function: String,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    private var lastSend: TimeMark? = null
    private val startedAt = evidence.now()

    /** `site_health` opens pages for its checks (other screens, a reload, no cookies) and times them itself (`perf`). */
    private val timePages = function != RunFunctions.SITE_HEALTH
    private val session get() = runtime.session
    private val target get() = runtime.target

    /** What [noteProblems] was told. */
    private var problems: List<String> = emptyList()

    /** The most recently recorded sub-action, for evidence captured about it afterwards ([captureScreenshot]). */
    private var lastStepId: StepId? = null

    /** When a bot check last passed by itself ([pageSince]). */
    private var checkPassed: HarnessTimestamp? = null

    /** Whether the page may have changed since it was last waited for ([awaitDrawnAfterAction]). */
    private var mayDraw = false

    /** Fields filled in so far. */
    var typed: Int = 0
        private set

    /** Whether this function forgot an open session already to sign in ([FlowRunner]). */
    var signedInAfresh: Boolean = false

    /** Recorded sub-actions so far (reported as [ActionOutcome.stepsTaken]). */
    var subActions: Int = 0
        private set

    /** Runs [block] as one recorded sub-action: PASSED when it returns, ERROR (and rethrown) when it throws. */
    suspend fun <T> act(
        description: String,
        block: suspend () -> T,
    ): T = probe(description, block) { true }

    /** Like [act], with [detail] of the result kept in the step's detail (e.g. which e-mail a code came from). */
    suspend fun <T> act(
        description: String,
        detail: (T) -> String?,
        block: suspend () -> T,
    ): T = probeDescribed(block, { description }, detail) { true }

    /**
     * [act] for what may send a request: it keeps the scenario's pause between two actions of one tester
     * (`pacing.action_gap_ms`), as the AI's own actions do. The pause stands before the sub-action, so it is not timed.
     */
    suspend fun <T> paced(
        description: String,
        detail: (T) -> String? = { null },
        block: suspend () -> T,
    ): T {
        val left = step.actionGap - (lastSend?.elapsedNow() ?: step.actionGap)
        if (left > Duration.ZERO) delay(left)
        mayDraw = true
        return act(description, detail) { block() }.also { lastSend = timeSource.markNow() }
    }

    /** Like [act], but the step is FAILED when the returned value does not satisfy [passed]. */
    suspend fun <T> probe(
        description: String,
        block: suspend () -> T,
        passed: (T) -> Boolean,
    ): T = probeDescribed(block, { description }, passed = passed)

    /**
     * Like [probe], for a sub-action best described by what it found (`wait for session.user_name`). [describe] gets
     * the result, or null when [block] threw.
     */
    suspend fun <T> probeDescribed(
        block: suspend () -> T,
        describe: (T?) -> String,
        detail: (T) -> String? = { null },
        passed: (T) -> Boolean,
    ): T {
        val started = evidence.now()
        subActions++
        val result =
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = errorDetail(e) ?: e::class.simpleName.orEmpty()
                record(describe(null), started, StepStatus.ERROR, withNote(reason, session.dialogNote()))
                throw e
            }
        val noted = listOfNotNull(detail(result), session.dialogNote()).joinToString(" ").ifEmpty { null }
        record(describe(result), started, if (passed(result)) StepStatus.PASSED else StepStatus.FAILED, noted)
        return result
    }

    /** Like [act] for something that is looked up: the step is FAILED, not PASSED, when nothing was found. */
    suspend fun <T : Any> lookup(
        description: String,
        block: suspend () -> T?,
    ): T? = probe(description, block) { it != null }

    /** Records an observation that took no browser action, e.g. `e-mail code rejected`. */
    suspend fun note(
        description: String,
        status: StepStatus,
        detail: String? = null,
    ) {
        subActions++
        record(description, evidence.now(), status, detail)
    }

    /**
     * Records every one of [problems], the site's faults this check found. When the check's own record cannot name them all,
     * the whole list is kept in a file beside it ([conclude]).
     */
    suspend fun noteProblems(problems: List<String>) {
        this.problems = problems
        note("problems found", StepStatus.FAILED, problems.joinToString(PageProblems.SEPARATOR))
    }

    /**
     * Publishes [value] as the run's shared [key] for the other testers. Shared values are write-once: when another
     * tester published a different one first, that one is kept, the conflict is recorded as a sub-action, and the kept
     * value is returned, so nothing is changed silently under the others.
     */
    suspend fun publish(
        key: String,
        value: String,
    ): String {
        if (runtime.shared.put(key, value)) return value
        val kept = runtime.shared.get(key) ?: value
        if (kept !=
            value
        ) {
            note("publish shared.$key", StepStatus.PASSED, "already published as '$kept'; kept (write-once), this step said '$value'")
        }
        return kept
    }

    /**
     * Opens a page by path key (`login`), by path (`/login`), or as the first object a list links to: `/>/events/` and an
     * asterisk is the page of the first event listed on `/`, for a page whose address no draft can know. `/bills press #pay`
     * presses a button once the page is open, for a form that shows only then. `/join pass #next` fills in the form of that
     * button first: the next part of a form in several parts.
     */
    suspend fun open(pathRef: String) {
        if (PASSED in pathRef && pathRef.lastIndexOf(PASSED) > pathRef.lastIndexOf(PRESSED)) {
            val before = pathRef.substringBeforeLast(PASSED)
            val button = pathRef.substringAfterLast(PASSED).trim()
            open(before)
            if (!passForm(button)) {
                throw RunFailure(
                    FailureReason.MISSING_PREREQUISITE,
                    "the form of ${describe(button)} on ${addressOf(before)} does not lead on now",
                )
            }
            return
        }
        if (PRESSED in pathRef) {
            open(pathRef.substringBefore(PRESSED))
            val button = pathRef.substringAfter(PRESSED).trim()
            if (!waitFor(button, OPENER_WAIT)) {
                throw RunFailure(FailureReason.MISSING_PREREQUISITE, "${addressOf(pathRef)} has no button ${describe(button)} now")
            }
            try {
                click(button)
            } catch (e: BrowserActionException) {
                // An address that opens its dialog by itself (`/people/new`) has it over the button already.
                if (!isCovered(e)) throw e
            }
            return
        }
        if (LISTED !in pathRef) return openUrl(target.resolvePath(pathRef))
        val list = pathRef.substringBefore(LISTED).trim()
        val objects = PathSegments.generalize(pathRef.substringAfter(LISTED).trim(), "*")
        openUrl(target.resolvePath(list))
        val links = act("read the list of $list") { session.pageFacts() }?.links.orEmpty()
        val path =
            links.map { ShownList.pathOf(it.url) }.firstOrNull { PathSegments.generalize(it, "*") == objects }
                ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "$list links to no $objects")
        openUrl(path)
    }

    /** [open] for a check of many pages: false, with a note, when the list has no such object now or the page is closed to testers. */
    suspend fun opens(pathRef: String): Boolean =
        try {
            open(pathRef)
            true
        } catch (e: RunFailure) {
            // The next page would stand behind the same check: skipping them one by one would look like a check that was made.
            if (e.reason == FailureReason.BOT_CHECK) throw e
            note("open $pathRef", StepStatus.SKIPPED, e.message)
            false
        } catch (e: ClosedPageException) {
            note("open $pathRef", StepStatus.SKIPPED, e.message)
            false
        }

    /** The address [pathRef] stands for, as findings name it: of an object reached through its list, the object's. */
    fun addressOf(pathRef: String): String =
        target.resolvePath(
            pathRef
                .substringBefore(PASSED)
                .substringBefore(PRESSED)
                .substringAfter(LISTED)
                .trim(),
        )

    /** Opens [url] and waits until the page has drawn itself, so no check reads the shell of a page built in the browser. */
    suspend fun openUrl(url: String) {
        try {
            paced("open $url") { session.navigate(url) }
        } catch (e: BrowserActionException) {
            // One slow answer, or a network that changed under the browser, says nothing about the page yet.
            val message = e.message.orEmpty()
            if (!OwnNetwork.failed(message) && !OPENED_BADLY.containsMatchIn(message)) throw e
            paced("open $url again") { session.navigate(url) }
        }
        waitUntilDrawn(url)
        waitOutBotCheck(url)
    }

    /** A bot check is waited for, never answered; one that does not pass by itself ends the function ([FailureReason.BOT_CHECK]). */
    private suspend fun waitOutBotCheck(url: String) {
        val started = evidence.now()
        val stays =
            try {
                if (!session.snapshot().isBotCheck) return
                session.staysOnBotCheck()
            } catch (e: BrowserActionException) {
                logger.debug { "Could not look for a bot check on $url: ${e.message}" }
                return
            }
        subActions++
        if (stays) {
            record("wait for the bot check of $url", started, StepStatus.SKIPPED, "it did not pass by itself")
            throw RunFailure(FailureReason.BOT_CHECK, "$url shows a bot check that did not pass by itself; nothing behind it was tested")
        }
        checkPassed = now()
        record("wait for the bot check of $url", started, StepStatus.PASSED, "it passed by itself")
        waitUntilDrawn(url)
    }

    /** [since], or the moment the last bot check passed when that is later: what a check answered (`403`) is not the site's page. */
    fun pageSince(since: HarnessTimestamp): HarnessTimestamp = checkPassed?.takeIf { it.monotonicNanos > since.monotonicNanos } ?: since

    /** Waits for the page a click may have opened; false when nothing was done since it was last waited for. */
    suspend fun awaitDrawnAfterAction(): Boolean = mayDraw.also { if (it) waitUntilDrawn("the page after the last action") }

    private suspend fun waitUntilDrawn(what: String) {
        mayDraw = false
        try {
            session.awaitDrawn()
        } catch (e: BrowserActionException) {
            // The page can not be read now; what is done with it next says so in its own words.
            logger.debug { "Could not wait for $what: ${e.message}" }
        }
    }

    suspend fun fill(
        ref: String,
        value: String,
    ) = act("fill ${describe(ref)} ${quote(value)}") { session.fillSelector(selector(ref), value).also { typed++ } }

    suspend fun fillPassword(ref: String) = fillMasked(ref, runtime.identity.password.reveal())

    /** Types a secret [value] (a password rendered from a flow template); the evidence shows `***`. */
    suspend fun fillMasked(
        ref: String,
        value: String,
    ) = act("fill ${describe(ref)} \"***\"") { session.fillSelector(selector(ref), value).also { typed++ } }

    suspend fun click(ref: String) =
        paced("click ${describe(ref)}", { session.takeDownloadNote() }) { session.clickSelector(selector(ref)) }

    suspend fun hover(ref: String) = act("hover ${describe(ref)}") { session.hoverSelector(selector(ref)) }

    /** The browser's back button; the page it leads to is waited for like any other. */
    suspend fun back() {
        if (!paced("go back") { session.goBack() }) throw RunFailure(FailureReason.BROWSER_ERROR, "there is no page to go back to")
        waitUntilDrawn("the page before")
    }

    /** Whether the page holds the button [ref] back: many forms do until they are filled in, or changed. */
    suspend fun isHeldBack(ref: String): Boolean =
        attribute(ref, "disabled") != null || attribute(ref, "aria-disabled").equals("true", ignoreCase = true)

    suspend fun press(
        ref: String,
        key: String,
    ) = paced("press ${describe(ref)} ${quote(key)}") { session.pressSelector(selector(ref), key) }

    suspend fun select(
        ref: String,
        option: String,
    ) {
        act("select ${describe(ref)} ${quote(option)}", { chosen -> "chose ${quote(chosen)}".takeIf { chosen != option } }) {
            session.selectSelector(selector(ref), option)
        }
    }

    suspend fun waitFor(
        ref: String,
        timeout: Duration,
    ): Boolean = probe("wait for ${describe(ref)}", { session.waitForSelector(selector(ref), timeout).found }) { it }

    suspend fun readText(ref: String): String? = lookup("read ${describe(ref)}") { session.readText(selector(ref)) }

    suspend fun saveStorageState() = act("save storage state") { session.saveStorageState(runtime.storageStatePath) }

    /**
     * Reads how fast the current page ([page], on [device]) became usable, as the browser timed it, and records it as the
     * page's timing (`site_health`'s `perf`); null when the session cannot read it.
     */
    suspend fun timing(
        page: String,
        device: String?,
    ): PageTiming? {
        val timing = act("read the timing of $page") { session.pageTiming() } ?: return null
        lastStepId?.let { evidence.pageTiming(runtime, step, it, page, device, timing) }
        return timing
    }

    /**
     * Takes a look of the current page ([page], on [device]) for comparing releases (`site_health`'s `look`) and keeps
     * it: its frames as visual artifacts of this sub-action, then the page look record ([StepEvidence.pageLook]). A
     * look never fails the step: one the session cannot take, that the browser refuses or that takes longer than
     * [lookTimeout] is a SKIPPED sub-action saying why, and null is returned. So is one taken but not kept (its frames or
     * record could not be written): a SKIPPED sub-action after it says so, since the look has no evidence to compare.
     */
    suspend fun look(
        page: String,
        device: String?,
        request: LookRequest,
    ): PageLook? {
        val on = device?.let { " ($it)" } ?: ""
        val description = "$LOOK_ACTION$page$on"
        val started = evidence.now()
        subActions++

        suspend fun notCaptured(why: String): PageLook? {
            record(description, started, StepStatus.SKIPPED, withNote("not captured: $why", session.dialogNote()))
            return null
        }

        val timeout = lookTimeout(request)
        val taken =
            try {
                // Wrapped, so a session that cannot take a look (null) is told apart from the time running out (null).
                withTimeoutOrNull(timeout) { Taken(session.look(request)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: BrowserActionException) {
                return notCaptured(errorDetail(e) ?: e::class.simpleName.orEmpty())
            } ?: return notCaptured("timed out after $timeout")
        val look = taken.look ?: return notCaptured(NO_LOOK)
        if (look.shots.none { it.kind == LookShotKind.MAIN }) return notCaptured("the browser gave no main frame")
        val stepId = record(description, started, StepStatus.PASSED, withNote(LookNotes.of(look, page), session.dialogNote()))
        evidence.pageLook(runtime, step, stepId, page, device, look, request.maxHeight)?.let { problem ->
            note("keep the look of $page$on", StepStatus.SKIPPED, "not kept: $problem")
            return null
        }
        return look
    }

    /** Unrecorded visibility check, for polling loops that would otherwise flood the evidence. */
    suspend fun isVisible(ref: String): Boolean = session.isSelectorVisible(selector(ref))

    /** Unrecorded attribute read, e.g. whether a checkbox is already ticked. */
    suspend fun attribute(
        ref: String,
        name: String,
    ): String? = session.readAttribute(selector(ref), name)

    suspend fun currentUrl(): String = session.currentUrl()

    /** Harness time now, for windows of what the page reported ([az.petek.browser.domain.BrowserSession.health]). */
    fun now(): HarnessTimestamp = evidence.now()

    /** The selector [ref] stands for (see the class KDoc). */
    fun selector(ref: String): String = target.resolveSelector(ref)

    /** How [ref] reads in evidence: the key itself, or the literal selector shortened. */
    fun describe(ref: String): String = if (target.isSelectorKey(ref)) ref else ref.clip(MAX_SELECTOR_CHARS)

    /**
     * A screenshot and the accessibility tree of the page now, attached to the most recent sub-action (e.g. the one a
     * flow failed at): the tree says which elements were there when one could not be found.
     */
    suspend fun captureScreenshot() {
        lastStepId?.let { evidence.capture(runtime, it, screenshot = true, accessibility = true) }
    }

    /** Records the function's own step and its artifacts; returns [outcome] with the redacted summary and step count. */
    suspend fun conclude(outcome: ActionOutcome): ActionOutcome {
        val result = outcome.copy(summary = runtime.redact(outcome.summary), stepsTaken = subActions)
        val status =
            when (result.status) {
                // Nothing was checked, so the step is no pass either; what it says is told under what was not covered.
                ActionStatus.SUCCEEDED -> if (result.judged) StepStatus.PASSED else StepStatus.SKIPPED

                ActionStatus.FAILED -> StepStatus.FAILED

                ActionStatus.BLOCKED -> StepStatus.BLOCKED

                ActionStatus.ERROR -> StepStatus.ERROR
            }
        val detail =
            withNote((result.failureReason?.takeIf { result.judged }?.let { "${it.key}: " } ?: "") + result.summary, session.dialogNote())
        val stepId =
            evidence.record(
                runtime,
                step,
                StepKind.RUN,
                "run $function",
                null,
                startedAt,
                status,
                detail,
                timePages = timePages,
                judged = result.judged,
            )
        evidence.capture(runtime, stepId, screenshot = true, accessibility = !result.succeeded)
        val told = runtime.redact(detail.orEmpty()).clip(StepEvidence.MAX_DETAIL_CHARS)
        if (runtime.redact(problems.joinToString(PageProblems.SEPARATOR)) !in told) {
            val all = problems.withIndex().joinToString("\n") { (index, problem) -> "${index + 1}. $problem" }
            evidence.text(runtime, stepId, "All ${problems.size} problem(s) that $function found:\n$all\n")
        } else if (result.summary !in told) {
            evidence.text(runtime, stepId, result.summary)
        }
        return result
    }

    private suspend fun record(
        description: String,
        started: HarnessTimestamp,
        status: StepStatus,
        detail: String?,
    ): StepId {
        val stepId =
            evidence.record(
                runtime,
                step,
                StepKind.RUN,
                "$function: $description",
                null,
                started,
                status,
                detail,
                timePages = timePages,
            )
        lastStepId = stepId
        return stepId
    }

    /** What [BrowserSession.look][az.petek.browser.domain.BrowserSession.look] gave, null included. */
    private class Taken(
        val look: PageLook?,
    )

    companion object {
        /** Between a list and the kind of object to open from it ([open]). */
        const val LISTED = '>'
        private val OPENED_BADLY = Regex("Timeout \\d+ ?ms|timed out", RegexOption.IGNORE_CASE)

        /** Between a page and the button that shows a form on it ([open]). */
        const val PRESSED = " press "

        /** Between a page and the button of the form to fill in and send on, to stand on the part after it ([open]). */
        const val PASSED = " pass "

        /** How the browser says that something else lies over the button. */
        private const val COVERED = "intercepts pointer events"

        fun isCovered(e: BrowserActionException): Boolean = COVERED in e.message.orEmpty()

        private val OPENER_WAIT = 10.seconds

        /** Why the session gave no look: it cannot take one, or the page went elsewhere or answered otherwise meanwhile. */
        const val NO_LOOK =
            "this session cannot take looks, or the page did not stay the same during the look (another address or answer)"

        private const val MAX_SELECTOR_CHARS = 80

        /** The least time a look is given, whatever it asks for: a default look's two loads take well under it. */
        val MIN_LOOK_TIMEOUT = 30.seconds

        /** The most time a look is given, below the agent's inactivity watchdog (120 s by default). */
        val MAX_LOOK_TIMEOUT = 60.seconds

        /**
         * Besides its settle budget, what one load of a look may take: opening the page again, waiting for the network
         * to go idle, its frames half a second apart and reading the page.
         */
        val LOOK_LOAD_ALLOWANCE = 12.seconds

        /**
         * The longest [request] may take: each load's settle budget, which a page that never calms down uses up, plus
         * [LOOK_LOAD_ALLOWANCE], within [MIN_LOOK_TIMEOUT] and [MAX_LOOK_TIMEOUT] (30 s for the default look, 54 s for
         * two loads of 15 s each). A look given less than its own settings ask for could never be kept.
         */
        fun lookTimeout(request: LookRequest): Duration =
            ((request.settle + LOOK_LOAD_ALLOWANCE) * request.loads).coerceIn(MIN_LOOK_TIMEOUT, MAX_LOOK_TIMEOUT)
    }
}
