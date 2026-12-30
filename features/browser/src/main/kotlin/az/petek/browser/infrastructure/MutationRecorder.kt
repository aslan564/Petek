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

/**
 * The mutating requests one session's page sent to the target and the answers it got, for
 * [PlaywrightBrowserSession.mutations]. The handlers (on the session thread) report every answer; only those of the
 * [site] (the target's origin and its declared API's) with a method in [ObservedMutation.METHODS] are kept. Anything else (third-party beacons, the
 * site's own visit counters, page loads, assets) is dropped here, so a race verdict never rests
 * on a request that did not go to the site under test.
 *
 * Paths are stored without query string and fragment, which may carry tokens. A page that posts in a loop cannot
 * exhaust memory: only the latest [capacity] mutations are kept, far more than one step makes. Thread-safe.
 */
internal class MutationRecorder(
    private val site: SiteOrigins,
    private val capacity: Int = DEFAULT_CAPACITY,
) {
    init {
        require(capacity >= 1) { "capacity must be at least 1, was $capacity" }
    }

    private val lock = Any()
    private val recorded = ArrayDeque<ObservedMutation>()

    /** One answer the page got; [url] is the request's absolute URL and [method] its HTTP method. */
    fun responded(
        method: String,
        url: String,
        status: Int,
        at: HarnessTimestamp,
    ) {
        val verb = method.uppercase()
        if (verb !in ObservedMutation.METHODS) return
        val place = site.place(url) ?: return
        if (TELEMETRY.containsMatchIn(place.path)) return
        val mutation = ObservedMutation(verb, place.path, status, at, place.origin)
        synchronized(lock) {
            recorded.addLast(mutation)
            while (recorded.size > capacity) recorded.removeFirst()
        }
    }

    /** The kept mutations seen at or after [since] (harness monotonic time), oldest first. */
    fun since(since: HarnessTimestamp): List<ObservedMutation> =
        synchronized(lock) { recorded.filter { it.at.monotonicNanos >= since.monotonicNanos } }

    private companion object {
        const val DEFAULT_CAPACITY = 500

        /**
         * The address of a visit counter a site serves itself: it says what the visitor did, not what the site saved. Only
         * what ends there counts: `/analytics/reports/7/approve` is the site's own business.
         */
        val TELEMETRY =
            Regex(
                "(?i)/(track-?_?events?|analytics|telemetry|beacon|page-?_?views?|web-?vitals|g/collect|rum)" +
                    "(/(events?|track|collect|batch|page-?_?views?|vitals|v\\d+))*/?$",
            )
    }
}
