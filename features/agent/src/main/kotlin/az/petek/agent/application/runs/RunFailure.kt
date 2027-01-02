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

import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.FailureReason
import az.petek.browser.domain.BrowserActionException
import az.petek.core.error.PetekException

/** Ends a run function with a reportable reason. Thrown inside flows, turned into an outcome by [RunEngine]. */
internal class RunFailure(
    val reason: FailureReason,
    override val message: String,
    val status: ActionStatus = ActionStatus.FAILED,
    /** What the page itself said about it, when a flow step named the element that shows its error (`fail.error`). */
    val siteSaid: String? = null,
) : PetekException(message)

/**
 * Something else lies over a field or a button of the form a check fills in, so nobody can press it: an open list of choices,
 * or a part the page greyed out with a class. The check then says that it could not judge ([RunEngine]); it is no failure of
 * the site.
 */
internal class ControlCoveredException(
    cause: BrowserActionException,
) : BrowserActionException(cause.message.orEmpty(), cause)

/** Runs [block]; when it stops because something lies over what it presses, it throws [ControlCoveredException]. */
internal inline fun <T> notingCovered(block: () -> T): T =
    try {
        block()
    } catch (e: BrowserActionException) {
        throw if (RunTrace.isCovered(e) && e !is ControlCoveredException) ControlCoveredException(e) else e
    }
