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

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

class RouteAnsweringTest {
    @Test
    fun `a page that goes deeper than the stack once is answered again`() {
        runBlocking {
            val rounds = AtomicInteger()
            val again = CompletableDeferred<Boolean>()
            val answering =
                RouteAnswering {
                    if (rounds.incrementAndGet() == 1) throw StackOverflowError()
                    again.complete(true)
                }
            answering.start()
            try {
                withTimeoutOrNull(10.seconds) { again.await() } shouldBe true
            } finally {
                answering.stop()
            }
        }
    }
}
