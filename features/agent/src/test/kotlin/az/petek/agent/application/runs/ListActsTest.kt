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

import az.petek.browser.domain.ListLink
import az.petek.browser.domain.ListRow
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ListActsTest {
    private fun opened(
        here: String,
        vararg links: Pair<String, String>,
    ): String? {
        val rows =
            links.map { (text, address) ->
                ListRow(address, "$text Night job", leaves = listOf(text), links = listOf(ListLink("a", text, address)))
            }
        return ListActs.opening(rows, here)?.second?.address
    }

    @Test
    fun `a link that may do something to its row is never opened`() {
        val acting =
            listOf(
                "/jobs/trigger?id=7",
                "/jobs/trigger/7",
                "/jobs/7/trigger",
                "/jobs/promote?id=7",
                "/jobs/approve?job_id=7",
                "/jobs?trigger=7",
            )
        for (address in acting) {
            withClue(address) {
                opened(
                    "/jobs",
                    address.substringAfterLast("jobs").trim('/', '?').substringBefore('?') to address,
                ) shouldBe
                    null
            }
        }
        opened("/jobs", "Trigger" to "/jobs/trigger?id=7", "Trigger" to "/jobs/trigger?id=8", "Promote" to "/jobs/promote?id=9") shouldBe
            null
    }

    @Test
    fun `the page of a thing is opened`() {
        for (address in listOf("/jobs/7", "/job/7", "/jobs/view?id=7", "/jobs/nightly", "/jobs/7/details")) {
            withClue(address) { opened("/jobs", "Nightly" to address) shouldBe address }
        }
    }
}
