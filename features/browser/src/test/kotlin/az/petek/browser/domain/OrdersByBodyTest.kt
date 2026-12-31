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

package az.petek.browser.domain

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class OrdersByBodyTest {
    @Test
    fun `what makes or sends something is told from what is only asked for with it`() {
        for (order in listOf(
            "createComment(input: {})",
            "commentCreate(body: 1)",
            "cardAddMember (id: 3)",
            "sendInvites(to: 4)",
            "add(x: 1)",
            "card_add_member(id: 3)",
            "createcomment(x: 1)",
            "insert_comments_one(x: 1)",
            "sendinvite(x: 1)",
        )) {
            withClue(order) { OrdersByBody.makes("mutation { $order { id } }") shouldBe true }
        }
        for (field in listOf(
            "comments(first: 10)",
            "addresses(first: 1)",
            "createdAt(format: 1)",
            "sharedWith",
            "created(at: 1)",
            "additional(x: 1)",
            "updateBoard(id: 3)",
        )) {
            withClue(field) { OrdersByBody.makes("mutation { updateBoard(id: 3) { $field { id } } }") shouldBe false }
        }
    }

    @Test
    fun `an order that a form sends is read like any other`() {
        val body = "query=mutation+AddNote%7BcreateComment%28cardId%3A%227%22%29%7Bid%7D%7D"
        OrdersByBody.makes(body) shouldBe true
        OrdersByBody.nameOf(body) shouldBe "AddNote"
    }

    @Test
    fun `an order after a fragment is one, however its lines are broken`() {
        val body = """{"query":"fragment F on Card {\n id\n}\n\nmutation DropCard {\ncreateNote(x: 1) { id } }"}"""
        OrdersByBody.makes(body) shouldBe true
        OrdersByBody.nameOf(body) shouldBe "DropCard"
    }

    @Test
    fun `an address that takes all orders is known by its name`() {
        listOf("/graphql", "/api/GraphQL", "/graphql-api", "/rpc").forEach { withClue(it) { OrdersByBody.takesAll(it) shouldBe true } }
        listOf("/api/boards", "/graphs").forEach { withClue(it) { OrdersByBody.takesAll(it) shouldBe false } }
    }
}
