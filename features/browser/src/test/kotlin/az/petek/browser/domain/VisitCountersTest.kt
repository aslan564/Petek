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

class VisitCountersTest {
    @Test
    fun `only an address that ends as a counter counts visits`() {
        for (counter in listOf("/analytics", "POST https://site.test/analytics/events", "/g/collect", "/web-vitals", "/rum/v1")) {
            withClue(counter) { VisitCounters.covers(counter) shouldBe true }
        }
        for (own in listOf("/analytics/reports/filter", "/api/metrics/search", "/track-orders/list", "/orders")) {
            withClue(own) { VisitCounters.covers(own) shouldBe false }
        }
    }

    @Test
    fun `an ordinary counter is told from the site's own business by its place`() {
        fun counts(
            address: String,
            page: String = "https://site.test/orders?state=open",
        ) = VisitCounters.probablyCovers("POST $address", page)
        for (counter in listOf(
            "https://counter.example/track/",
            "https://counter.example/api/7/envelope/",
            "https://site.test/collect",
            "https://site.test/api/track",
            "https://site.test/_insights/speed/vitals",
            "https://site.test/_insights/vitals",
            "https://site.test/api/metrics",
            "https://site.test/api/event",
            "https://site.test/e/",
            "https://site.test/analytics/events",
        )) {
            withClue(counter) { counts(counter) shouldBe true }
        }
        for (own in listOf(
            "https://site.test/analytics/reports/filter",
            "https://site.test/api/metrics/search",
            "https://site.test/orders/7/track",
            "https://site.test/api/orders",
            "https://counter.example/orders",
        )) {
            withClue(own) { counts(own) shouldBe false }
        }
        counts("https://site.test/api/events", "https://site.test/events") shouldBe false
        counts("https://api.site.test/events", "https://site.test/events?kind=open") shouldBe false
    }
}
