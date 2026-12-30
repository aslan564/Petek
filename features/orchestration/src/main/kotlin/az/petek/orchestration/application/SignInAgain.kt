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

package az.petek.orchestration.application

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.FailureReason
import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.ScenarioStep
import az.petek.campaign.domain.StepAction
import az.petek.campaign.domain.StepPhase
import az.petek.campaign.domain.expectsRefusedLogin
import az.petek.core.model.RegistrationMode
import az.petek.identity.domain.Identity
import kotlin.time.Duration.Companion.seconds

/**
 * The one more try a tester gets that a setup step lost at the sign-in: without it all its later steps are run by nobody,
 * because of one slow page. Only the sign-in is repeated, never a sign-up, which would make a second account.
 */
internal object SignInAgain {
    /** Lets the site and the machine calm down before the second try. */
    val PAUSE = 5.seconds

    /** After so many second tries that fail in the same way, and none that got in, nobody else tries. */
    const val HOPELESS = 3

    /** Whether the second tries so far, told by their failure keys (null: it got in), show a sign-in that is broken. */
    fun isHopeless(tries: List<String?>): Boolean =
        tries.size >= HOPELESS && null !in tries && tries.takeLast(HOPELESS).distinct().size == 1

    private const val LOGIN = "login"
    private const val REGISTER_AND_LOGIN = "register_and_login"

    /** What a slow or busy machine does to a sign-in; a wrong person, a missing e-mail or a bot check stays what it is. */
    private val SLOW = setOf(FailureReason.LOGIN_FAILED, FailureReason.BROWSER_ERROR, FailureReason.TIMEOUT)

    /** The sign-in to try again after [outcome] of [step], or null when nothing is to be gained by it. */
    fun action(
        step: ScenarioStep,
        identity: Identity,
        outcome: ActionOutcome,
    ): StepAction.Run? {
        val action = step.action as? StepAction.Run
        if (action == null || step.phase != StepPhase.SETUP || outcome.succeeded || outcome.failureReason !in SLOW) return null
        if (step.assertions.any { it is AssertionSpec.OnlyOneSucceeds }) return null
        val hasAccount = identity.registration == RegistrationMode.LOGIN || outcome.failureReason == FailureReason.LOGIN_FAILED
        return when (action.function) {
            LOGIN -> action.takeUnless { it.expectsRefusedLogin }
            REGISTER_AND_LOGIN -> StepAction.Run(LOGIN).takeIf { hasAccount }
            else -> null
        }
    }
}
