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

import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserContextLostException
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.DownloadedFile
import az.petek.browser.domain.LookRequest
import az.petek.browser.domain.PageLook
import az.petek.browser.domain.PageTiming
import az.petek.browser.domain.RequestsUnknownException
import az.petek.browser.domain.Viewport
import az.petek.browser.domain.mutationsSeen
import az.petek.browser.testing.EveryCall
import az.petek.browser.testing.FakeBrowserSession
import az.petek.core.testing.FakeHarnessClock
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/** A crashed browser context comes back with the same identity and its storage state (docs/PLAN.md Faza 3). */
class RestoringBrowserSessionTest {
    private val first = FakeBrowserSession("a07").apply { failOn = { it.startsWith("clickSelector") } }
    private val clock = FakeHarnessClock()
    private val opened = mutableListOf<FakeBrowserSession>()
    private val restored = mutableListOf<String>()

    /** What a session opened after a crash shows as its look. */
    private var restoredLook: PageLook? = null

    private fun session(maxRestores: Int = 2) =
        RestoringBrowserSession(
            initial = LosingContext(first),
            reopen = {
                FakeBrowserSession("a07").also {
                    it.pageLook = restoredLook
                    opened += it
                }
            },
            onRestored = { count, reason, url -> restored += "$count|$reason|$url" },
            clock = clock,
            maxRestores = maxRestores,
        )

    /** Plays a crashed page: the calls [FakeBrowserSession.failOn] names fail as a lost context. */
    private class LosingContext(
        val fake: FakeBrowserSession,
        val started: Boolean = false,
    ) : BrowserSession by fake {
        override suspend fun clickSelector(selector: String) {
            try {
                fake.clickSelector(selector)
            } catch (e: BrowserActionException) {
                throw BrowserContextLostException("Target crashed", e, started)
            }
        }

        override suspend fun holdWrites(asked: Set<String>): Boolean = true

        override suspend fun look(request: LookRequest): PageLook? {
            try {
                return fake.look(request)
            } catch (e: BrowserActionException) {
                throw BrowserContextLostException("Target crashed", e)
            }
        }
    }

    private fun pageLook(path: String) =
        PageLook(
            shots = emptyList(),
            viewport = Viewport(375, 812),
            pageHeight = 2_310,
            landedPath = path,
            status = 200,
            renderer = "chromium 153.0; Linux amd64; headless",
            settled = true,
            unsettled = emptyList(),
            fonts = emptyList(),
            anchors = emptyList(),
            rejectedSelectors = emptyList(),
        )

    @Test
    fun `what the page reports about itself comes from the browser underneath, never the interface's empty default`() =
        runBlocking<Unit> {
            val timing = PageTiming(90, 300, 900, 1_200, 0.02)
            first.timing = timing

            session().pageTiming() shouldBe timing
            val look = pageLook("/tickets")
            first.pageLook = look
            session().look(LookRequest()) shouldBe look
        }

    @Test
    fun `a look is made again on the restored session`() =
        runBlocking<Unit> {
            val look = pageLook("/tickets/7")
            restoredLook = look
            first.lookFailure = BrowserActionException("Target crashed")
            val session = session()
            session.navigate("/tickets/7")
            val request = LookRequest(loads = 1)

            session.look(request) shouldBe look

            first.lookRequests shouldContainExactly listOf(request)
            opened.single().lookRequests shouldContainExactly listOf(request)
            opened.single().actions shouldContainExactly listOf("navigate /tickets/7")
            restored shouldContainExactly listOf("1|Target crashed|/tickets/7")
        }

    @Test
    fun `what a session holds back is held back by the restored one before it opens the page`() =
        runBlocking<Unit> {
            val held = mutableListOf<Pair<Set<String>, Boolean>>()
            val fresh = FakeBrowserSession("a07")
            val reopened =
                object : BrowserSession by fresh {
                    override suspend fun holdWrites(asked: Set<String>): Boolean {
                        held += asked to fresh.actions.isNotEmpty()
                        return true
                    }
                }
            val session = RestoringBrowserSession(LosingContext(first), { reopened }, { _, _, _ -> }, clock, maxRestores = 1)
            session.navigate("/tickets")
            session.holdWrites(setOf("POST /search")) shouldBe true

            session.clickSelector("#approve")

            held shouldContainExactly listOf(setOf("POST /search") to false)
        }

    @Test
    fun `a call that must not change anything is not made again where the new context cannot promise that`() =
        runBlocking<Unit> {
            val fresh = FakeBrowserSession("a07")
            val reopened =
                object : BrowserSession by fresh {
                    override suspend fun holdWrites(asked: Set<String>): Boolean = false
                }
            val told = mutableListOf<String?>()
            val session =
                RestoringBrowserSession(LosingContext(first), { reopened }, { _, _, url -> told += url }, clock, maxRestores = 1)
            session.navigate("/tickets")
            session.holdWrites(emptySet()) shouldBe true

            shouldThrow<BrowserActionException> { session.clickSelector("#approve") }
            // Whoever does not mind the first refusal is refused again.
            session.stillHoldsWrites() shouldBe false
            shouldThrow<BrowserActionException> { session.navigate("/tickets/7") }
            shouldThrow<BrowserActionException> { session.reload() }
            shouldThrow<BrowserActionException> { session.clickSelector("#approve") }
            session.navigate("about:blank")
            session.currentUrl()

            fresh.actions shouldBe emptyList()
            told shouldBe listOf(null)

            // The next step is no longer held back, and finds its page.
            session.releaseWrites()
            fresh.actions shouldBe listOf("navigate /tickets")
        }

