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

import az.petek.agent.application.RunFunction
import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.StepContext
import az.petek.browser.domain.ErrorElsewhere
import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.PageHealth
import az.petek.campaign.domain.FlowNames
import az.petek.campaign.domain.LoginArgs
import az.petek.campaign.domain.apiOrigin
import az.petek.core.time.HarnessTimestamp
import kotlin.time.Duration

/**
 * `login`: the target profile's `login` flow with the agent's own credentials, then the storage state saved for later
 * restores (unless the flow saved it itself). The contract's login flow also answers an e-mail or phone code the site
 * asks for on the way in.
 *
 * With `args: {expect: refused}` the step tests that the site turns this tester away (a suspended company, a blocked
 * account) and code decides: it passes only when the page itself shows its sign-in error (the flow's `fail.error`,
 * `login.error` in the contract), containing `message` when that is given, and no request was answered with a server
 * error (5xx), which refuses nobody. A server error of an address the campaign does not name as the site's API leaves
 * it undecided (`missing_prerequisite`). A sign-in that goes through is `access_not_refused`, a defect of the site.
 */
internal class LoginRunFunction(
    private val engine: RunEngine,
    private val flows: FlowRunner,
) : RunFunction {
    override val name: String = RunFunctions.LOGIN

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            if (args[LoginArgs.EXPECT] == LoginArgs.REFUSED) return@execute refused(args[LoginArgs.MESSAGE])
            val progress = FlowProgress()
            flows.run(this, FlowNames.LOGIN, progress, FailureReason.LOGIN_FAILED)
            if (!progress.sessionSaved) saveStorageState()
            succeeded("Logged in as ${runtime.identity.email}.")
        }

    private suspend fun RunTrace.refused(message: String?): ActionOutcome {
        val email = runtime.identity.email
        val since = now()
        val failure =
            try {
                flows.run(this, FlowNames.LOGIN, FlowProgress(), FailureReason.LOGIN_FAILED, ownSessionCounts = false)
                null
            } catch (e: RunFailure) {
                e
            } ?: return failed(FailureReason.ACCESS_NOT_REFUSED, "The site signed $email in, but the step expects it to refuse.")
        val said = failure.siteSaid?.takeIf { failure.reason == FailureReason.LOGIN_FAILED } ?: throw failure
        runtime.session.mutations(since).firstOrNull { it.status >= SERVER_ERROR }?.let {
            return failed(FailureReason.UNHEALTHY_PAGE, "The site broke instead of refusing $email (${it.describe()}): $said")
        }
        val health = runtime.session.health(since, Duration.INFINITE)
        health.failedRequests.firstOrNull(::brokenPreflight)?.let {
            return failed(FailureReason.UNHEALTHY_PAGE, "The site broke instead of refusing $email ($it): $said")
        }
        brokenElsewhere(since, health)?.let {
            return failed(
                FailureReason.MISSING_PREREQUISITE,
                "Cannot decide whether the site refused $email: the page's request to ${it.origin} failed (${it.describe()}). " +
                    "If that is the site's API, name it in target_profile.api_prefix. The page says: $said",
            )
        }
        if (message != null && !said.contains(message.trim(), ignoreCase = true)) {
            return failed(FailureReason.LOGIN_FAILED, "The site refused $email with another message than '${message.trim()}': $said")
        }
        return succeeded("The site refused to sign $email in, as expected: $said")
    }

    /** The browser's question before a request to the site's API was answered with a server error, so nothing was sent. */
    private fun brokenPreflight(request: String): Boolean =
        request.startsWith("OPTIONS ") && (request.substringAfterLast("-> ").toIntOrNull() ?: 0) >= SERVER_ERROR

    /**
     * A server error of an address that may be the site's undeclared API: the campaign names no API on its own host, and
     * the site itself answered no request of this sign-in. When it did, its own answer decides and another service that
     * fails (analytics) says nothing.
     */
    private suspend fun RunTrace.brokenElsewhere(
        since: HarnessTimestamp,
        health: PageHealth,
    ): ErrorElsewhere? {
        if (runtime.target.apiOrigin != null || runtime.session.mutations(since).isNotEmpty()) return null
        return health.errorsElsewhere.firstOrNull { it.status >= SERVER_ERROR && (it.method in WRITES || it.method == "OPTIONS") }
    }

    private companion object {
        const val SERVER_ERROR = 500
        val WRITES = ObservedMutation.METHODS
    }
}
