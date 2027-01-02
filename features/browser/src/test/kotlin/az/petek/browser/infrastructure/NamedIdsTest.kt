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

/** Which things a held request may name, as far as its query or body says. */
class NamedIdsTest {
    private val one = "3f2504e0-4f89-41d3-9a0c-0305e82c3301"
    private val other = "3f2504e0-4f89-41d3-9a0c-0305e82c3302"

    @Test
    fun `whatever may be an id is told, wherever it stands`() {
        val said =
            mapOf(
                "ids=4,5" to setOf("4", "5"),
                "ids%5B%5D=4&ids%5B%5D=5" to setOf("4", "5"),
                "record%5B77%5D%5Btitle%5D=Tea" to setOf("77"),
                "project_id=4&userId=ann" to setOf("4", "ann"),
                """{"ids": [3, "4"], "size": 12}""" to setOf("3", "4", "12"),
                """{"boardId": 3, "person_ids": ["ann", 7]}""" to setOf("3", "ann", "7"),
                """["77","new title"]""" to setOf("77"),
                """["clx1a2b3c4d5e6f7g8h9i0jk"]""" to setOf("clx1a2b3c4d5e6f7g8h9i0jk"),
                """{"record":"rec_77"}""" to setOf("rec_77"),
                """{"77":{"title":"Tea"}}""" to setOf("77"),
                """{"body":"{\"boardId\":\"b-9\"}"}""" to setOf("b-9"),
                """[{"op":"replace","path":"/rows/77/title","value":"Tea"}]""" to setOf("77"),
                "data=%7B%22id%22%3A77%2C%22note%22%3A%22Acme+(old)%22%7D" to setOf("77"),
                """{"record":"acme-ltd","value":"Tea"}""" to setOf("acme-ltd"),
                """{"row":"ann@example.com"}""" to setOf("ann@example.com"),
                """{"query":"mutation M(${'$'}id: ID!) { update(id: ${'$'}id) { id } drop(cardId: 77) { id } }"}""" to setOf("77"),
                """{"variables":{"idToUpdate":"$one"}}""" to setOf(one),
                """{"where":"of $one","owner":"${other.uppercase()}"}""" to setOf(one, other),
            )
        for ((text, ids) in said) withClue(text) { NamedIds.of(text) shouldBe ids }
    }

    @Test
    fun `words, days and nothing are no ids`() {
        for (text in listOf(
            "",
            "name=Tea",
            """{"id":null,"valid":"yes","position":0}""",
            """{"at":"2026-12-30T10:00:00Z","name":"No 7","address1":""}""",
        )) {
            withClue(text) { NamedIds.of(text) shouldBe emptySet() }
        }
    }

    @Test
    fun `what cannot be read to its end is not taken for understood`() {
        val multipart = "--x\r\nContent-Disposition: form-data; name=\"record_id\"\r\n\r\n77\r\n--x--"
        for (text in listOf(
            multipart,
            "plain words",
            "{\"id\": 3",
            """{"payload":"{board:77}"}""",
            "a=" + "x".repeat(70_000),
            "[".repeat(60_000),
        )) {
            withClue(text.take(40)) { NamedIds.of(text) shouldBe null }
        }
    }
}
