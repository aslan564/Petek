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

package az.petek.campaign.domain

/** The arguments of `run: {function: login}`: a sign-in the site must refuse is `args: {expect: refused}`. */
object LoginArgs {
    /** The run function they belong to. */
    const val FUNCTION = "login"

    const val EXPECT = "expect"

    /** The only value of [EXPECT]: the step passes when the site refuses the sign-in. */
    const val REFUSED = "refused"

    /** Part of what the site must say when it refuses; only with [EXPECT]. */
    const val MESSAGE = "message"
}

/** Whether the step signs its testers in, as far as a successful `login` does: one that expects a refusal does not. */
val StepAction.Run.expectsRefusedLogin: Boolean
    get() = function == LoginArgs.FUNCTION && args[LoginArgs.EXPECT] == LoginArgs.REFUSED
