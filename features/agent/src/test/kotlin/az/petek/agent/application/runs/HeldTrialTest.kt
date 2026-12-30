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

import az.petek.agent.application.StepEvidence
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.StoppedWrite
import az.petek.core.testing.SequentialIdGenerator
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** However a trial ends, its page is left first and requests are let out again after that. */
class HeldTrialTest {
    private val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)
    private val done = mutableListOf<String>()
    private var allowed: ((StoppedWrite) -> Boolean)? = null

    /** Tells what was asked of it; [reloads] is what a reload does. */
    private inner class Held(
        private val reloads: suspend () -> Unit = {},
        private val holds: Boolean = true,
    ) : BrowserSession by fixture.browser {
        override suspend fun stillHoldsWrites(): Boolean = holds

        override suspend fun letThrough(
            words: Set<String>,
            rule: ((StoppedWrite) -> Boolean)?,
        ) {
            done += if (rule == null) "close" else "let"
            allowed = rule
        }

        override suspend fun holdWrites(asked: Set<String>): Boolean = holds.also { done += "hold" }

        override suspend fun releaseWrites() {
            done += "release"
        }

        override suspend fun reload() {
            // A cancelled step may not cut this short.
            delay(10)
            done += "reload"
            reloads()
        }

        override suspend fun navigate(pathOrUrl: String) {
            done += "navigate $pathOrUrl"
        }
    }

    private fun trace(session: BrowserSession) =
        RunTrace(
            StepEvidence(fixture.evidence, fixture.artifacts, fixture.clock, SequentialIdGenerator()),
            AgentTestData.runtime(session),
            AgentTestData.step(),
            "build_checks",
        )

    @Test
    fun `a step that is stopped in a trial leaves the page before anything goes out`() =
        runTest {
            val begun = CompletableDeferred<Unit>()
            val step =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    trace(Held()).whileNothingIsSent(emptySet()) {
                        begun.complete(Unit)
                        awaitCancellation()
                    }
                }
            begun.await()

            step.cancelAndJoin()

            done shouldContainExactly listOf("hold", "reload", "release")
        }

    @Test
    fun `a page that cannot be opened anew is left for an empty one`() =
        runTest {
            val told = trace(Held(reloads = { throw BrowserActionException("no") })).whileNothingIsSent(emptySet()) { "tried" }

            told shouldBe "tried"
            done shouldContainExactly listOf("hold", "reload", "navigate about:blank", "release")
        }

    @Test
    fun `what was allowed for a while is stopped again however that ended`() =
        runTest {
            val session = Held()
            val trace = trace(session)
            val work = OwnWork(trace, RecordText("Tea", "tea"), "Board", "https://portal.example/board/3", needsName = false)

            runCatching {
                OwnGuard(
                    trace,
                    work,
                    emptyList(),
                ).letting(emptyList(), { true }) { throw BrowserActionException("no") }
            }.isFailure shouldBe
                true

            done shouldContainExactly listOf("let", "close")
        }

    @Test
    fun `where one address takes all orders, the answer to a question is not that to the change`() =
        runTest {
            val trace = trace(Held())
            val work = OwnWork(trace, RecordText("Tea", "tea"), "Board", "https://portal.example/board/3", needsName = false)
            val guard = OwnGuard(trace, work, emptyList())

            fun sent(order: String) =
                StoppedWrite("POST https://portal.example/graphql", known = true, byBody = true, order = order, says = setOf("tea"))

            fun answer(order: String) = ObservedMutation("POST", "/graphql", 200, fixture.clock.now(), order = order)

            guard.letting(listOf("tea"), { true }) { allowed!!(sent("RenameBoard")) }
            guard.took(listOf(answer("Poll"), answer(""))) shouldBe false
            guard.took(listOf(answer("Poll"), answer("RenameBoard"))) shouldBe true

            guard.begin()
            guard.letting(listOf("tea"), { true }) { allowed!!(sent("")) }
            guard.took(listOf(answer(""))) shouldBe false
        }

    @Test
    fun `nothing is tried where nothing can be held`() =
        runTest {
            trace(Held(holds = false)).whileNothingIsSent(emptySet()) { "tried" } shouldBe null
        }
}
