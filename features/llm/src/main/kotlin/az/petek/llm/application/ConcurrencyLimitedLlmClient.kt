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

package az.petek.llm.application

import az.petek.llm.domain.LlmCallObserver
import az.petek.llm.domain.LlmClient
import az.petek.llm.domain.LlmException
import az.petek.llm.domain.LlmRequest
import az.petek.llm.domain.LlmResponse
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext

private val logger = KotlinLogging.logger {}

/**
 * Lets at most [ceiling] calls reach [delegate] at once; the others suspend (they do not fail) until a slot frees up,
 * first come first served. Thirty agents share one plan or API key, and the provider rate-limits bursts harder than a
 * steady queue. Waiting callers stay cancellable, and a cancelled or failed call always returns its slot.
 *
 * The number of slots follows what the provider takes, never above [ceiling]:
 * - it starts at [start]; while calls wait for a slot, every answered call adds one, so many testers soon have as many
 *   calls in flight as they need, and a few testers never use more than one each;
 * - a call that ends with [LlmException.RateLimited] halves the slots, once for all the calls that were in flight
 *   together. From then on a slot comes back only after as many answers in a row as there are slots.
 *
 * [ceiling] is asked at every call, since the AI may be switched while Pətək runs.
 *
 * Put it inside [RetryingLlmClient] (`RetryingLlmClient(ConcurrencyLimitedLlmClient(provider, n))`): a slot then
 * covers one attempt, so a call sleeping through its backoff does not keep a slot from the other agents.
 *
 * The [LlmCallObserver] in the caller's coroutine context, if any, hears how each call goes: the wait for a slot (only
 * when the call has to wait) and the call itself. With many testers on a few slots a call may wait minutes for the
 * others; the runner's watchdog uses this to never count that wait against the tester whose call it is.
 */
class ConcurrencyLimitedLlmClient(
    private val delegate: LlmClient,
    start: Int,
    private val ceiling: () -> Int,
) : LlmClient by delegate {
    /** A fixed number of slots, lowered only while the provider rate-limits. */
    constructor(delegate: LlmClient, permits: Int) : this(delegate, permits, { permits })

    init {
        require(start >= 1) { "permits must be at least 1, was $start" }
    }

    private val lock = Any()
    private val waiting = ArrayDeque<CompletableDeferred<Unit>>()
    private var slots = start
    private var inFlight = 0

    /** Grows by one with every cut, so the calls that were in flight together cut the slots once. */
    private var cuts = 0
    private var answersInRow = 0

    /** Free slots right now; for monitoring. */
    val availablePermits: Int get() = synchronized(lock) { (allowed() - inFlight).coerceAtLeast(0) }

    /** Slots the provider is given right now, free or not; for monitoring. */
    val currentPermits: Int get() = synchronized(lock) { allowed() }

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val observer = currentCoroutineContext()[LlmCallObserver]
        enter()?.let { turn ->
            observer?.slotWaitStarted()
            try {
                turn.await()
            } catch (e: CancellationException) {
                giveUp(turn)
                throw e
            } finally {
                observer?.slotWaitEnded()
            }
        }
        val startedIn = synchronized(lock) { cuts }
        try {
            observer?.callStarted()
            try {
                return delegate.complete(request).also { answered() }
            } finally {
                observer?.callEnded()
            }
        } catch (e: LlmException.RateLimited) {
            rateLimited(startedIn)
            throw e
        } finally {
            synchronized(lock) {
                inFlight--
                admit()
            }
        }
    }

    private fun allowed(): Int = minOf(slots, ceiling()).coerceAtLeast(1)

    /** Takes a slot, or queues for one: then the turn to wait for. */
    private fun enter(): CompletableDeferred<Unit>? =
        synchronized(lock) {
            if (waiting.isEmpty() && inFlight < allowed()) {
                inFlight++
                null
            } else {
                CompletableDeferred<Unit>().also { waiting += it }
            }
        }

    /** A cancelled caller leaves the queue, or passes on the slot it was given at the same moment. */
    private fun giveUp(turn: CompletableDeferred<Unit>) =
        synchronized(lock) {
            if (!waiting.remove(turn)) {
                inFlight--
                admit()
            }
        }

    private fun admit() {
        while (waiting.isNotEmpty() && inFlight < allowed()) {
            inFlight++
            waiting.removeFirst().complete(Unit)
        }
    }

    private fun answered() =
        synchronized(lock) {
            answersInRow++
            if (slots < ceiling() && waiting.isNotEmpty() && (cuts == 0 || answersInRow >= slots)) {
                slots++
                answersInRow = 0
            }
        }

    private fun rateLimited(startedIn: Int) =
        synchronized(lock) {
            answersInRow = 0
            if (startedIn != cuts) return@synchronized
            cuts++
            slots = (allowed() / 2).coerceAtLeast(1)
            logger.warn { "The AI provider rate-limits: at most $slots calls at once from now on, more again when it answers." }
        }
}
