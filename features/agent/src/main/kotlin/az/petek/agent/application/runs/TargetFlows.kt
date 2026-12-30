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
import az.petek.mail.application.AwaitVerificationUseCase
import az.petek.mail.domain.MailPurpose
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Pieces of the sign-in journey shared by the run functions and the flow steps ([FlowRunner]): the newest e-mail code,
 * the identity check that proves whose session the browser holds, and patient test API lookups.
 */
internal class TargetFlows(
    private val verification: AwaitVerificationUseCase,
    private val settings: RunFunctionSettings,
) {
    /**
     * Proves the session belongs to this agent: the text of [userName] (a selector reference), or what stands in it when it
     * is a field, equals the identity's display name (trimmed, whitespace collapsed, Unicode NFC) or its e-mail address.
     * This is the session-isolation check of docs/PLAN.md.
     */
    suspend fun verifyIdentity(
        trace: RunTrace,
        userName: String = USER_NAME,
    ): String {
        if (!trace.runtime.target.namesUser && userName == USER_NAME && !trace.isVisible(userName)) {
            val signedIn = trace.probe("the sign-in form is gone", { signedInWithin(trace) }) { it }
            if (!signedIn) throw RunFailure(FailureReason.LOGIN_FAILED, "Not signed in: ${trace.currentUrl()} still asks for it.")
            return "The sign-in form is gone; the site shows no name Pətək knows to check whose session it is"
        }
        val expected = normalizeName(trace.runtime.identity.displayName)
        if (!trace.waitFor(userName, settings.uiTimeout)) {
            throw RunFailure(FailureReason.LOGIN_FAILED, "Not signed in: no current user name on ${trace.currentUrl()}.")
        }
        // An account page shows the name in a field, whose text is empty.
        val text = trace.readText(userName)?.let(::normalizeName).orEmpty()
        val shown =
            text.ifEmpty {
                trace.runtime.session
                    .fieldValue(trace.selector(userName))
                    ?.let(::normalizeName)
                    .orEmpty()
            }
        val email = trace.runtime.identity.email
        // A sign-in form that was refused still holds the address the tester typed.
        val asks = suspend { ASKING.any { trace.isVisible(it) } || trace.runtime.session.isSelectorVisible(PASSWORD_FIELD) }
        if (text.isEmpty() && shown.equals(email, ignoreCase = true) && asks()) {
            throw RunFailure(FailureReason.LOGIN_FAILED, "Not signed in: ${trace.currentUrl()} still asks for it.")
        }
        val same = trace.probe("current user is '$expected'", { shown == expected || shown.equals(email, ignoreCase = true) }) { it }
        if (!same) {
            throw RunFailure(FailureReason.IDENTITY_MISMATCH, "The session shows '$shown' but this agent is '$expected'.")
        }
        return "The session shows '$shown'"
    }

    /**
     * Whether the site shows that somebody is signed in: the user's name, or, where nobody knows how the site shows it
     * ([az.petek.campaign.domain.TargetProfile.namesUser]), a quiet page without a sign-in or sign-up form. Such a page is
     * looked at for [SETTLED] before it counts: between two pages of a site no form is shown either.
     */
    suspend fun signedInShown(trace: RunTrace): Boolean {
        if (trace.isVisible(USER_NAME)) return true
        if (trace.runtime.target.namesUser) return false
        var quiet = Duration.ZERO
        while (!asksWho(trace)) {
            if (quiet >= SETTLED && trace.runtime.session
                    .networkObservation()
                    .pendingCalls == 0
            ) {
                return true
            }
            if (quiet >= SETTLED * PATIENCE) return true
            delay(LOOK_AGAIN)
            quiet += LOOK_AGAIN
        }
        return false
    }

    /** Whether the page shows a field of a sign-in or sign-up form. */
    suspend fun asksWho(trace: RunTrace): Boolean = GATE_FIELDS.any { trace.isVisible(it) }

    private suspend fun signedInWithin(trace: RunTrace): Boolean =
        withTimeoutOrNull(settings.uiTimeout) {
            while (!signedInShown(trace)) delay(settings.pollInterval)
            true
        } ?: false

    /** Awaits the newest e-mail code for this agent and stores it as `{vars.email_code}`. */
    suspend fun awaitEmailCode(trace: RunTrace): String {
        val identity = trace.runtime.identity
        val mail =
            // Which message the code came from is kept with the step, so the report can point at that very e-mail.
            trace.act("await e-mail code for ${identity.email}", { "message ${it.messageId}" }) {
                verification.await(
                    identity.email,
                    trace.runtime.runStartedAt,
                    MailPurpose.CODE,
                    settings.mailTimeout,
                    settings.mailPollInterval,
                )
            }
        val code =
            mail.code?.takeIf { it.isNotBlank() }
                ?: throw RunFailure(FailureReason.MAIL_TIMEOUT, "The verification e-mail for ${identity.email} contains no code.")
        trace.runtime.variables[AgentVariableKeys.EMAIL_CODE] = code
        return code
    }

    /** Asks the test API up to [RunFunctionSettings.oracleAttempts] times: it may lag a moment behind the UI. */
    suspend fun <T : Any> retryOracle(block: suspend () -> T?): T? {
        repeat(settings.oracleAttempts) { attempt ->
            block()?.let { return it }
            if (attempt < settings.oracleAttempts - 1) delay(settings.oracleRetryDelay)
        }
        return null
    }

    companion object {
        /** Selector key of the signed-in user's name: the "logged in" sign every run function relies on. */
        const val USER_NAME = "session.user_name"

        /** What a form that was refused still shows beside the address, whatever else the page calls its password. */
        private val ASKING = listOf("login.password", "register.password", "verify.code")

        /** The password of an account that is there; an account page asks for a new one beside the address. */
        const val PASSWORD_FIELD = "input[type=\"password\"]:not([autocomplete=\"new-password\"])"

        /** A page that shows one of these still asks who the visitor is. */
        private val GATE_FIELDS =
            listOf("login.password", "login.email", "register.password", "register.submit", "verify.code", "verify.phone_code")
        private val SETTLED = 1.seconds
        private val LOOK_AGAIN = 200.milliseconds

        /** A page that never stops asking its server is taken as settled after this many times [SETTLED]. */
        private const val PATIENCE = 4

        fun normalizeName(name: String): String = Normalizer.normalize(name.trim().replace(WHITESPACE, " "), Normalizer.Form.NFC)

        private val WHITESPACE = Regex("\\s+")
    }
}