    @Test
    fun `a lost context is replaced, the page opened again and the call made once more`() =
        runBlocking<Unit> {
            val session = session()
            session.navigate("/tickets/7")

            session.clickSelector("#approve")

            first.closed shouldBe true
            opened.single().actions shouldContainExactly listOf("navigate /tickets/7", "clickSelector #approve")
            restored shouldContainExactly listOf("1|Target crashed|/tickets/7")
            session.active shouldBe opened.single()
        }

    @Test
    fun `what the lost browser had downloaded is not known, a file that came after it was opened again is`() =
        runBlocking<Unit> {
            val session = session()
            val before = clock.now()
            session.clickSelector("#export")
            clock.advance(1.seconds)
            val file = DownloadedFile("late.csv", 3, null, clock.now())
            opened.single().downloaded = listOf(file)

            shouldThrow<BrowserActionException> { session.downloads(before, 1.seconds) }
            session.downloads(clock.now(), 1.seconds) shouldBe listOf(file)
        }

    @Test
    fun `a press that a page never answered may have been taken, so it is not made again in the new browser`() =
        runBlocking<Unit> {
            val session = RestoringBrowserSession(LosingContext(first, started = true), { fresh() }, { _, _, _ -> }, clock)
            session.navigate("/orders/7")

            val failure = shouldThrow<BrowserActionException> { session.clickSelector("#pay") }

            failure.message shouldBe "Target crashed; it is not known whether it was done, so it was not done again"
            (failure is BrowserContextLostException) shouldBe false
            opened.single().actions shouldContainExactly listOf("navigate /orders/7")
            session.active shouldBe opened.single()
        }

    @Test
    fun `what the lost browser had sent is not known, a request after it was opened again is`() =
        runBlocking<Unit> {
            val session = session()
            val before = clock.now()
            session.clickSelector("#save")
            clock.advance(1.seconds)
            val after = clock.now()

            val late = opened.single().mutated("DELETE", "/orders/7", 200).copy(at = after)
            opened.single().observedMutations += late

            shouldThrow<RequestsUnknownException> { session.mutations(before) }.seen shouldContain late
            session.mutationsSeen(before) shouldContain late
            session.mutations(after) shouldContainExactly listOf(late)
        }

    @Test
    fun `a step cancelled while the browser is opened again leaves the guards on the new one`() =
        runBlocking<Unit> {
            val opening = CompletableDeferred<Unit>()
            val go = CompletableDeferred<Unit>()
            val session =
                RestoringBrowserSession(
                    LosingContext(first),
                    {
                        opening.complete(Unit)
                        go.await()
                        fresh()
                    },
                    { _, _, _ -> },
                    clock,
                )
            session.keepOff("site.test") { true }
            val step = launch { session.clickSelector("#approve") }
            opening.await()
            step.cancel()
            go.complete(Unit)
            step.join()

            session.active shouldBe opened.single()
            opened
                .single()
                .keptOff
                .single()
                .first shouldBe "site.test"
            // The press of the cancelled step is not made in it.
            opened.single().actions.shouldBeEmpty()
        }

    private fun fresh() = FakeBrowserSession("a07").also { opened += it }

    @Test
    fun `after the allowed restores the loss reaches the caller`() =
        runBlocking<Unit> {
            val session = session(maxRestores = 0)

            shouldThrow<BrowserContextLostException> { session.clickSelector("#approve") }
            opened shouldBe emptyList()
        }

    @Test
    fun `other failures pass through untouched`() =
        runBlocking<Unit> {
            val session = session()
            first.failOn = { it.startsWith("fillSelector") }

            val failure = shouldThrow<BrowserActionException> { session.fillSelector("#x", "y") }

            (failure is BrowserContextLostException) shouldBe false
            opened shouldBe emptyList()
        }

    @Test
    fun `every call reaches the browser underneath`() {
        val told = EveryCall.through { RestoringBrowserSession(it, { error("nothing was lost") }, { _, _, _ -> }, clock) }

        told.filter { (name, call) -> name !in call.reached }.keys.shouldBeEmpty()
        told.mapNotNull { it.value.failure }.shouldBeEmpty()
    }

    @Test
    fun `what a session is kept off, the restored one is kept off before it opens the page`() =
        runBlocking<Unit> {
            val fresh = FakeBrowserSession("a07")
            val opened = mutableListOf<Boolean>()
            val reopened =
                object : BrowserSession by fresh {
                    override suspend fun keepOff(
                        host: String,
                        frames: Boolean,
                        closed: (pathAndQuery: String) -> Boolean,
                    ) {
                        opened += fresh.actions.isNotEmpty()
                        fresh.keepOff(host, frames, closed)
                    }
                }
            val session = RestoringBrowserSession(LosingContext(first), { reopened }, { _, _, _ -> }, clock, maxRestores = 1)
            session.keepOff("site.test") { it.startsWith("/closed") }
            session.navigate("/tickets")

            session.clickSelector("#approve")

            first.keptOff.single().first shouldBe "site.test"
            opened shouldContainExactly listOf(false)
            val (host, closed) = fresh.keptOff.single()
            host shouldBe "site.test"
            closed("/closed/page") shouldBe true
            closed("/tickets") shouldBe false
        }
}
