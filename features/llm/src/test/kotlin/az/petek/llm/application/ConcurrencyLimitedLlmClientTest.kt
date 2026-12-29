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

import az.petek.llm.LlmTestData
import az.petek.llm.OutcomeLlmClient
import az.petek.llm.OutcomeLlmClient.Companion.fail
import az.petek.llm.OutcomeLlmClient.Companion.succeed
import az.petek.llm.domain.LlmCallObserver
import az.petek.llm.domain.LlmClient
import az.petek.llm.domain.LlmException
import az.petek.llm.domain.LlmProviderKey
import az.petek.llm.domain.LlmRequest
import az.petek.llm.domain.LlmResponse
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class ConcurrencyLimitedLlmClientTest {
    /** Holds every call until [release]; tracks how many run at once. */
    private class GatedLlmClient : LlmClient {
        override val provider = LlmProviderKey.CODEX_CLI
        override val model = "gated"
        val active = AtomicInteger()
        val maxActive = AtomicInteger()
        val started = AtomicInteger()
        private val gate = CompletableDeferred<Unit>()
        var failWith: Exception? = null

        fun release() = gate.complete(Unit)

        override suspend fun complete(request: LlmRequest): LlmResponse {
            started.incrementAndGet()
            maxActive.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            try {
                gate.await()
                failWith?.let { throw it }
                return LlmTestData.response()
            } finally {
                active.decrementAndGet()
            }
        }
    }

    /** Writes down what it hears, in order. */
    private class Journal : LlmCallObserver() {
        val heard = CopyOnWriteArrayList<String>()

        override fun slotWaitStarted() {
            heard += "wait"
        }

        override fun slotWaitEnded() {
            heard += "waited"
        }

        override fun callStarted() {
            heard += "call"
        }

        override fun callEnded() {
            heard += "called"
        }
    }

    private val request = LlmTestData.request()

    @Test
    fun `no more than the permitted number of calls run at once`() =
        runTest {
            val delegate = GatedLlmClient()
            val client = ConcurrencyLimitedLlmClient(delegate, permits = 3)

            val calls = List(10) { async { client.complete(request) } }
            runCurrent()

            delegate.active.get() shouldBe 3
            client.availablePermits shouldBe 0

            delegate.release()
            calls.awaitAll()

            delegate.started.get() shouldBe 10
            delegate.maxActive.get() shouldBe 3
            client.availablePermits shouldBe 3
        }

    @Test
    fun `a failed call gives its permit back`() =
        runTest {
            val delegate = GatedLlmClient().apply { failWith = LlmException.Transient("503") }
            val client = ConcurrencyLimitedLlmClient(delegate, permits = 1)
            delegate.release()

            shouldThrow<LlmException.Transient> { client.complete(request) }

            client.availablePermits shouldBe 1
        }

    @Test
    fun `a caller cancelled while waiting does not take a permit`() =
        runTest {
            val delegate = GatedLlmClient()
            val client = ConcurrencyLimitedLlmClient(delegate, permits = 1)

            val running = async { client.complete(request) }
            val waiting = launch { client.complete(request) }
            runCurrent()
            waiting.cancel()
            runCurrent()
            delegate.release()
            running.await()

            delegate.started.get() shouldBe 1
            client.availablePermits shouldBe 1
        }

    @Test
    fun `a running call cancelled mid-flight releases its permit`() =
        runTest {
            val delegate = GatedLlmClient()
            val client = ConcurrencyLimitedLlmClient(delegate, permits = 1)

            val running = launch { client.complete(request) }
            runCurrent()
            client.availablePermits shouldBe 0
            running.cancel()
            runCurrent()

            client.availablePermits shouldBe 1
        }

    @Test
    fun `inside the retry decorator a call waiting for its backoff leaves the permit to others`() =
        runTest {
            val provider =
                OutcomeLlmClient(
                    clock = { currentTime },
                    outcomes = listOf(fail(LlmException.Transient("503")), succeed(), succeed()),
                )
            val client = RetryingLlmClient(ConcurrencyLimitedLlmClient(provider, permits = 1), jitter = RetryJitter.NONE)

            val first = async { client.complete(LlmTestData.request(label = "a01/step")) }
            runCurrent()
            val second = async { client.complete(LlmTestData.request(label = "a02/step")) }
            awaitAll(first, second)

            // a02 ran while a01 slept through its 2 s backoff, instead of queueing behind it.
            provider.callTimes shouldContainExactly listOf(0L, 0L, 2_000L)
        }

    @Test
    fun `the caller's observer hears the wait for a slot and the call that follows`() =
        runTest {
            val delegate = GatedLlmClient()
            val client = ConcurrencyLimitedLlmClient(delegate, permits = 1)
            val first = Journal()
            val second = Journal()

            val running = async { withContext(first) { client.complete(request) } }
            runCurrent()
            val queued = async { withContext(second) { client.complete(request) } }
            runCurrent()

            first.heard shouldContainExactly listOf("call")
            second.heard shouldContainExactly listOf("wait")
            delegate.release()
            awaitAll(running, queued)
            first.heard shouldContainExactly listOf("call", "called")
            second.heard shouldContainExactly listOf("wait", "waited", "call", "called")
        }

    @Test
    fun `a wait cancelled before the slot came is ended for the observer`() =
        runTest {
            val delegate = GatedLlmClient()
            val client = ConcurrencyLimitedLlmClient(delegate, permits = 1)
            val journal = Journal()

            val running = async { client.complete(request) }
            val waiting = launch { withContext(journal) { client.complete(request) } }
            runCurrent()
            waiting.cancel()
            runCurrent()
            delegate.release()
            running.await()

            journal.heard shouldContainExactly listOf("wait", "waited")
            client.availablePermits shouldBe 1
        }

    @Test
    fun `a failed call is ended for the observer`() =
        runTest {
            val delegate = GatedLlmClient().apply { failWith = LlmException.Transient("503") }
            val client = ConcurrencyLimitedLlmClient(delegate, permits = 1)
            val journal = Journal()
            delegate.release()

            shouldThrow<LlmException.Transient> { withContext(journal) { client.complete(request) } }

            journal.heard shouldContainExactly listOf("call", "called")
        }

    /** Answers after 1 s; while [limit] is set, a call that finds more than that many running is rate-limited. */
    private class LimitedProvider(
        var limit: Int? = null,
    ) : LlmClient {
        override val provider = LlmProviderKey.CODEX_CLI
        override val model = "limited"
        var active = 0
        var maxActive = 0

        override suspend fun complete(request: LlmRequest): LlmResponse {
            active++
            maxActive = maxOf(maxActive, active)
            val refused = limit?.let { active > it } ?: false
            try {
                delay(1.seconds)
                if (refused) throw LlmException.RateLimited("429", null)
                return LlmTestData.response()
            } finally {
                active--
            }
        }
    }

    /** [testers] callers, each with one call at a time, as the agents have. */
    private suspend fun ConcurrencyLimitedLlmClient.askedBy(
        testers: Int,
        times: Int,
    ) = coroutineScope { repeat(testers) { launch { repeat(times) { runCatching { complete(request) } } } } }

    @Test
    fun `calls that queue open more slots up to the ceiling, and few testers never use more than one each`() =
        runTest {
            val many = LimitedProvider()
            ConcurrencyLimitedLlmClient(many, start = 2) { 8 }.askedBy(testers = 20, times = 5)
            many.maxActive shouldBe 8

            val few = LimitedProvider()
            ConcurrencyLimitedLlmClient(few, start = 2) { 8 }.askedBy(testers = 3, times = 10)
            few.maxActive shouldBe 3
        }

    @Test
    fun `a rate limit halves the slots once for the calls in flight together, and they come back slowly`() =
        runTest {
            val delegate = LimitedProvider(limit = 0)
            val client = ConcurrencyLimitedLlmClient(delegate, permits = 8)

            client.askedBy(testers = 8, times = 1)
            client.currentPermits shouldBe 4

            delegate.limit = null
            val calls = List(9) { async { client.complete(request) } }
            // Four answers in a row bring one slot back, not one slot each.
            advanceTimeBy(1_001)
            client.currentPermits shouldBe 5
            calls.awaitAll()
            client.askedBy(testers = 20, times = 10)
            client.currentPermits shouldBe 8
        }

    @Test
    fun `a provider that refuses every call still gets one at a time`() =
        runTest {
            val client = ConcurrencyLimitedLlmClient(LimitedProvider(limit = 0), permits = 4)

            client.askedBy(testers = 1, times = 6)

            client.currentPermits shouldBe 1
            client.availablePermits shouldBe 1
        }

    @Test
    fun `a lower ceiling holds from the next call on`() =
        runTest {
            val delegate = LimitedProvider()
            var ceiling = 6
            val client = ConcurrencyLimitedLlmClient(delegate, start = 6) { ceiling }
            client.askedBy(testers = 6, times = 1)
            ceiling = 2
            delegate.maxActive = 0

            client.askedBy(testers = 6, times = 2)

            delegate.maxActive shouldBe 2
        }

    @Test
    fun `provider and model are those of the wrapped client`() {
        val client = ConcurrencyLimitedLlmClient(GatedLlmClient(), permits = 2)

        client.provider shouldBe LlmProviderKey.CODEX_CLI
        client.model shouldBe "gated"
    }

    @Test
    fun `at least one permit is required`() {
        shouldThrow<IllegalArgumentException> { ConcurrencyLimitedLlmClient(GatedLlmClient(), permits = 0) }
    }
}
