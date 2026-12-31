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
        listOf(
            """{"page":1,"sort":"name"}""",
            """{"filter":{"status":"open"},"limit":20}""",
            """{"page":1,"sort":{"createdAt":"desc"}}""",
            """{"sorting":[{"id":"name","desc":true}]}""",
            """{"page":1,"search":{"value":""}}""",
            "q=mug&page=2",
            """{"page":1,"search":{"value":"mug","regex":false}}""",
            """{"orderBy":{"field":"name","dir":"asc"}}""",
        ).forEach { withClue(it) { ReadingBodies.asks(it) shouldBe true } }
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
            """{"sort":[{"id":5,"position":1},{"id":9,"position":2}]}""",
            """{"sort":{"taskId":5,"position":2}}""",
            """{"sort":[{"id":"b7f"},{"id":"a1c"}]}""",
            """{"sort":["task-9","task-5"]}""",
            """{"sort":{"id":"b7f","pinned":true}}""",
            """{"sort":{"id":"b7f","position":-1}}""",
            """{"sort":[{"id":"b7f","first":true}]}""",
            """{"search":{"name":"Cheap flats","notifyDaily":true}}""",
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
        asks("POST https://portal.example/api/events/search", """{"page":2}""") shouldBe true
        asks("POST https://portal.example/api.php?action=save_order", """{"pageSize":50}""") shouldBe false
        asks("POST https://portal.example/api/grid/saveSort", """{"sort":"name"}""") shouldBe false
        asks("POST https://portal.example/api/notifications/mark-read", """{"filter":{"unread":true}}""") shouldBe false
        for (path in listOf(
            "preferences/filter",
            "views/5/filter",
            "history/search",
            "track/search",
            "list?action=save_order",
            "a.php?action=save_order&back=/list",
        )) {
            asks("POST https://portal.example/api/$path", """{"pageSize":50}""") shouldBe false
        }
        for (query in listOf("action=log", "r=site%2Flog", "r=grid%2Fsave", "action=store&nonce=ab1")) {
            asks("POST https://portal.example/api.php?$query", """{"page":2}""") shouldBe false
        }
        asks("POST https://portal.example/api/tasks/reorder", """{"sort":"name"}""") shouldBe false
        asks("POST https://portal.example/api/store/products", """{"page":1,"limit":24}""") shouldBe true
        asks("PUT https://portal.example/api/list", """{"page":2}""") shouldBe false
    }
}
