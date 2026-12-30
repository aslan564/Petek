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

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ReadingBodiesTest {
    @Test
    fun `only a body that asks and says nothing else is a question by itself`() {
        listOf("""{"page":1,"sort":"name"}""", """{"filter":{"status":"open"},"limit":20}""", "q=mug&page=2")
            .forEach { withClue(it) { ReadingBodies.asks(it) shouldBe true } }
        listOf(
            "",
            "{}",
            "[]",
            "x",
            """{"status":"online"}""",
            """{"token":"a"}""",
            """{"page":1,"title":"Draft"}""",
            """{"query":"delete everything"}""",
            """{"from":"AZ21","to":"AZ22"}""",
            """{"order":{"product":5,"qty":1},"page":1}""",
            """{"query":{"name":"x","price":5}}""",
            """{"page":"/pricing"}""",
        ).forEach { withClue(it) { ReadingBodies.asks(it) shouldBe false } }
    }

    @Test
    fun `a question goes to an address that answers, not to one that keeps something`() {
        fun asks(
            name: String,
            body: String,
        ) = withClue("$name $body") { HeldWrites.isQuestion(name, body) }
        asks("POST https://portal.example/api/list", """{"page":2}""") shouldBe true
        asks("POST https://portal.example/graphql", """{"query":"mutation { markAllRead { ok } }"}""") shouldBe false
        asks("POST https://portal.example/api", """{"query":"mutation { markAllRead { ok } }"}""") shouldBe false
        asks("POST https://portal.example/graphql", """{"query":"markAllRead"}""") shouldBe false
        asks("POST https://portal.example/api/preferences", """{"pageSize":50}""") shouldBe false
        asks("POST https://portal.example/api/search-history", """{"search":"mug"}""") shouldBe false
        asks("POST https://portal.example/api/views", """{"page":2}""") shouldBe false
        asks("PUT https://portal.example/api/list", """{"page":2}""") shouldBe false
    }
}
