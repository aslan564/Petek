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
import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.StepContext
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.ClosedPageException
import az.petek.evidence.domain.NOT_JUDGED
import az.petek.mail.domain.MailTimeoutException
import az.petek.mail.domain.MailboxException
import az.petek.oracle.domain.OracleException
import az.petek.oracle.domain.OracleSafetyException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs one run function inside its [StepContext.timeout], turns expected failures into outcomes and records the
 * concluding evidence. Every run function goes through here, so they all fail the same way for the same cause.
 */
internal class RunEngine(
    private val evidence: StepEvidence,
) {
    suspend fun execute(
        function: String,
        runtime: AgentRuntime,
        step: StepContext,
        body: suspend RunTrace.() -> ActionOutcome,
    ): ActionOutcome {
        val trace = RunTrace(evidence, runtime, step, function)
        val outcome =
            withTimeoutOrNull(step.timeout) { trace.outcomeOf(body) }
                ?: failed(FailureReason.TIMEOUT, "run $function did not finish within ${step.timeout}.")
        return trace.conclude(outcome)
    }
}

/**
 * Runs [body], mapping the failures a run function can expect to an outcome. Cancellation always propagates.
 * An unreachable test inbox ([MailboxException], left over after the mail use case retried it for its whole timeout)
 * is an environment problem: `ERROR mail_unavailable`, never a generic error or a finding about the target.
 */
internal suspend fun RunTrace.outcomeOf(body: suspend RunTrace.() -> ActionOutcome): ActionOutcome =
    try {
        body()
    } catch (e: CancellationException) {
        throw e
    } catch (e: RunFailure) {
        ActionOutcome(e.status, e.message, failureReason = e.reason)
    } catch (e: MailTimeoutException) {
        failed(FailureReason.MAIL_TIMEOUT, e.message.orEmpty())
    } catch (e: MailboxException) {
        ActionOutcome(ActionStatus.ERROR, "Test inbox unreachable: ${e.message}", failureReason = FailureReason.MAIL_UNAVAILABLE)
    } catch (e: ControlCoveredException) {
        couldNotJudge(CHECKED[function] ?: function, "something lies over what is to be pressed (${e.message}).")
    } catch (e: ClosedPageException) {
        // The tester kept off by itself: that says nothing about the site, unless the tester cannot sign in without it.
        if (function in RunFunctions.ACCOUNTS) {
            failed(FailureReason.BROWSER_ERROR, "Browser error: ${e.message}")
        } else {
            // The reason tells the runner that the checks of the step would look at the page of the one before.
            couldNotJudge(function, e.message.orEmpty()).copy(failureReason = FailureReason.BROWSER_ERROR)
        }
    } catch (e: BrowserActionException) {
        failed(FailureReason.BROWSER_ERROR, "Browser error: ${e.message}")
    } catch (e: OracleException) {
        failed(FailureReason.MISSING_PREREQUISITE, "Test API call failed: ${e.message}")
    } catch (e: OracleSafetyException) {
        failed(FailureReason.MISSING_PREREQUISITE, "Test API refused: ${e.message}")
    } catch (e: Exception) {
        ActionOutcome(ActionStatus.ERROR, "Unexpected ${e::class.simpleName}: ${e.message}")
    }

/** What a check of a form is about, in its own words ([couldNotJudge]). */
private val CHECKED =
    mapOf(
        RunFunctions.EMPTY_FORM to "the empty form",
        RunFunctions.DOUBLE_CLICK to "the double click",
        RunFunctions.FORM_TRIALS to "the form",
        RunFunctions.FORM_PARTS to "the parts of the form",
        RunFunctions.RECORD_CHECKS to "the records",
    )

/**
 * Detail of a recorded sub-action that threw [e]. An unreachable test inbox leads with `mail_unavailable:` like the
 * concluding step (see [outcomeOf]), so the report files the sub-action under that key too instead of reading a word
 * of Mailpit's error text ("Request timeout has expired") as a second, misleading failure key.
 */
internal fun errorDetail(e: Exception): String? {
    val message = e.message ?: e::class.simpleName
    return if (e is MailboxException) "${FailureReason.MAIL_UNAVAILABLE.key}: $message" else message
}

internal fun succeeded(
    summary: String,
    objectId: String? = null,
) = ActionOutcome(ActionStatus.SUCCEEDED, summary, objectId)

/** A check that did its work but could not tell whether [what] is right, and [why]: neither passed nor failed. */
internal fun couldNotJudge(
    what: String,
    why: String,
) = ActionOutcome(ActionStatus.SUCCEEDED, "$NOT_JUDGED $what: $why", judged = false)

internal fun failed(
    reason: FailureReason,
    summary: String,
) = ActionOutcome(ActionStatus.FAILED, summary, failureReason = reason)
