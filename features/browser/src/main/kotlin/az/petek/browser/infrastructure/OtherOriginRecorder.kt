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

import az.petek.browser.domain.ErrorElsewhere
import az.petek.core.time.HarnessTimestamp

/**
 * The page's own calls (`fetch`, XHR) to origins that are not the [site]'s: which origins, and the errors they answered
 * with. They say nothing about the site by themselves; they are kept so that a run can name an API nobody declared.
 * Only the latest [capacity] errors and the first [capacity] origins are kept. Thread-safe.
 */
internal class OtherOriginRecorder(
    private val site: SiteOrigins,
    private val capacity: Int = DEFAULT_CAPACITY,
) {
    private val lock = Any()
    private val calls = LinkedHashMap<String, Int>()
    private val errors = ArrayDeque<Pair<HarnessTimestamp, ErrorElsewhere>>()

    fun called(url: String) {
        if (site.place(url) != null) return
        val origin = SiteOrigins.nameOf(url)?.takeIf(::isWeb) ?: return
        synchronized(lock) { if (origin in calls || calls.size < capacity) calls.merge(origin, 1, Int::plus) }
    }

    fun answered(
        method: String,
        url: String,
        status: Int,
        at: HarnessTimestamp,
    ) {
        if (status < FIRST_ERROR || site.place(url) != null) return
        val address = SiteOrigins.addressOf(url)?.takeIf(::isWeb) ?: return
        synchronized(lock) {
            errors.addLast(at to ErrorElsewhere(method.uppercase(), address, status))
            while (errors.size > capacity) errors.removeFirst()
        }
    }

    /** The most called origin first; equally called ones in the order they were first called. */
    fun origins(): List<String> = synchronized(lock) { calls.entries.sortedByDescending { it.value }.map { it.key } }

    fun errorsSince(since: HarnessTimestamp): List<ErrorElsewhere> =
        synchronized(lock) { errors.filter { it.first.monotonicNanos >= since.monotonicNanos }.map { it.second } }

    private fun isWeb(address: String): Boolean = address.startsWith("http://") || address.startsWith("https://")

    private companion object {
        const val DEFAULT_CAPACITY = 200
        const val FIRST_ERROR = 400
    }
}
