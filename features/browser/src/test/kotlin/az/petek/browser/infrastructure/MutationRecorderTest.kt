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

import az.petek.browser.domain.ObservedMutation
import az.petek.core.time.HarnessTimestamp
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.net.URI
import java.time.Instant

class MutationRecorderTest {
    private fun at(nanos: Long) = HarnessTimestamp(Instant.EPOCH.plusNanos(nanos), nanos)

    private val start = at(0)

    private fun recorder(
        target: String = "https://staging.portal.test",
        capacity: Int = 500,
    ) = MutationRecorder(SiteOrigins(URI(target)), capacity)

    @Test
    fun `mutating requests to the target keep method path status and time`() {
        val recorder = recorder()

        recorder.responded("POST", "https://staging.portal.test/tickets/t2/approve", 303, at(5))
        recorder.responded("put", "https://staging.portal.test/api/tickets/t2", 200, at(6))
        recorder.responded("PATCH", "https://staging.portal.test/api/tickets/t2", 422, at(7))
        recorder.responded("DELETE", "https://staging.portal.test/api/tickets/t2", 409, at(8))

        recorder.since(start) shouldContainExactly
            listOf(
                ObservedMutation("POST", "/tickets/t2/approve", 303, at(5)),
                ObservedMutation("PUT", "/api/tickets/t2", 200, at(6)),
                ObservedMutation("PATCH", "/api/tickets/t2", 422, at(7)),
                ObservedMutation("DELETE", "/api/tickets/t2", 409, at(8)),
            )
    }

    @Test
    fun `reads and other methods are not mutations`() {
        val recorder = recorder()

        listOf("GET", "HEAD", "OPTIONS").forEach { recorder.responded(it, "https://staging.portal.test/tickets", 200, at(1)) }

        recorder.since(start).shouldBeEmpty()
    }

    @Test
    fun `requests to any other origin are ignored`() {
        val recorder = recorder()

        listOf(
            "https://analytics.example.test/collect",
            "https://api.staging.portal.test/tickets/t2/approve",
            "http://staging.portal.test/tickets/t2/approve",
            "https://staging.portal.test:8443/tickets/t2/approve",
            "not a url at all",
            "/relative/only",
        ).forEach { recorder.responded("POST", it, 200, at(1)) }

        recorder.since(start).shouldBeEmpty()
    }

    @Test
    fun `the origin compares hosts case-insensitively and default ports as explicit ones`() {
        val recorder = recorder("http://127.0.0.1:8080/app/")

        recorder.responded("POST", "http://127.0.0.1:8080/a", 201, at(1))
        recorder.responded("POST", "HTTP://127.0.0.1:8080/b", 201, at(2))
        val https = recorder("https://Portal.test")
        https.responded("POST", "https://portal.test:443/c", 200, at(3))

        recorder.since(start).map { it.path } shouldContainExactly listOf("/a", "/b")
        https.since(start).map { it.path } shouldContainExactly listOf("/c")
    }

    @Test
    fun `query strings and fragments never reach the recorded path`() {
        val recorder = recorder()

        recorder.responded("POST", "https://staging.portal.test/join?token=secret#top", 303, at(1))
        recorder.responded("POST", "https://staging.portal.test?x=1", 200, at(2))

        recorder.since(start).map { it.path } shouldContainExactly listOf("/join", "/")
    }

    @Test
    fun `since keeps the answers seen at or after the given harness time`() {
        val recorder = recorder()
        (1L..4L).forEach { recorder.responded("POST", "https://staging.portal.test/r$it", 200, at(it * 10)) }

        recorder.since(at(20)).map { it.path } shouldContainExactly listOf("/r2", "/r3", "/r4")
        recorder.since(at(41)).shouldBeEmpty()
        recorder.since(at(0)).map { it.path } shouldContainExactly listOf("/r1", "/r2", "/r3", "/r4")
    }

    @Test
    fun `only the latest mutations are kept`() {
        val recorder = recorder(capacity = 3)
        (1L..5L).forEach { recorder.responded("POST", "https://staging.portal.test/r$it", 200, at(it)) }

        recorder.since(start).map { it.path } shouldContainExactly listOf("/r3", "/r4", "/r5")
    }

    @Test
    fun `a target without a usable origin records nothing`() {
        val recorder = recorder("/relative")

        recorder.responded("POST", "https://staging.portal.test/x", 200, at(1))

        recorder.since(start).shouldBeEmpty()
    }

    @Test
    fun `what a request orders is kept where one address takes all orders`() {
        val recorder = recorder()
        recorder.responded("POST", "https://staging.portal.test/graphql", 200, at(1), "RenameBoard")
        recorder.since(at(0)).map { it.order } shouldBe listOf("RenameBoard")
    }

    @Test
    fun `capacity must be positive`() {
        shouldThrow<IllegalArgumentException> { recorder(capacity = 0) }.message shouldBe "capacity must be at least 1, was 0"
    }

    @Test
    fun `a mutation describes itself as method path and status`() {
        ObservedMutation("POST", "/tickets/t2/approve", 409, start).describe() shouldBe "POST /tickets/t2/approve -> 409"
    }

    @Test
    fun `a visit counter the site serves itself saves nothing of the visitor`() {
        val recorder = recorder()

        listOf("/__app/trackevents", "/api/analytics", "/telemetry/v1", "/track_event", "/g/collect").forEach {
            recorder.responded("POST", "https://staging.portal.test$it", 202, at(1))
        }
        recorder.responded("POST", "https://staging.portal.test/orders/tracking", 201, at(2))
        recorder.responded("POST", "https://staging.portal.test/collect", 201, at(3))

        recorder.since(start).map { it.path } shouldContainExactly listOf("/orders/tracking", "/collect")
    }

    @Test
    fun `what is done to a report about visits is the site's own, what only counts visits is not`() {
        val recorder = recorder()

        val counters = listOf("/api/analytics/events", "/analytics/collect", "/analytics/v2/batch/", "/web-vitals", "/rum", "/Beacon")
        counters.forEach { recorder.responded("POST", "https://staging.portal.test$it", 204, at(1)) }
        recorder.since(start).shouldBeEmpty()

        val writes = listOf("/analytics/reports/7/approve", "/analytics/reports", "/events", "/telemetry-settings", "/forum")
        writes.forEach { recorder.responded("POST", "https://staging.portal.test$it", 200, at(2)) }
        recorder.since(start).map { it.path } shouldContainExactly writes
    }
}
