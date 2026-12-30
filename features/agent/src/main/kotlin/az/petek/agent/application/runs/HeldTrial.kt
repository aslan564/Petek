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
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.StoppedWrite
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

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

/** What a page wanted to send while it was held, without what its [opening] alone sends and what only asks or counts visits. */
internal class HeldPage(
    private val trace: RunTrace,
    private val opening: Set<StoppedWrite>,
) {
    /** What was stopped since this was last asked. */
    suspend fun wanted(): List<StoppedWrite> =
        trace.runtime.session
            .stoppedRequests()
            .filterNot { it in opening || BuildWords.asks(it.name) }
}

/**
 * Works on [work] while the browser lets nothing out that writes, except what a rule allows for as long as it is needed: whatever a press
 * turns out to do, and whatever is drawn elsewhere on the page by then, only the thing of the run's own can be changed.
 * Made by [onlyOwn].
 */
internal class OwnGuard(
    private val trace: RunTrace,
    private val work: OwnWork,
) {
    private val session get() = trace.runtime.session

    /** Opens the page and runs [trial] while nothing at all goes out; null when that is not possible, or [trial] says so. */
    suspend fun <T : Any> trial(trial: suspend (HeldPage) -> T?): T? {
        if (!work.open() || !session.stillHoldsWrites()) return null
        // What the page sends a while after it was opened is not the answer to a press.
        delay(OPENED)
        return trial(HeldPage(trace, session.stoppedRequests().toSet()))
    }

    /** Runs [act] while the writes that [rule] allows go out. */
    suspend fun <T> letting(
        rule: (StoppedWrite) -> Boolean,
        act: suspend () -> T,
    ): T {
        if (!session.stillHoldsWrites()) {
            throw BrowserActionException(
                "the browser could no longer keep the page from changing something else",
            )
        }
        try {
            session.letThrough(rule)
            return act()
        } finally {
            withContext(NonCancellable) { session.letThrough(null) }
        }
    }

    private companion object {
        val OPENED = 1500.milliseconds
    }
}

/** Runs [act] with the guard of [work]; false when its page does not open, or the browser cannot hold it. */
internal suspend fun RunTrace.onlyOwn(
    work: OwnWork,
    act: suspend (OwnGuard) -> Unit,
): Boolean {
    val asked = openingOf(work) ?: return false
    return whileNothingIsSent(asked) {
        act(OwnGuard(this, work))
        true
    } == true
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

/** [element] by the number it has now: every look at the page numbers its elements anew. Null when it is gone, or not the only one like it. */
internal suspend fun BrowserSession.again(
    element: PageElement,
    value: String? = element.value,
): PageElement? =
    snapshot().elements.singleOrNull {
        it.role == element.role && it.name == element.name && it.inDialog == element.inDialog &&
            it.value.orEmpty().trim() == value.orEmpty().trim()
    }
