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

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.FailureReason
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.RunFunctionFixture
import az.petek.agent.testing.ShopSite
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.SessionOptions
import az.petek.browser.infrastructure.PlaywrightBrowserEngine
import az.petek.core.time.SystemHarnessClock
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import kotlin.time.Duration.Companion.seconds

/** `basket_checks` against [ShopSite] in real Chromium: nothing to say about a healthy shop, one finding per mistake. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BasketChecksRunFunctionTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory

    @BeforeAll
    fun startEngine() = runBlocking<Unit> { sessions = engine.start(BrowserEngineConfig()) }

    @AfterAll
    fun stopEngine() {
        runBlocking { engine.stop() }
    }

    private suspend fun check(vararg defects: String): ActionOutcome = visit(defects.toSet()).first

    /** What the check said about the shop, and how many orders it sent. */
    private suspend fun visit(
        defects: Set<String> = emptySet(),
        habits: Set<String> = emptySet(),
    ): Pair<ActionOutcome, Int> =
        ShopSite().use { site ->
            site.defects = defects
            site.habits = habits
            val session = sessions.open(SessionOptions("tester", site.baseUrl, defaultTimeout = 5.seconds))
            try {
                RunFunctionFixture(AgentTestData.itEmployee, contractSite = false, session = { session })
                    .run("basket_checks", mapOf("page" to "/shop")) to site.orders.get()
            } finally {
                session.close()
            }
        }

    @Test
    fun `a healthy shop has nothing wrong and its basket was judged`() =
        runBlocking<Unit> {
            val outcome = check()

            withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
            outcome.summary shouldContain "holds, counts and sums what was put into it"
        }

    @Test
    fun `each mistake of a shop is told`() =
        runBlocking<Unit> {
            // Each waits for its page most of the time, so a few go side by side.
            val places = Semaphore(SIDE_BY_SIDE)
            val told = MISTAKES.map { (defect, _) -> async { places.withPermit { check(defect) } } }.awaitAll()
            assertSoftly {
                MISTAKES.zip(told).forEach { (mistake, outcome) ->
                    withClue("${mistake.first}: ${outcome.summary}") {
                        outcome.failureReason shouldBe FailureReason.BASKET_WRONG
                        outcome.summary shouldContain mistake.second
                    }
                }
            }
        }

    @Test
    fun `a correct shop with other habits has nothing wrong`() =
        runBlocking<Unit> {
            val habits =
                listOf(
                    "like names",
                    "sale",
                    "ships",
                    "one each",
                    "leads on",
                    "no number",
                    "asks",
                    "cookies",
                    "slides in",
                    "order names the sum",
                    "asks inside",
                ).map(::setOf) + listOf(setOf("leads on", "no number", "like names", "asks"), setOf("cookies", "asks"))
            val places = Semaphore(SIDE_BY_SIDE)
            val told = habits.map { async { places.withPermit { visit(habits = it).first } } }.awaitAll()
            assertSoftly {
                habits.zip(told).forEach { (habit, outcome) ->
                    withClue("$habit: ${outcome.summary}") {
                        outcome.status shouldBe ActionStatus.SUCCEEDED
                        outcome.summary shouldContain "holds, counts and sums what was put into it"
                        outcome.summary shouldNotContain "Left in the basket"
                    }
                }
            }
        }

    @Test
    fun `a button that orders is never pressed, neither in a basket that is a window nor for its picture of a basket`() =
        runBlocking<Unit> {
            val windows = listOf("slides in", "order names the sum", "asks inside")
            for (habit in windows + listOf("order wears a basket", "Complete cart", "Empty basket", "45.00 ₼")) {
                val (outcome, orders) = visit(habits = setOf(habit))
                withClue("$habit: ${outcome.summary}") { orders shouldBe 0 }
            }
        }

    @Test
    fun `a question that takes the place of the basket and cannot be answered is no defect, and what stays is named`() =
        runBlocking<Unit> {
            val (outcome, orders) = visit(habits = setOf("asks instead"))

            withClue(outcome.summary) {
                outcome.status shouldBe ActionStatus.SUCCEEDED
                outcome.summary shouldContain "Left in the basket"
                orders shouldBe 0
            }
        }

    @Test
    fun `a basket that shows no number and holds something is left alone`() =
        runBlocking<Unit> {
            val (outcome, _) = visit(habits = setOf("no number", "holds something"))

            withClue(outcome.summary) { outcome.summary shouldContain "nothing says whether the basket is empty" }
        }

    @Test
    fun `nothing is ordered where a button buys at once or stands where the code would be applied`() =
        runBlocking<Unit> {
            for (habit in listOf("buys at once", "no apply")) {
                val (outcome, orders) = visit(habits = setOf(habit))
                withClue("$habit: ${outcome.summary}") {
                    outcome.status shouldBe ActionStatus.SUCCEEDED
                    orders shouldBe 0
                }
            }
        }

    private companion object {
        const val SIDE_BY_SIDE = 4
        val MISTAKES =
            listOf(
                "number stays" to "the number on the basket",
                "adds two" to "was added once, but the basket holds 2 of it",
                "loses one" to "'Kettle' was added, but the basket does not show it",
                "other price" to "'Kettle' costs 75 in the shop and 76 in the basket",
                "sum is late" to "but says",
                "other tax" to "8% of",
                "delivery forgotten" to "but 'Subtotal",
                "plus is two" to "one press of '+' turns 1 of 'Blue mug' into 3",
                "sells too many" to "the basket takes 4 of 'Blue mug', although the shop says it has 3",
                "goes below one" to "'−' beside 'Blue mug' leaves 0 of it in the basket",
                "takes odd numbers" to "the basket takes -1 of 'Blue mug' and counts with it",
                "takes out the last" to "taking out 'Tea pot of glass' took out 'Kettle' instead",
                "any code" to "the unknown code 'PETEKNOCODE' changed the total",
                "says nothing" to "is answered with no word",
                "forgets" to "is empty after the page is loaded again",
                "sells what is gone" to "'Old lamp' can be put into the basket, although the shop says it is sold out",
                "empty costs" to "an empty basket costs 15",
                "free above" to "an order of exactly 100 pays 15 for delivery",
            )
    }
}
