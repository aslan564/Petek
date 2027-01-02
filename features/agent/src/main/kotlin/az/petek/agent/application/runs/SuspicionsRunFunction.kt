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

import az.petek.agent.application.AgentLoop
import az.petek.agent.application.RunFunction
import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.StepContext
import az.petek.browser.domain.BrowserActionException
import az.petek.core.security.ProductionHosts
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

private val logger = KotlinLogging.logger {}

/**
 * `suspicions`: a tester works with `page` on its own and says what looks wrong; code tries each suspicion ([ClaimCheck]) and
 * only what code sees wrong twice is told (the owner's decision of 2026-12-30). `about` may say what to look at.
 *
 * It only looks: the browser holds back what could change something, except requests that ask what the page asked by only being
 * opened. What the model thinks without code agreeing is no finding, and a step in which nothing could be tried is not judged.
 */
internal class SuspicionsRunFunction(
    private val engine: RunEngine,
    /** The tester that may hand in suspicions; null where no AI works. */
    private val hunter: AgentLoop?,
    private val timeLimit: Duration = TIME_LIMIT,
) : RunFunction {
    override val name: String = RunFunctions.SUSPICIONS

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            val page =
                args["page"]?.trim()?.takeIf { it.startsWith("/") }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "$name needs a page argument starting with '/'")
            val tester = hunter ?: return@execute couldNotJudge(addressOf(page), "no AI looks for mistakes in this run.")
            val driver = ListDriver(this, page, null)
            driver.first()
            val here = currentUrl()
            var looking = true
            // Whatever leads there, a page whose address does something is not even asked for: no hold on writing stops a plain link.
            val hosts = (runtime.siteHosts.map { ProductionHosts.hostOf("https://$it") } + ProductionHosts.hostOf(here)).filterNotNull()
            if (hosts.isEmpty()) return@execute couldNotJudge(addressOf(page), "its address names no site.")
            try {
                hosts.distinct().forEach { host ->
                    runtime.session.keepOff(host, frames = true) { looking && ListActs.asksForDeed(it, here) }
                }
                driver.hold()?.let { return@execute couldNotJudge(addressOf(page), "$it.") }
                val desk = ClaimCheck(this, page, driver)
                // The rest of the time is for what is under way when the tester's own runs out.
                val hunt = step.copy(desk = desk, timeout = minOf(timeLimit, step.timeout * TESTERS_SHARE))
                val ended =
                    try {
                        tester.execute(runtime, task(addressOf(page), args["about"]), hunt)
                    } catch (e: RunFailure) {
                        // What was confirmed before stays.
                        ActionOutcome(e.status, e.message, failureReason = e.reason)
                    } catch (e: BrowserActionException) {
                        ActionOutcome(ActionStatus.ERROR, e.message.orEmpty(), failureReason = FailureReason.BROWSER_ERROR)
                    }
                conclude(addressOf(page), ended, desk)
            } finally {
                try {
                    driver.release()
                } catch (e: BrowserActionException) {
                    // It is the browser that is gone, which the next step tells; what was found here stays.
                    logger.warn { "The browser was not let write again: ${e.message}" }
                }
                looking = false
            }
        }

    private fun conclude(
        where: String,
        ended: ActionOutcome,
        desk: ClaimCheck,
    ): ActionOutcome {
        val rest = if (desk.untold == 0) "" else " ${desk.untold} more could not be tried."
        if (desk.confirmed.isNotEmpty()) {
            val said = desk.confirmed.joinToString("; ")
            return failed(FailureReason.UNEXPECTED_RESULT, "${desk.confirmed.size} suspicion(s) confirmed by code: $said.$rest")
        }
        if (desk.judged > 0) return succeeded("None of ${desk.judged} suspicions about $where was right.$rest")
        if (ended.failureReason in NOT_THE_PAGE) return ended
        val why = if (ended.failureReason == FailureReason.BROWSER_ERROR) " ${ended.summary}." else ""
        return couldNotJudge(where, "no suspicion could be tried.$rest$why")
    }

    private fun task(
        page: String,
        about: String?,
    ): String =
        "Look for mistakes of the page $page, which is open now." +
            about
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { " Look first at: $it." }
                .orEmpty() +
            " Use its filters, searches, tabs, choices and totals the way its users do, and compare what it shows with what you " +
            "chose. Try odd but possible ones too: the exact full name from a row, a value with a comma or a percent sign, \"is not\" " +
            "and \"is empty\", a range typed backwards, two choices together, then going back or reloading. As soon as something " +
            "looks wrong, call suspect while the page still shows it, with the texts exactly as the page shows them. Then look at " +
            "another part of the page. When you have been through what the page offers, call done."

    private companion object {
        const val TESTERS_SHARE = 0.8
        val TIME_LIMIT = 7.minutes

        /** The tester could not work at all; that is told as it is. */
        val NOT_THE_PAGE =
            setOf(
                FailureReason.LLM_UNAVAILABLE,
                FailureReason.COST_LIMIT,
                FailureReason.BOT_CHECK,
                FailureReason.OFF_SITE,
                FailureReason.INVALID_DECISION,
            )
    }
}
