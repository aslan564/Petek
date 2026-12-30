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

import az.petek.agent.domain.FailureReason
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserContextLostException
import az.petek.evidence.domain.StepStatus

/** What a sign-in meets when the tester's browser still has a session: the site then shows no form to sign in with. */
internal class OpenSession(
    private val flows: TargetFlows,
) {
    /**
     * Whether a sign-in stopped with [e] because the site showed no form at all: on a page inside the site a session is
     * still open, on an empty one the site was slow. Asked once per run function: a site without the form stays without it.
     */
    suspend fun hidesForm(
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
    suspend fun isOwn(trace: RunTrace): Boolean {
        if (!trace.isVisible(TargetFlows.USER_NAME)) return false
        val identity = trace.runtime.identity
        val shown = trace.readText(TargetFlows.USER_NAME)?.let(TargetFlows::normalizeName) ?: return false
        val own = shown == TargetFlows.normalizeName(identity.displayName) || shown.equals(identity.email, ignoreCase = true)
        if (own) trace.note("already signed in as '$shown' (${trace.currentUrl()})", StepStatus.PASSED)
        return own
    }
}
