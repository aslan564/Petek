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

package az.petek.explorer.application

import az.petek.browser.domain.HttpProbeResult
import az.petek.explorer.domain.RobotsRules
import az.petek.explorer.domain.UrlPatterns
import java.net.URI

/** Nobody can tell what the site closes to automated visitors. */
internal class RobotsUnknownException(
    what: String,
) : Exception(what)

/** Reads a site's robots.txt with [ask] (null: no answer), following it on the site itself when it moved. */
internal class RobotsFileReader(
    private val isOfTheSite: (URI) -> Boolean,
    private val ask: suspend (URI) -> HttpProbeResult?,
) {
    suspend fun rules(first: URI): RobotsRules {
        var file = first
        repeat(MAX_REDIRECTS + 1) {
            val answer =
                ask(file) ?: ask(file)
                    ?: throw RobotsUnknownException("${UrlPatterns.display(file)} cannot be read")
            when (answer.status) {
                OK -> {
                    return RobotsRules.parse(answer.body)
                }

                in CLIENT_ERRORS -> {
                    return RobotsRules.NONE
                }

                in REDIRECTS -> {
                    file = answer.location?.let { UrlPatterns.resolve(file, it) }?.takeIf(isOfTheSite)
                        ?: throw RobotsUnknownException("${UrlPatterns.display(file)} sends to no address of this site")
                }

                else -> {
                    throw RobotsUnknownException("${UrlPatterns.display(file)} answers HTTP ${answer.status}")
                }
            }
        }
        throw RobotsUnknownException("${UrlPatterns.display(first)} needs more than $MAX_REDIRECTS redirects")
    }

    private companion object {
        const val OK = 200
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
        val CLIENT_ERRORS = 400..499

        /** How often `robots.txt` may send on, as RFC 9309 asks. */
        const val MAX_REDIRECTS = 5
    }
}
