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
import kotlin.time.Duration.Companion.minutes

/**
 * `basket_checks`: a visitor puts things from the shop on `page` into the basket, looks at it, changes it and leaves it empty
 * again; code compares what the basket says with what was put in and with its own sums. Nothing is ordered or paid.
 *
 * - The basket holds what was added, at the price of the shop, and the number on its button is that of its things.
 * - Its subtotal is the sum of its lines, a tax or a discount given in percent is that share, and the total is all of them
 *   together ([OrderSums]); after every change again.
 * - More than the shop has, fewer than one, half a piece and a thing that is sold out do not go in.
 * - Taking one line out takes out that line; an unknown code changes nothing and is answered; the basket is still there
 *   after the page is loaded again; an order free of delivery from an amount on is free of it at exactly that amount.
 *
 * A basket that holds something before the check begins belongs to somebody, so it is left alone and nothing is judged.
 */
internal class BasketChecksRunFunction(
    private val engine: RunEngine,
) : RunFunction {
    override val name: String = RunFunctions.BASKET_CHECKS

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            val page =
                args["page"]?.trim()?.takeIf { it.startsWith("/") }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "$name needs a page argument starting with '/'")
            BasketCheck(this, page, minOf(step.timeout * SHARE_OF_STEP, LONGEST)).run()
        }

    private companion object {
        const val SHARE_OF_STEP = 0.6
        val LONGEST = 3.minutes
    }
}
