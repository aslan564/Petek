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
import az.petek.browser.domain.FormField
import az.petek.campaign.domain.FlowNames
import az.petek.evidence.domain.StepStatus
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.file.Files

/**
 * Tells a form that opens an account from one of the site's own with a password in it (a database, a mail server, a
 * webhook), which only somebody who is signed in sees: signing out for that one would end the tester's work.
 */
internal class AccountForms(
    private val flows: FlowRunner,
) {
    /** Whether the form with [fields] on [page] opens an account for whoever sends it. */
    suspend fun opens(
        trace: RunTrace,
        page: String,
        fields: List<FormField>,
    ): Boolean {
        if (!FormValues.signsUp(fields) || trace.signedIn()) return false
        // A site may keep its "Sign out" behind a menu: a tester who signed in is taken for signed in, but on a sign-up page.
        return !trace.hasSignedIn() || SIGN_UP_PAGE.containsMatchIn(trace.addressOf(page))
    }

    /**
     * Runs [block]; when it was about an account form ([signsUp]), the browser forgets whom the last form taken signed it in
     * as, and a tester who had signed in before does so again, or the next steps would meet a signed-out visitor.
     */
    suspend fun <T> around(
        trace: RunTrace,
        signsUp: Boolean,
        block: suspend () -> T,
    ): T =
        try {
            block()
        } finally {
            if (signsUp) {
                trace.runtime.session.forgetSignIn()
                currentCoroutineContext().ensureActive()
                if (trace.hasSignedIn()) signInAgain(trace)
            }
        }

    /** What the form showed stands whether or not this succeeds, so a failure is told beside it. */
    private suspend fun signInAgain(trace: RunTrace) {
        try {
            flows.run(trace, FlowNames.LOGIN, FlowProgress(), FailureReason.LOGIN_FAILED)
        } catch (e: BrowserContextLostException) {
            throw e
        } catch (e: BrowserActionException) {
            trace.note(AGAIN, StepStatus.FAILED, e.message)
        } catch (e: RunFailure) {
            trace.note(AGAIN, StepStatus.FAILED, e.message)
        }
    }

    private companion object {
        const val AGAIN = "sign in again after the account form"
        val SIGN_UP_PAGE =
            Regex(
                "sign-?_?up|regist(?:er|r)|join(?!\\p{L})|(?:create|new|open)[-_]?account|qeydiyyat|kayit|uye-?ol",
                RegexOption.IGNORE_CASE,
            )
    }
}

/** Whether this tester signed in during the run: its session was saved then. */
internal fun RunTrace.hasSignedIn(): Boolean = Files.isRegularFile(runtime.storageStatePath)
