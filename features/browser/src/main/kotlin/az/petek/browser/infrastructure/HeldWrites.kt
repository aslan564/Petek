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

import com.microsoft.playwright.BrowserContext
import com.microsoft.playwright.Request
import com.microsoft.playwright.Route
import java.util.function.Consumer

/**
 * Keeps everything the pages of [context] would write in the browser while a button is pressed only to see what it opens
 * ([PlaywrightBrowserSession.lookBehind]). Reading passes: GET, HEAD, OPTIONS, and a GraphQL query, which is sent as a POST.
 * Session thread only.
 */
internal class HeldWrites(
    private val context: BrowserContext,
) {
    private val stopped = mutableListOf<String>()
    private val handler =
        Consumer<Route> { route ->
            val request = route.request()
            when {
                reads(request) -> {
                    route.fallback()
                }

                else -> {
                    stopped += "${request.method()} ${SiteOrigins.addressOf(request.url())}"
                    // A page that would open by a post stays where it is instead of showing the browser's error page.
                    if (request.isNavigationRequest) {
                        route.fulfill(Route.FulfillOptions().setStatus(NO_CONTENT))
                    } else {
                        route.abort(BLOCKED_BY_CLIENT)
                    }
                }
            }
        }

    fun hold() = context.route(EVERYTHING, handler)

    /** Lets writes through again; what was stopped meanwhile. */
    fun release(): List<String> {
        context.unroute(EVERYTHING, handler)
        return stopped.toList()
    }

    private fun reads(request: Request): Boolean =
        request.method().uppercase() in READING ||
            (request.method() == "POST" && runCatching { request.postData() }.getOrNull()?.let(::isGraphQlQuery) == true)

    internal companion object {
        private const val EVERYTHING = "**/*"
        private const val NO_CONTENT = 204
        private const val BLOCKED_BY_CLIENT = "blockedbyclient"
        private val READING = setOf("GET", "HEAD", "OPTIONS")
        private val QUERY = Regex("\"query\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
        private val WRITES = Regex("\\b(mutation|subscription)\\b")

        /** Whether [body] asks a GraphQL service for data and nothing in it could change any. */
        fun isGraphQlQuery(body: String): Boolean {
            val queries = QUERY.findAll(body).map { it.groupValues[1] }.toList()
            return queries.isNotEmpty() && !WRITES.containsMatchIn(body)
        }
    }
}
