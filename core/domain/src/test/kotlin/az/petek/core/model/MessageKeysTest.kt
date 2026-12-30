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

package az.petek.core.model

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test

class MessageKeysTest {
    @Test
    fun `addresses, line numbers, cache busters and one-time tokens do not tell two messages apart`() {
        listOf(
            "Bad handler (https://site.test/app.js?v=17:3:4)" to "Bad handler (https://site.test/app.js?v=18:99:1)",
            "x is undefined at https://site.test/app.js:3:4" to "x is undefined at https://site.test/app.js:77",
            "x is undefined at /app.js line 4" to "x is undefined at /app.js line 91",
            "GET /api/items/12 -> 404" to "GET /api/items/7431 -> 404",
            "Failed (https://site.test/users/5f0c1a52-1111-4222-8333-944455556666#a)" to "Failed (https://site.test/users/12#b)",
            "Refused: \"script-src 'self' 'nonce-aGk3Zm9v'\", hash ('sha256-abc+/123=')" to
                "Refused: \"script-src 'self' 'nonce-eTk0YmFy'\", hash ('sha256-xyz456=')",
            "Slow after 3012 ms at 1766966400123" to "Slow after 40ms at 1766966499999".replace("40ms", "40 ms"),
            "Two\n  lines" to "Two lines",
        ).forEach { (a, b) -> withClue("$a | $b") { MessageKeys.of(a) shouldBe MessageKeys.of(b) } }
    }

    @Test
    fun `another request, answer, file, host or error number is another message`() {
        listOf(
            "GET /api/a -> 403" to "GET /api/b -> 403",
            "GET /api/a -> 403" to "GET /api/a -> 500",
            "GET /api/a -> 403" to "POST /api/a -> 403",
            "x is undefined (https://site.test/a.js:1:2)" to "x is undefined (https://site.test/b.js:1:2)",
            "Failed (http://localhost:3001/x)" to "Failed (http://localhost:3002/x)",
            "Minified error #418" to "Minified error #423",
            "answered with a status of 403 ()" to "answered with a status of 404 ()",
        ).forEach { (a, b) -> withClue("$a | $b") { MessageKeys.of(a) shouldNotBe MessageKeys.of(b) } }
    }
}
