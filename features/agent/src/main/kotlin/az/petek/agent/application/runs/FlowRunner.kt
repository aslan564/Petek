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

import az.petek.agent.domain.AgentVariableKeys
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.PageErrors
import az.petek.agent.domain.SaidError
import az.petek.agent.domain.SharedRunState
import az.petek.agent.domain.UploadFiles
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserContextLostException
import az.petek.campaign.domain.Flow
import az.petek.campaign.domain.FlowFailure
import az.petek.campaign.domain.FlowFailureReason
import az.petek.campaign.domain.FlowNames
import az.petek.campaign.domain.FlowStep
import az.petek.campaign.domain.JourneyPage
import az.petek.campaign.domain.LinkPurpose
import az.petek.campaign.domain.ValueTarget
import az.petek.core.time.HarnessTimestamp
import az.petek.evidence.domain.StepStatus
import az.petek.mail.application.AwaitVerificationUseCase
import az.petek.mail.domain.MailPurpose
import az.petek.mail.domain.MailTimeoutException
import az.petek.oracle.domain.TargetOracle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

/**
 * Executes a [Flow] of the campaign's target profile on the agent's own browser (see [Flow] for the step language):
 * one recorded RUN sub-action per browser action, the profile's `dismiss` overlays clicked away before every step,
 * templates rendered right before their step, a screenshot of the page when the flow fails. Failures end the flow as a
 * [RunFailure] with the step's own [FlowFailure] or the caller's default reason; browser, inbox and test API errors
 * propagate unchanged, so [RunEngine] reports them the same way for every run function.
 *
 * What a flow achieved is written to [FlowProgress] as it happens, so a caller that retries (`register_and_login`)
 * still knows, after a failure, whether the account was created already.
 *
 * Stateless between executions; one instance serves every agent of the run.
 */
