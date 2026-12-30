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

/** Which things a held request names, as far as its query or body says. */
class NamedIdsTest {
    private val one = "3f2504e0-4f89-41d3-9a0c-0305e82c3301"
    private val other = "3f2504e0-4f89-41d3-9a0c-0305e82c3302"

    @Test
    fun `numbers given as ids and long ids anywhere are told`() {
        val said =
            mapOf(
                "ids=4,5" to setOf("4", "5"),
                "id=4&page=2" to setOf("4"),
                """{"id": 3, "size": 9}""" to setOf("3"),
                """{"ids": [3, "4"], "count": 12}""" to setOf("3", "4"),
                """{"variables":{"input":{"budget":417},"idToUpdate":"$one"}}""" to setOf(one),
                """{"boardId": 3, "person_ids": ["ann", 7]}""" to setOf("3", "ann", "7"),
                "project_id=4&userId=ann" to setOf("4", "ann"),
                "ids%5B%5D=4&ids%5B%5D=5" to setOf("4", "5"),
                """{"body":"{\"boardId\":\"b-9\"}"}""" to setOf("b-9"),
                """{"where":"$one","owner":"${other.uppercase()}"}""" to setOf(one, other),
            )
        for ((text, ids) in said) withClue(text) { NamedIds.of(text) shouldBe ids }
    }

    @Test
    fun `a body too long to be read to its end is told as such`() {
        NamedIds.readsWhole("id=4") shouldBe true
        NamedIds.readsWhole("x".repeat(70_000)) shouldBe false
    }

    @Test
    fun `other numbers and words are not`() {
        for (text in listOf(
            "",
            "page=2",
            """{"width":300,"paid":7}""",
            """{"name":"id 7"}""",
            "name=Tea&budget=417",
            """{"id":null,"valid":"yes"}""",
        )) {
            withClue(text) { NamedIds.of(text) shouldBe emptySet() }
        }
    }
}
