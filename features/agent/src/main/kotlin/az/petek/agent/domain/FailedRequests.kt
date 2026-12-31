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

package az.petek.agent.domain

import az.petek.browser.domain.OwnNetwork
import az.petek.browser.domain.PageHealth

/**
 * Which of the requests a page sent the site and that failed ([PageHealth.failedRequests], `GET /api/x -> 500`) are worth
 * a word beside a tester's action: each once, the first [MAX_REQUESTS].
 */
object FailedRequests {
    private const val MAX_REQUESTS = 5
    private const val ARROW = " -> "

    /** Not the site's silence: the browser gave the request up itself, or the tester's own proxy refused it. */
    private val NOT_THE_SITE = listOf("ERR_ABORTED", "ERR_BLOCKED_BY_CLIENT")
    private val READING = setOf("GET", "HEAD", "OPTIONS")
    private const val TOO_MANY_REQUESTS = 429

    /** The requests the site itself broke on (status 500 or more). */
    fun serverErrors(requests: List<String>): List<String> = first(requests.filter { (status(it) ?: 0) >= 500 })

    /** [serverErrors] and the requests that got no answer at all (`net::ERR_NETWORK_CHANGED`). */
    fun brokenOff(requests: List<String>): List<String> = first(requests.filter { (status(it) ?: 0) >= 500 || unanswered(it) })

    /**
     * [brokenOff] and the writes the site turned down (`POST /order -> 422`): what a step that failed is explained with. A
     * read that was refused (a missing icon) is left out, and so is `429`, which is told on its own.
     */
    fun explaining(requests: List<String>): List<String> =
        first(
            requests.filter { request ->
                val status = status(request)
                when {
                    status == null -> unanswered(request)
                    status == TOO_MANY_REQUESTS -> false
                    else -> status >= 500 || request.substringBefore(' ') !in READING
                }
            },
        )

    private fun first(requests: List<String>) = requests.distinct().take(MAX_REQUESTS)

    private fun status(request: String): Int? = request.substringAfterLast(ARROW, "").toIntOrNull()

    private fun unanswered(request: String): Boolean =
        status(request) == null && NOT_THE_SITE.none { it in request } && !OwnNetwork.keptAway(request)
}
