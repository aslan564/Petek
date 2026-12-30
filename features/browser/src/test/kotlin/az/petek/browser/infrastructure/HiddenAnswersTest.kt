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

package az.petek.browser.infrastructure

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test

/** The browser's log tells a call, its status and its failure in any order. */
class HiddenAnswersTest {
    private val found = mutableListOf<String>()
    private val answers = HiddenAnswers(capacity = 3) { method, url, status -> found += "$method $url -> $status" }

    private fun sent(id: String) = answers.sent(id, "POST", "https://api.test/$id", "Fetch")

    @Test
    fun `an answer is found in every order of the events, once`() {
        val events =
            listOf<(String) -> Unit>(::sent, { answers.answered(it, 500) }, { answers.failed(it, byCors = true) })
        val orders =
            listOf(listOf(0, 1, 2), listOf(0, 2, 1), listOf(1, 0, 2), listOf(1, 2, 0), listOf(2, 0, 1), listOf(2, 1, 0))
        orders.forEachIndexed { index, order -> order.forEach { events[it]("r$index") } }

        found shouldContainExactly orders.indices.map { "POST https://api.test/r$it -> 500" }
    }

    @Test
    fun `an answer the page read and a call that never got one are not hidden`() {
        sent("read")
        answers.answered("read", 500)
        answers.finished("read")
        sent("lost")
        answers.failed("lost", byCors = false)

        found.shouldBeEmpty()
    }

    @Test
    fun `a preflight counts only when it was refused, and a page's own OPTIONS call is no preflight`() {
        answers.sent("ok", "OPTIONS", "https://api.test/a", "Preflight")
        answers.answered("ok", 204)
        answers.sent("no", "OPTIONS", "https://api.test/b", "Other")
        answers.answered("no", 429)
        answers.sent("own", "OPTIONS", "https://api.test/c", "Fetch")
        answers.answered("own", 429)

        found shouldContainExactly listOf("OPTIONS https://api.test/b -> 429")
    }

    @Test
    fun `only the latest calls are remembered`() {
        (1..4).forEach { sent("r$it") }
        listOf("r4", "r1").forEach {
            answers.answered(it, 500)
            answers.failed(it, byCors = true)
        }

        found shouldContainExactly listOf("POST https://api.test/r4 -> 500")
    }

    @Test
    fun `the status of a refused preflight counts also when it comes after the preflight's end`() {
        answers.sent("late", "OPTIONS", "https://api.test/a", "Preflight")
        answers.finished("late")
        answers.answered("late", 429)
        answers.sent("broken", "OPTIONS", "https://api.test/b", "Preflight")
        answers.failed("broken", byCors = false)
        answers.answered("broken", 503)

        found shouldContainExactly listOf("OPTIONS https://api.test/a -> 429", "OPTIONS https://api.test/b -> 503")
    }
}
