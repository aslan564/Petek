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

/** Addresses that only count visits: what is sent there says what the visitor did, and no page shows it. */
object VisitCounters {
    /** Only what ends there counts: `/analytics/reports/7/approve` and `/api/metrics/search` are the site's own business. */
    private val COUNTER =
        Regex(
            "/(track-?_?events?|analytics|telemetry|beacon|page-?_?views?|web-?vitals|[gjr]/collect|rum)" +
                "(/(events?|track|collect|batch|page-?_?views?|vitals|v\\d+))*/?$",
            RegexOption.IGNORE_CASE,
        )

    /** Whether [address], a path or a whole address without its query, is such a counter's. */
    fun covers(address: String): Boolean = COUNTER.containsMatchIn(address)

    /** What the last part of a counter's address is called where nothing else tells what it is. */
    private val LAST = Regex("track|collect|vitals|metrics|events?|envelope|beacon|e", RegexOption.IGNORE_CASE)

    /** Right under the root, under `/api`, or anywhere under a part of the host's own (`/_insights/vitals`). */
    private val PLACE = Regex("(?:/api)?|/_[^/]+(?:/[^/]+)*", RegexOption.IGNORE_CASE)
    private val ORIGIN = Regex("[a-z]+://[^/]*", RegexOption.IGNORE_CASE)

    /**
     * Whether [address] (`POST https://counter.example/track`), sent by the site's [page], most likely only counts visits: wider
     * than [covers], for what was held back and is not missed. On a page of events `/api/events` is the site's own business.
     */
    fun probablyCovers(
        address: String,
        page: String,
    ): Boolean {
        if (covers(address)) return true
        val origin = ORIGIN.find(address)?.value ?: return false
        val path = address.substringAfter(origin).substringBefore('?').trimEnd('/')
        val last = path.substringAfterLast('/')
        if (!LAST.matches(last)) return false
        val shown = ORIGIN.replaceFirst(page, "").substringBefore('?').split('/', '#', '-', '_', '.')
        if (shown.any { it.removeSuffix("s").equals(last.removeSuffix("s"), ignoreCase = true) }) return false
        return !origin.equals(ORIGIN.find(page)?.value, ignoreCase = true) || PLACE.matches(path.substringBeforeLast('/'))
    }
}
