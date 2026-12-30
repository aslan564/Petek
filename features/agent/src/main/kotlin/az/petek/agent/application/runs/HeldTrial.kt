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

import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.StoppedWrite
import az.petek.browser.domain.VisitCounters
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private val logger = KotlinLogging.logger {}

/**
 * Runs [trial] while nothing that writes can leave the browser, except what one of [asked] asked when the page was opened; null when
 * the browser cannot promise that. However the trial ends, the page is left before requests are let out again: what it puts off for a
 * moment, or sends again after it failed, must not go out behind the trial, and the steps after this one need to write.
 */
internal suspend fun <T : Any> RunTrace.whileNothingIsSent(
    asked: Set<String>,
    trial: suspend () -> T?,
): T? {
    val session = runtime.session
    try {
        return if (session.holdWrites(asked)) trial() else null
    } finally {
        withContext(NonCancellable) {
            try {
                try {
                    session.reload()
                } catch (_: BrowserActionException) {
                    session.navigate("about:blank")
                }
            } catch (e: BrowserActionException) {
                logger.debug { "The page was not left before writes were let out again: ${e.message}" }
            } finally {
                session.releaseWrites()
            }
        }
    }
}

/** What a page wanted to send while it was held, without what its opening alone sends and what only asks or counts visits. */
internal class HeldPage(
    private val trace: RunTrace,
    private val opening: Set<String>,
) {
    /** What was stopped since this was last asked. */
    suspend fun wanted(): List<StoppedWrite> =
        trace.runtime.session.stoppedRequests().filterNot {
            it.name in opening || BuildWords.asks(it.name) || VisitCounters.covers(it.name.substringAfter(' '))
        }
}

/** Opens [work] and runs [trial] on its page while nothing that writes can leave it; null when that is not possible, or [trial] says so. */
internal suspend fun <T : Any> RunTrace.tryOut(
    work: OwnWork,
    trial: suspend (HeldPage) -> T?,
): T? {
    val session = runtime.session
    val asked = openingOf(work) ?: return null
    return whileNothingIsSent(asked) {
        if (!work.open() || !session.stillHoldsWrites()) return@whileNothingIsSent null
        trial(HeldPage(this, session.stoppedRequests().map { it.name }.toSet()))
    }
}

/** What the page of [work] sends by only being opened, as `PUT /api/board/3`; null when it does not open. */
internal suspend fun RunTrace.openingOf(work: OwnWork): Set<String>? {
    runtime.session.mutations(now())
    val before = now()
    if (!work.open()) return null
    return runtime.session
        .mutations(before)
        .map(::requestOf)
        .toSet()
}

/** The request [answer] is to, as [az.petek.browser.domain.BrowserSession.holdWrites] takes it. */
internal fun requestOf(answer: ObservedMutation): String = "${answer.method} ${answer.origin.orEmpty()}${answer.path}"
