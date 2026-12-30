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

package az.petek.app.diagnostics

import az.petek.core.error.PetekException
import az.petek.explorer.domain.RobotsRules
import java.net.URI

/**
 * Reads what a site's `robots.txt` asks of automated visitors, before a run writes to a site that is open for testing
 * but not the caller's. A file that moved is read where it went, on another host too, up to [MAX_REDIRECTS] times. No such
 * file (`4xx`) asks nothing; a file that cannot be read now stops the run, since what it closes is not known (RFC 9309,
 * section 2.3.1).
 */
internal class RobotsFile(
    private val http: HttpProbe,
) {
    suspend fun rules(target: URI): RobotsRules {
        var file = target.resolve("/robots.txt")
        repeat(MAX_REDIRECTS + 1) {
            val answer =
                when (val got = http.get(file)) {
                    is HttpCheck.Unreachable -> unknown("$file cannot be read (${got.error})")
                    is HttpCheck.Answered -> got
                }
            when {
                answer.status == OK -> return RobotsRules.parse(answer.bodyStart)
                answer.status in CLIENT_ERRORS -> return RobotsRules.NONE
                answer.isRedirect -> file = next(file, answer) ?: unknown("$file answers HTTP ${answer.status} without a usable address")
                else -> unknown("$file answers HTTP ${answer.status}")
            }
        }
        unknown("${target.resolve("/robots.txt")} needs more than $MAX_REDIRECTS redirects")
    }

    private fun next(
        from: URI,
        answer: HttpCheck.Answered,
    ): URI? =
        try {
            answer.location?.let { from.resolve(it.trim()) }?.takeIf { it.scheme?.lowercase() in WEB && it.host != null }
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun unknown(what: String): Nothing =
        throw PetekException("$what, so it is not known which pages it closes to automated visitors.")

    companion object {
        /** How much of the file is read: what RFC 9309 asks a crawler to read at least. */
        const val MAX_BYTES = 512 * 1024

        private const val OK = 200
        private const val MAX_REDIRECTS = 5
        private val CLIENT_ERRORS = 400..499
        private val WEB = setOf("http", "https")
    }
}