internal class FlowRunner(
    private val oracle: TargetOracle,
    private val verification: AwaitVerificationUseCase,
    private val flows: TargetFlows,
    private val settings: RunFunctionSettings,
) {
    /**
     * Runs the profile's flow [name]. [defaultReason] files a failing step that names no reason of its own;
     * [company] is `{campaign.company}`; [args] are a brick's `{args.<param>}`. The `login` flow gets past a session
     * that was still open ([signInAfresh]); with [ownSessionCounts] the tester's own open session is a sign-in.
     */
    suspend fun run(
        trace: RunTrace,
        name: String,
        progress: FlowProgress,
        defaultReason: FailureReason,
        company: String = RegisterOwnerRunFunction.DEFAULT_COMPANY,
        args: Map<String, String> = emptyMap(),
        ownSessionCounts: Boolean = true,
    ) {
        val flow =
            trace.runtime.target.flow(name)
                ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "The target profile has no flow '$name'.")
        val execution = Execution(trace, name, progress, defaultReason, company, args)
        val typedBefore = trace.typed
        val doneBefore = trace.subActions
        try {
            try {
                execution.steps(flow.steps)
            } catch (e: Exception) {
                val beforeTheForm = trace.typed == typedBefore && trace.subActions > doneBefore
                if (name != FlowNames.LOGIN || !beforeTheForm || !missesForm(trace, e)) throw e
                if (!ownSessionCounts || !showsOwnSession(trace)) signInAfresh(trace, execution, flow)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            trace.captureScreenshot()
            throw e
        }
    }

    /**
     * Whether a sign-in stopped with [e] because the site showed no form at all: on a page inside the site a session is
     * still open, on an empty one the site was slow. Asked once per run function: a site without the form stays without it.
     */
    private suspend fun missesForm(
        trace: RunTrace,
        e: Exception,
    ): Boolean {
        if (trace.signedInAfresh) return false
        val formMissing = (e is RunFailure && e.reason == FailureReason.LOGIN_FAILED) || e is BrowserActionException
        if (!formMissing || e is BrowserContextLostException) return false
        return try {
            !flows.asksWho(trace)
        } catch (_: BrowserActionException) {
            false
        }
    }

    /**
     * Whether the open session is this tester's own: only what the page shows as its signed-in user says so. The name or
     * address anywhere else on the page may be a row of a list somebody else looks at.
     */
    private suspend fun showsOwnSession(trace: RunTrace): Boolean {
        if (!trace.isVisible(TargetFlows.USER_NAME)) return false
        val identity = trace.runtime.identity
        val shown = trace.readText(TargetFlows.USER_NAME)?.let(TargetFlows::normalizeName) ?: return false
        val own = shown == TargetFlows.normalizeName(identity.displayName) || shown.equals(identity.email, ignoreCase = true)
        if (own) trace.note("already signed in as '$shown' (${trace.currentUrl()})", StepStatus.PASSED)
        return own
    }

    private suspend fun signInAfresh(
        trace: RunTrace,
        execution: Execution,
        flow: Flow,
    ) {
        trace.signedInAfresh = true
        trace.act("forget the open session: ${trace.currentUrl()} shows no sign-in form") { trace.runtime.session.forgetSignIn() }
        execution.steps(flow.steps)
    }

    /**
     * Finishes a sign-up: runs the `login` flow when [loginFirst] or when the tester is not known to be signed in (no
     * flow asserted the identity and the page shows no `session.user_name`), then `verify_identity` unless a flow
     * already asserted the identity, and saves the session unless a flow saved it. With the contract flows a
     * registration ends signed in and checked, so nothing is left to do; a site that sends its new users to the login
     * page (as some real sites do) signs them in here. A flow that asserted the identity with a literal selector of its own counts as
     * signed in, so it is not sent through a second login (which a signed-in site may answer with a redirect).
     * [company] is `{campaign.company}` in those flows, as in the sign-up's own.
     */
    suspend fun completeSignIn(
        trace: RunTrace,
        progress: FlowProgress,
        loginFirst: Boolean = false,
        company: String = RegisterOwnerRunFunction.DEFAULT_COMPANY,
    ) {
        val signedIn = progress.identityShown != null || flows.signedInShown(trace)
        if (loginFirst || !signedIn) run(trace, FlowNames.LOGIN, progress, FailureReason.LOGIN_FAILED, company)
        if (progress.identityShown == null) run(trace, FlowNames.VERIFY_IDENTITY, progress, FailureReason.LOGIN_FAILED, company)
        if (!progress.sessionSaved) {
            trace.saveStorageState()
            progress.sessionSaved = true
        }
    }

    /** One flow execution for one agent. */
    private inner class Execution(
        private val trace: RunTrace,
        private val flowName: String,
        private val progress: FlowProgress,
        private val defaultReason: FailureReason,
        private val company: String,
        private val args: Map<String, String>,
    ) {
        private val runtime get() = trace.runtime
        private val templates = FlowTemplates(trace, flowName, company, settings, args)

        suspend fun steps(
            steps: List<FlowStep>,
            calling: Set<String> = setOf(flowName),
        ) {
            steps.forEachIndexed { index, step ->
                SaidError.awaitedAfter(steps, index).forEach { standing[it] = shownError(it) }
                step(step, calling)
            }
        }

        /** What stood in each error's place before the click a wait follows, by `fail.error` (see [SaidError]). */
        private val standing = mutableMapOf<String, String?>()

        /**
         * Unrecorded look at the error's place [selector]; null when it shows nothing or cannot be read now. A selector
         * with a template is not looked at: rendering may wait for another tester's value.
         */
        private suspend fun shownError(selector: String): String? =
            try {
                if ('{' in selector) return null
                val place = ref(selector)
                if (trace.isVisible(place)) {
                    runtime.session
                        .readText(trace.selector(place))
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
            } catch (e: BrowserContextLostException) {
                throw e
            } catch (_: BrowserActionException) {
                null
            }

        /**
         * Waits until [reached] for at most [timeout], or until the site has shown its error at [error] (see
         * [SaidError]); whether it was reached.
         */
        private suspend fun reachedBeforeError(
            error: String,
            timeout: Duration,
            reached: suspend () -> Boolean,
        ): Boolean {
            val said = SaidError(if (error in standing) standing[error] else shownError(error))
            var elapsed = Duration.ZERO
            return withTimeoutOrNull(timeout) {
                while (!reached()) {
                    if (said.settled(shownError(error), elapsed) && runtime.session.networkObservation().pendingCalls == 0) {
                        return@withTimeoutOrNull reached()
                    }
                    delay(settings.pollInterval)
                    // Only the pauses are counted, so a slow browser makes the wait for a settled error longer, never shorter.
                    elapsed += settings.pollInterval
                }
                true
            } ?: reached()
        }

        private suspend fun step(
            step: FlowStep,
            calling: Set<String>,
        ) {
            dismissOverlays()
            when (step) {
                is FlowStep.Goto -> goto(step)
                is FlowStep.Fill -> fill(step)
                is FlowStep.Select -> trace.select(ref(step.selector), templates.render(step.option))
                is FlowStep.Check -> check(ref(step.selector))
                is FlowStep.Click -> trace.click(ref(step.selector))
                is FlowStep.Hover -> trace.hover(ref(step.selector))
                FlowStep.Back -> trace.back()
                is FlowStep.Press -> trace.press(ref(step.selector), templates.render(step.chord))
                is FlowStep.Call -> callFlow(step, calling)
                is FlowStep.ClickIfVisible -> clickIfVisible(ref(step.selector))
                is FlowStep.WaitFor -> waitFor(step).also { noteErrorsBeside() }
                is FlowStep.ExpectUrl -> expectUrl(step).also { noteErrorsBeside() }
                is FlowStep.EmailLink -> emailLink(step)
                is FlowStep.EmailCode -> emailCode(ref(step.selector), step.submit?.let { ref(it) })
                is FlowStep.PhoneCode -> phoneCode(ref(step.selector), step.submit?.let { ref(it) })
                is FlowStep.Read -> read(step)
                is FlowStep.SetShared -> setShared(step)
                is FlowStep.IfVisible -> ifVisible(step, calling)
                is FlowStep.SaveSession -> saveSession()
                is FlowStep.AccountCreated -> progress.accountCreated = true
                is FlowStep.AssertIdentity -> progress.identityShown = flows.verifyIdentity(trace, ref(step.selector))
                is FlowStep.Journey -> Journey(step, calling).run()
                is FlowStep.Pause -> pause(step)
                is FlowStep.Upload -> upload(step)
            }
        }

        /**
         * The error texts the page shows at the moment an awaited sign came: the flow's next click may leave the page,
         * and with it the only trace of "Error: payment failed" under "Order taken".
         */
        private suspend fun noteErrorsBeside() {
            val noted = progress.pageErrors ?: return
            val expected = "${runtime.target.flow(flowName)} $args"
            if (PageErrors.speaksOfErrors(expected)) return
            try {
                noted += PageErrors.shown(runtime.session.snapshot().visibleText, expected)
            } catch (_: BrowserActionException) {
                // The page moved on by itself; the flow goes on with it.
            }
        }

        /** A selector reference with its templates rendered. */
        private suspend fun ref(template: String): String = templates.render(template)

        private suspend fun dismissOverlays() {
            runtime.target.dismiss.forEach { overlay ->
                if (!trace.isVisible(overlay)) return@forEach
                try {
                    trace.act("dismiss ${trace.describe(overlay)}") { runtime.session.clickSelector(trace.selector(overlay)) }
                } catch (_: BrowserActionException) {
                    // Recorded as ERROR; an overlay that vanished before the click is no reason to fail the flow.
                }
            }
        }

        private suspend fun upload(step: FlowStep.Upload) {
            val selector = ref(step.selector)
            val name = templates.render(step.file)
            val file =
                when (val found = settings.uploads.find(name)) {
                    is UploadFiles.Lookup.Found -> {
                        found.path
                    }

                    is UploadFiles.Lookup.Refused -> {
                        throw RunFailure(FailureReason.MISSING_PREREQUISITE, "Flow '$flowName' cannot attach '$name': ${found.reason}.")
                    }
                }
            trace.act("upload ${quoted(name)} to ${trace.describe(selector)}") {
                runtime.session.uploadSelector(trace.selector(selector), file)
            }
        }

        private suspend fun callFlow(
            step: FlowStep.Call,
            calling: Set<String>,
        ) {
            val name = templates.render(step.name).trim()
            if (name in calling) {
                throw RunFailure(defaultReason, "Flow '$name' is already running; a flow cannot call itself.")
            }
            val called =
                runtime.target.flow(name)
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "The target profile has no flow '$name'.")
            Execution(trace, name, progress, defaultReason, company, args).steps(called.steps, calling + name)
        }

        private suspend fun pause(step: FlowStep.Pause) {
            delay(step.duration)
            trace.note("pause ${step.duration}", StepStatus.PASSED, "waited")
        }

        private suspend fun goto(step: FlowStep.Goto) {
            val rendered = templates.render(step.path).trim()
            val path = runtime.target.resolvePath(rendered)
            val since = trace.now()
            when {
                path.startsWith("/") && !path.startsWith("//") -> trace.open(path)

                WEB_ADDRESS.containsMatchIn(path) -> trace.openUrl(path)

                else -> throw RunFailure(
                    defaultReason,
                    "Flow '$flowName' cannot open '$rendered': it is neither a path on the target nor a web address.",
                )
            }
            noteRefusedPage(since)
        }

        /** A page that answered with an error (`/contact` is 404) fails no step by itself, but what fails after it is told with it. */
        private suspend fun noteRefusedPage(since: HarnessTimestamp) {
            val noted = progress.pageErrors ?: return
            val page = ShownList.pathOf(trace.currentUrl())
            val refused =
                try {
                    runtime.session
                        .health(since, NEVER_SLOW)
                        .failedRequests
                        .firstOrNull { it.startsWith("GET $page -> ") }
                } catch (_: BrowserActionException) {
                    null
                }
            progress.refusedPage = refused?.let { "$page answered ${it.substringAfterLast("-> ")}" }?.also { noted += "the page $it" }
        }

        private suspend fun fill(step: FlowStep.Fill) {
            val selector = ref(step.selector)
            val value = templates.render(step.value)
            if (FlowTemplates.PASSWORD in step.value) trace.fillMasked(selector, value) else trace.fill(selector, value)
        }

        private suspend fun check(selector: String) {
            val checked = trace.attribute(selector, "aria-checked") == "true" || trace.attribute(selector, "checked") != null
            if (checked) {
                trace.note("check ${trace.describe(selector)}", StepStatus.PASSED, "already checked")
            } else {
                trace.act("check ${trace.describe(selector)}") { runtime.session.clickSelector(trace.selector(selector)) }
            }
        }

        private suspend fun clickIfVisible(selector: String) {
            if (shownOnceDrawn(selector)) {
                trace.click(selector)
            } else {
                trace.note("click ${trace.describe(selector)} if visible", StepStatus.PASSED, "not visible, skipped")
            }
        }

        /** Whether [selector] is shown: at once when it is there, else once the page the last action opened has drawn itself. */
        private suspend fun shownOnceDrawn(selector: String): Boolean {
            if (trace.isVisible(selector)) return true
            return trace.awaitDrawnAfterAction() && trace.isVisible(selector)
        }

        private suspend fun waitFor(step: FlowStep.WaitFor) {
            val timeout = step.timeout ?: settings.uiTimeout
            val text = step.text?.let { templates.render(it) }
            val selectors = step.selectors.map { ref(it) }
            val error = step.failure?.error
            // A site whose user name nobody knows shows the end of a sign-in by its form being gone.
            val orSignedIn = TargetFlows.USER_NAME in selectors && !runtime.target.namesUser

            suspend fun shown() = selectors.any { trace.isVisible(it) } || (orSignedIn && flows.signedInShown(trace))
            val found =
                when {
                    error != null -> {
                        val what = text?.let { "text ${quoted(it)}" } ?: selectors.joinToString(" | ") { trace.describe(it) }
                        trace.probe("wait for $what", {
                            reachedBeforeError(error, timeout) {
                                if (text != null) runtime.session.isTextVisible(text) else shown()
                            }
                        }) { it }
                    }

                    text != null -> {
                        trace.probe("wait for text ${quoted(text)}", { runtime.session.waitForText(text, timeout).found }) { it }
                    }

                    orSignedIn -> {
                        val description =
                            "wait for " + selectors.joinToString(" | ") { trace.describe(it) } + " or for the sign-in form to go"
                        trace.probe(description, { withTimeoutOrNull(timeout) { pollUntil { shown() } } ?: false }) { it }
                    }

                    selectors.size == 1 -> {
                        trace.waitFor(selectors.single(), timeout)
                    }

                    else -> {
                        val description = "wait for " + selectors.joinToString(" | ") { trace.describe(it) }
                        trace.probe(description, { anyVisibleWithin(selectors, timeout) }) { it }
                    }
                }
            if (!found) {
                val what = text?.let { "text ${quoted(it)}" } ?: selectors.joinToString(" or ") { trace.describe(it) }
                fail(step.failure, step.key, "$what did not appear within $timeout (${trace.currentUrl()})")
            }
        }

        private suspend fun expectUrl(step: FlowStep.ExpectUrl) {
            val timeout = step.timeout ?: settings.transitionTimeout
            val pattern = Regex(step.regex)
            val reached =
                trace.probe("expect url ${quoted(step.regex)}", {
                    step.failure?.error?.let { error ->
                        reachedBeforeError(error, timeout) { pattern.containsMatchIn(trace.currentUrl()) }
                    } ?: withTimeoutOrNull(timeout) { pollUntil { pattern.containsMatchIn(trace.currentUrl()) } } ?: false
                }) { it }
            if (!reached) {
                fail(
                    step.failure,
                    step.key,
                    "the page did not reach ${quoted(step.regex)} within $timeout (still on ${trace.currentUrl()})",
                )
            }
        }

        private suspend fun emailLink(step: FlowStep.EmailLink) {
            val identity = runtime.identity
            val kind = MAIL_KIND.getValue(step.purpose)
            // Only this tester's own earlier link is reused: a `shared.<key>` target may hold another tester's invitation.
            val known =
                if (step.purpose == LinkPurpose.INVITE) {
                    step.target
                        .takeIf { it.scope == ValueTarget.Scope.VARS }
                        ?.let(::stored)
                        ?: runtime.shared.get(SharedRunState.inviteLink(identity.email))
                } else {
                    null
                }
            val link =
                known ?: trace
                    .act("await the $kind e-mail for ${identity.email}", { "message ${it.messageId}" }) { awaitLinkMail(step.pattern) }
                    .link
                    ?.toString()
                    ?: throw RunFailure(defaultReason, "The $kind e-mail for ${identity.email} contains no link.")
            store(step.target, link)
            if (step.open) trace.openUrl(link)
        }

        private suspend fun awaitLinkMail(pattern: String?) =
            if (pattern == null) {
                verification.await(
                    runtime.identity.email,
                    runtime.runStartedAt,
                    MailPurpose.LINK,
                    settings.mailTimeout,
                    settings.mailPollInterval,
                )
            } else {
                verification.awaitLink(
                    runtime.identity.email,
                    runtime.runStartedAt,
                    Regex(pattern),
                    settings.mailTimeout,
                    settings.mailPollInterval,
                )
            }

        /**
         * Types the newest e-mail code; with [submit], a code whose field is still shown afterwards is rejected: one
         * newer code is awaited and tried, a second rejection is `otp_rejected`.
         */
        private suspend fun emailCode(
            selector: String,
            submit: String?,
        ) {
            trace.fill(selector, flows.awaitEmailCode(trace))
            if (submit == null) return
            trace.click(submit)
            if (leaves(selector)) return
            trace.note("e-mail code rejected; waiting once for a newer code", StepStatus.FAILED)
            val newer =
                try {
                    flows.awaitEmailCode(trace)
                } catch (e: MailTimeoutException) {
                    throw RunFailure(
                        FailureReason.OTP_REJECTED,
                        "The e-mail code was rejected and no newer code arrived within ${e.timeout}.",
                    )
                }
            trace.fill(selector, newer)
            trace.click(submit)
            val accepted = leaves(selector)
            if (!accepted) throw RunFailure(FailureReason.OTP_REJECTED, "The e-mail code was rejected twice (${trace.currentUrl()}).")
        }

        private suspend fun phoneCode(
            selector: String,
            submit: String?,
        ) {
            if (!oracle.isAvailable) {
                throw RunFailure(
                    FailureReason.MISSING_PREREQUISITE,
                    "The site asks for a phone code, which is only readable through the test API (/test/otp), and it is not available.",
                )
            }
            val phone = runtime.identity.phone
            val code =
                trace.lookup("read the phone code for $phone from the test API") { flows.retryOracle { oracle.latestOtp(phone) } }
                    ?: throw RunFailure(FailureReason.REGISTRATION_FAILED, "The test API has no phone code for $phone.")
            runtime.variables[AgentVariableKeys.PHONE_CODE] = code
            trace.fill(selector, code)
            if (submit == null) return
            trace.click(submit)
            val accepted = leaves(selector)
            if (!accepted) throw RunFailure(FailureReason.OTP_REJECTED, "The phone code for $phone was rejected.")
        }

        /** Whether [selector] disappears within the transition timeout (the site accepted what was submitted). */
        private suspend fun leaves(selector: String): Boolean =
            trace.probe("wait for the page to leave ${trace.describe(selector)}", {
                withTimeoutOrNull(settings.transitionTimeout) { pollUntil { !trace.isVisible(selector) } } ?: false
            }) { it }

        private suspend fun read(step: FlowStep.Read) {
            val selector = ref(step.selector)
            val element = trace.selector(selector)
            val text =
                trace.lookup("read ${trace.describe(selector)}") {
                    // A field first: its text is what the page was sent with, not what was typed or worked out since.
                    val shown =
                        runtime.session.fieldValue(element)
                            ?: runtime.session.readText(element)?.takeIf { it.isNotBlank() }
                            ?: runtime.session.readAttribute(element, "value")
                    shown?.trim()?.takeIf { it.isNotEmpty() }
                } ?: throw RunFailure(defaultReason, "${trace.describe(selector)} shows nothing to read (${trace.currentUrl()}).")
            val value =
                step.regex?.let { regex ->
                    val match =
                        Regex(regex).find(text)
                            ?: throw RunFailure(
                                // The page is there and says something else: a question about the site, not about the tester.
                                if (defaultReason == FailureReason.FLOW_FAILED) FailureReason.WRONG_TEXT else defaultReason,
                                "${trace.describe(selector)} shows '$text', which does not match ${quoted(regex)}.",
                            )
                    if (match.groupValues.size > 1) match.groupValues[1] else match.value
                } ?: text
            store(step.into, value)
        }

        private suspend fun setShared(step: FlowStep.SetShared) {
            val value = templates.render(step.value)
            val stored = runtime.shared.put(step.sharedKey, value)
            trace.note(
                "publish shared.${step.sharedKey}",
                StepStatus.PASSED,
                if (stored) {
                    quoted(
                        value,
                    )
                } else {
                    "already published as ${quoted(runtime.shared.get(step.sharedKey).orEmpty())}; kept (write-once)"
                },
            )
        }

        private suspend fun ifVisible(
            step: FlowStep.IfVisible,
            calling: Set<String>,
        ) {
            val selector = ref(step.selector)
            val visible = step.timeout?.let { anyVisibleWithin(listOf(selector), it) } ?: shownOnceDrawn(selector)
            trace.note("if ${trace.describe(selector)} is visible", StepStatus.PASSED, if (visible) "visible" else "not visible, skipped")
            if (visible) steps(step.then, calling)
        }

        private suspend fun saveSession() {
            trace.saveStorageState()
            progress.sessionSaved = true
        }

        private fun stored(target: ValueTarget): String? =
            when (target.scope) {
                ValueTarget.Scope.VARS -> runtime.variables[target.key]
                ValueTarget.Scope.SHARED -> runtime.shared.get(target.key)
            }

        private suspend fun store(
            target: ValueTarget,
            value: String,
        ) {
            when (target.scope) {
                ValueTarget.Scope.VARS -> {
                    runtime.variables[target.key] = value
                }

                ValueTarget.Scope.SHARED -> {
                    if (!runtime.shared.put(target.key, value)) {
                        val kept = runtime.shared.get(target.key).orEmpty()
                        trace.note(
                            "store shared.${target.key}",
                            StepStatus.PASSED,
                            "already published as ${quoted(kept)}; kept (write-once)",
                        )
                    }
                }
            }
        }

        /**
         * Fails the flow at the step [stepKey] as [failure] says: its reason (else the default one), its message (else a
         * sentence naming the flow, the step and [detail]) and, with an error element, what that element shows.
         */
        private suspend fun fail(
            failure: FlowFailure?,
            stepKey: String,
            detail: String,
        ): Nothing {
            val reason = failure?.reason?.let(::reasonOf) ?: defaultReason
            val message = failure?.message?.let { templates.render(it, allowUrl = true) }
            val shown = failure?.error?.let { errorText(ref(it)) }
            val text =
                when {
                    message == null -> {
                        "Flow '$flowName' failed at $stepKey: $detail" +
                            (shown?.let { "; the page says ${quoted(it)}" } ?: "") +
                            "."
                    }

                    failure.error != null -> {
                        "$message: ${shown ?: detail}"
                    }

                    else -> {
                        message
                    }
                }
            throw RunFailure(reason, text, siteSaid = shown)
        }

        private suspend fun errorText(selector: String): String? =
            if (trace.isVisible(selector)) trace.readText(selector)?.trim()?.takeIf { it.isNotEmpty() } else null

        private suspend fun anyVisibleWithin(
            selectors: List<String>,
            timeout: Duration,
        ): Boolean =
            withTimeoutOrNull(timeout) { pollUntil { selectors.any { trace.isVisible(it) } } } ?: selectors.any { trace.isVisible(it) }

        private suspend fun pollUntil(condition: suspend () -> Boolean): Boolean {
            while (!condition()) delay(settings.pollInterval)
            return true
        }

        /** A [FlowStep.Journey]: see its KDoc for the rules this enforces. */
        private inner class Journey(
            private val journey: FlowStep.Journey,
            private val calling: Set<String>,
        ) {
            private val until = journey.until

            suspend fun run() {
                val visits = mutableMapOf<String, Int>()
                var state = startState()
                while (state != State.Done) {
                    val page =
                        (state as? State.On)?.page
                            ?: throw RunFailure(
                                defaultReason,
                                "Unexpected page while ${journey.label}: ${trace.currentUrl()}.",
                            )
                    val visit = visits.merge(page.label, 1, Int::plus) ?: 1
                    if (visit > journey.maxVisits) {
                        throw RunFailure(reasonOf(page.reason), "The site asked for ${page.label} $visit times (${trace.currentUrl()}).")
                    }
                    page.stuck?.error?.let { standing[it] = shownError(it) }
                    steps(page.steps, calling)
                    val next = leave(page)
                    if (next == State.On(page)) page.stuck?.let { fail(it, journey.key, "still on ${page.label}") }
                    state = next
                }
            }

            /** The page named `start`, acted on without looking; otherwise whatever known page the site shows first. */
            private suspend fun startState(): State {
                val start = journey.start?.trim() ?: return firstPage()
                return State.On(journey.pages.first { it.label.trim() == start })
            }

            private suspend fun firstPage(): State =
                trace.probeDescribed(
                    { withTimeoutOrNull(settings.transitionTimeout) { awaitRecognised(except = null) } ?: detect() },
                    { "wait for ${trace.describe(until)} or a page of ${journey.label}" },
                ) { it != State.Unknown }

            /**
             * Waits until the page is [State.Done] or another known page than [page]; after the timeout, or once the site has
             * shown the page's `stuck` error, what is shown.
             */
            private suspend fun leave(page: JourneyPage): State =
                trace.probeDescribed(
                    {
                        val error = page.stuck?.error
                        if (error == null) {
                            withTimeoutOrNull(settings.transitionTimeout) { awaitRecognised(except = page) } ?: detect()
                        } else {
                            var state: State = State.Unknown
                            reachedBeforeError(error, settings.transitionTimeout) {
                                state = detect()
                                state != State.Unknown && state != State.On(page)
                            }
                            state
                        }
                    },
                    { found -> leaving(page, found) },
                ) { it != State.On(page) && it != State.Unknown }

            /** `wait for session.user_name` when the journey ended, else what was waited for. */
            private fun leaving(
                page: JourneyPage,
                found: State?,
            ): String = if (found == State.Done) "wait for ${trace.describe(until)}" else "wait for the page to leave ${page.label}"

            private suspend fun awaitRecognised(except: JourneyPage?): State {
                while (true) {
                    val state = detect()
                    if (state != State.Unknown && (except == null || state != State.On(except))) return state
                    delay(settings.pollInterval)
                }
            }

            /** [until] first, then the pages in their order; nothing known is [State.Unknown]. */
            private suspend fun detect(): State {
                if (trace.isVisible(ref(until))) return State.Done
                val page = journey.pages.firstOrNull { trace.isVisible(ref(it.selector)) }
                if (page != null) return State.On(page)
                return if (until == TargetFlows.USER_NAME && flows.signedInShown(trace)) State.Done else State.Unknown
            }
        }
    }

    private sealed interface State {
        data object Done : State

        data object Unknown : State

        data class On(
            val page: JourneyPage,
        ) : State
    }

    private companion object {
        val WEB_ADDRESS = Regex("^https?://", RegexOption.IGNORE_CASE)
        val NEVER_SLOW = Duration.INFINITE

        /** How the e-mail of each link purpose reads in evidence and messages. */
        val MAIL_KIND: Map<LinkPurpose, String> =
            mapOf(LinkPurpose.INVITE to "invitation", LinkPurpose.VERIFY to "verification", LinkPurpose.ANY to "link")

        fun reasonOf(reason: FlowFailureReason): FailureReason = FailureReason.entries.first { it.key == reason.key }

        fun quoted(text: String): String = "\"" + text.replace("\n", " ") + "\""
    }
}

/** What flows achieved for one run function execution, updated step by step (see [FlowRunner]). */
internal class FlowProgress(
    /** Collects the error texts shown beside an awaited sign; null when the caller does not report them. */
    val pageErrors: MutableSet<String>? = null,
    /** The page the flow opened last, when the site answered it with an error: `/contact answered 404`. */
    var refusedPage: String? = null,
) {
    /** The site accepted a registration (`account_created`): a retry signs in instead of registering again. */
    var accountCreated: Boolean = false

    /** What `assert_identity` saw (`The session shows '…'`); null when no flow checked the identity. */
    var identityShown: String? = null

    /** Whether a flow saved the session (`save_session`). */
    var sessionSaved: Boolean = false
}
