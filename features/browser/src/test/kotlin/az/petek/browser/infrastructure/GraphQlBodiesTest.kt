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

class GraphQlBodiesTest {
    private fun asks(vararg bodies: String) = bodies.forEach { withClue(it.take(200)) { GraphQlBodies.onlyAsks(it) shouldBe true } }

    private fun changes(vararg bodies: String) = bodies.forEach { withClue(it.take(200)) { GraphQlBodies.onlyAsks(it) shouldBe false } }

    @Test
    fun `a query only asks, whatever its fields are called`() {
        asks(
            """{"operationName":"Vouchers","query":"query Vouchers { vouchers { id } }"}""",
            """{"query":"{ me { name } }"}""",
            """{"query":"fragment F on Card { id }\n\nquery Cards { cards { ...F mutations } }"}""",
            """{"query":"query Plan(${'$'}at: [Int!]! = [1], ${'$'}by: In = {a: \"}\"}) @live {\n\tsubscription { mutation: plan(at: ${'$'}at) }\n}"}""",
            """{"query":"# mutation\nquery A { a(text: \"\"\"x \" mutation {\"\"\") }","variables":{"text":"x\nmutation"}}""",
            """[{"query":"query A { a }"},{"query":"{ b }"}]""",
            """{"operation":"A","id":"7","query":"query A { a # mutation\r b }"}""",
            """{"query":"{ a(t: \"\"\"x \\\"\"\"\" b\"\"\") c(t: \"\"\"C:\\\\ \"\"\") }"}""",
        )
    }

    @Test
    fun `a change is seen wherever it stands in what is sent`() {
        changes(
            """[{"query":"query A { a }"},{"query":"mutation B { b }"}]""",
            """{"query":"fragment F on Card { id }\n\nmutation Drop { drop { ...F } }"}""",
            """{"query":"query A { a }\r\n\tsubscription B { b }"}""",
            """{"query":"query A { a }\u000a\u006dutation B { b }"}""",
            """{"query":"query A { a(x: \"{\") }mutation B { b }"}""",
            """{"query":"query A { a } # note\rmutation B { b }"}""",
            """{"query":"{ a(t: \"\"\"x \\\"\"\"\"b\"\"\") } mutation M { m(t: \"\"\"y \\\"\"\"\"c\"\"\") }"}""",
            """[{"query":"query A { a }"},{"operationName":"Drop","extensions":{"persistedQuery":{"sha256Hash":"ab"}}}]""",
            """{"operationName":"Drop","id":"hash","variables":{"query":"{ a }"}}""",
        )
    }

    @Test
    fun `what a form or a filter sends as its query is no question to a GraphQL service`() {
        changes(
            """{"title":"New ticket"}""",
            """{"name":"x","query":"shoes"}""",
            """{"name":"x","query":"query for shoes"}""",
            """{"name":"Mine","query":"{\"status\":\"open\"}"}""",
            """{"name":"Mine","query":"{status} = open"}""",
            """{"name":"Mine","query":"{status}"}""",
            """{"id":7,"query":"{status}"}""",
            """{"query":"{}"}""",
            """{"query":"query A { a"}""",
            """{"query":7}""",
            "[]",
            "query=%7Ba%7D",
            "",
        )
    }

    @Test
    fun `a change stored beside a question is one`() {
        changes(
            """{"query":"query Q { a }","then":"mutation Drop { drop }"}""",
            """{"query":"query Q { a }","mutation":"Drop"}""",
            """{"query":"query Q { a }","type":"mutation","document":"{ drop }"}""",
            """{"query":"query Q { a }","type":"MUTATION","document":"{ drop }"}""",
            """{"query":"query Q { a }","mutationText":"{ drop }"}""",
            """{"query":"query Q { a }","next":{"mutation":"drop { x }"}}""",
            """{"query":"query Q { a }","x":${"{\"a\":".repeat(1_500)}1${"}".repeat(1_500)}}""",
        )
    }

    @Test
    fun `a text that only sounds like a change is not surely GraphQL`() {
        val text = """{"projectId":"0f8fad5b-d9cb-469f-a165-70867728950e","userIds":[5],"note":"your subscription starts today"}"""
        GraphQlBodies.speaks("/api/invitations", text) shouldBe true
        GraphQlBodies.isSurely("/api/invitations", text) shouldBe false
        GraphQlBodies.isSurely("/graphql", "{}") shouldBe true
        GraphQlBodies.isSurely("/api", """{"query":"mutation AddCard { add }"}""") shouldBe true
    }

    @Test
    fun `a very long request is read like a short one`() {
        val fields = "field\\n".repeat(50_000)

        asks("""{"query": "query All { $fields }"}""", """{"query":"${"\\n".repeat(50_000)}{ a }"}""")
        changes("""{"query": "mutation Add { $fields }"}""", """{"query":"${"{a".repeat(50_000)}"}""", "[".repeat(100_000))
        GraphQlBodies.speaks("/api", """{"query":"${"\\n".repeat(50_000)}shoes"}""") shouldBe false
    }

    @Test
    fun `an address that is asked in GraphQL is known by its name or by what is sent there`() {
        GraphQlBodies.speaks("POST https://site.example/graphql", "{}") shouldBe true
        GraphQlBodies.speaks("/api", """{"query":"{ a }"}""") shouldBe true
        GraphQlBodies.speaks("/api", """{"query":"# c\nmutation AddCard { add }"}""") shouldBe true
        GraphQlBodies.speaks("/api", "query=%0Amutation+AddCard") shouldBe true
        GraphQlBodies.speaks("/api", "query=%6dutation%7Badd%7D") shouldBe true
        GraphQlBodies.speaks("/api", """{"query":"shoes"}""") shouldBe false
        GraphQlBodies.speaks("/api", """{"type":"subscription","page":1}""") shouldBe false
    }
}
