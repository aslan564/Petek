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
import az.petek.core.time.HarnessTimestamp
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList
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
            .filterNot {
                it in opening || (
                    it.order.isNotEmpty() && it.kind in
                        opening.map(
                            StoppedWrite::kind,
                        )
                ) || BuildWords.asks(it.name)
            }
}

/**
 * Works on [work] while the browser lets nothing out that writes, except what a rule allows for as long as it is needed: whatever a press
 * turns out to do, and whatever is drawn elsewhere on the page by then, only the thing of the run's own can be changed.
 * Made by [onlyOwn].
 */
internal class OwnGuard(
    private val trace: RunTrace,
    private val work: OwnWork,
    /** What was answered when the page was opened before anything was held. */
    asked: List<ObservedMutation>,
) {
    private val session get() = trace.runtime.session

    /** What was let out since [begin], and what is asked for by only opening the page. */
    private val out = CopyOnWriteArrayList<StoppedWrite>()
    private var opening: Set<String> = asked.map(work::kindOf).toSet()

    /** Learns what the page wants to send by only being opened, which says nothing about a press. */
    suspend fun learn() {
        session.stoppedRequests()
        if (!work.open()) return
        delay(OPENED)
        opening = opening + session.stoppedRequests().map { it.kind }
    }

    /** A change begins now: what was answered and stopped before is no part of it. */
    suspend fun begin(): HarnessTimestamp {
        session.mutations(trace.now())
        session.stoppedRequests()
        out.clear()
        return trace.now()
    }

    /** Whether [answers] say that the site took what was typed: every request like the one that carried it was answered so. */
    fun took(answers: List<ObservedMutation>): Boolean =
        // Where one address takes all orders, only the name of an order tells its answer from that of a question.
        out.filter { it.says.isNotEmpty() && (!it.byBody || it.order.isNotEmpty()) }.map { it.kind }.distinct().any { kind ->
            val told = answers.filter { work.kindOf(it) == kind }
            told.isNotEmpty() && told.all(work::isTaken) && told.size >= out.count { it.kind == kind }
        }

    /** Whether [answers] say that the site took a change of the thing which the page does not send by itself. */
    fun tookSome(answers: List<ObservedMutation>): Boolean = answers.any { work.tookNow(it) && work.kindOf(it) !in opening }

    /** What went out and carried what was typed. */
    fun carried(): List<StoppedWrite> = out.filter { it.says.isNotEmpty() }

    /**
     * Whether something the page wanted to send since [begin] was kept in the browser: then what the site shows afterwards is no fault
     * of its own. What the page also sends by only being opened does not count.
     */
    suspend fun heldBack(): Boolean {
        delay(FOLLOWS)
        return session.stoppedRequests().any {
            (it.kind !in opening || (it.byBody && it.order.isEmpty())) && !BuildWords.asks(it.name)
        }
    }

    /** Opens the page and runs [trial] while nothing at all goes out; null when that is not possible, or [trial] says so. */
    suspend fun <T : Any> trial(trial: suspend (HeldPage) -> T?): T? {
        if (!work.open() || !session.stillHoldsWrites()) return null
        // What the page sends a while after it was opened is not the answer to a press.
        delay(OPENED)
        return trial(HeldPage(trace, session.stoppedRequests().toSet()))
    }

    /** Runs [act] while the writes that [rule] allows go out. */
    suspend fun <T> letting(
        words: Collection<String>,
        rule: (StoppedWrite) -> Boolean,
        act: suspend () -> T,
    ): T {
        if (!session.stillHoldsWrites()) {
            throw BrowserActionException(
                "the browser could no longer keep the page from changing something else",
            )
        }
        try {
            session.letThrough(words.toSet()) { write -> rule(write).also { if (it) out += write } }
            return act()
        } finally {
            withContext(NonCancellable) { session.letThrough(rule = null) }
        }
    }

    private companion object {
        val OPENED = 1500.milliseconds
        val FOLLOWS = 500.milliseconds
    }
}

/** Runs [act] with the guard of [work]; false when its page does not open, or the browser cannot hold it. */
internal suspend fun RunTrace.onlyOwn(
    work: OwnWork,
    act: suspend (OwnGuard) -> Unit,
): Boolean {
    val asked = openingOf(work) ?: return false
    return whileNothingIsSent(asked.map(::requestOf).toSet()) {
        act(OwnGuard(this, work, asked).also { it.learn() })
        true
    } == true
}

/** What is answered to the page of [work] when it is only opened; null when it does not open. */
internal suspend fun RunTrace.openingOf(work: OwnWork): List<ObservedMutation>? {
    runtime.session.mutations(now())
    val before = now()
    if (!work.open()) return null
    return runtime.session.mutations(before)
}

/** Why nothing is said of the site where [OwnGuard.heldBack]. */
internal const val HELD = "a request of the page was held back, as it was not sure what else it changes"

/** The request [answer] is to, as [az.petek.browser.domain.BrowserSession.holdWrites] takes it. */
internal fun requestOf(answer: ObservedMutation): String = "${answer.method} ${answer.origin.orEmpty()}${answer.path}"
