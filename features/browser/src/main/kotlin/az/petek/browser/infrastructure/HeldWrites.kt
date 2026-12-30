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
import com.microsoft.playwright.Page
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
    /** Writes that pass all the same, as `POST https://site.example/search`. */
    private val passing: Set<String> = emptySet(),
) {
    private val stopped = mutableListOf<String>()
    private val handler =
        Consumer<Route> { route ->
            val request = route.request()
            when {
                reads(request) || nameOf(request) in passing -> {
                    route.fallback()
                }

                else -> {
                    stopped += nameOf(request)
                    // A page that would open by a post stays where it is instead of showing the browser's error page.
                    if (request.isNavigationRequest) {
                        route.fulfill(Route.FulfillOptions().setStatus(NO_CONTENT))
                    } else {
                        route.abort(BLOCKED_BY_CLIENT)
                    }
                }
            }
        }

    private val tabs = context.pages().toSet()

    fun hold() = context.route(EVERYTHING, handler)

    /** What was stopped since this was last asked. */
    fun take(): List<String> = stopped.toList().also { stopped.clear() }

    private fun nameOf(request: Request) = "${request.method()} ${SiteOrigins.addressOf(request.url())}"

    /** Also keeps [page], as it stands, from opening a WebSocket: what goes through one is seen by nobody here. */
    fun hold(page: Page) {
        hold()
        page.evaluate(NO_SOCKETS)
    }

    /** Notes the sockets [page] wanted and closes the tabs that were opened meanwhile, before the page is left. */
    fun endOn(page: Page) {
        (runCatching { page.evaluate(SOCKETS) }.getOrNull() as? List<*>).orEmpty().forEach { stopped += "WEBSOCKET $it" }
        context.pages().filterNot { it in tabs }.forEach { it.close() }
    }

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
        private const val NO_SOCKETS =
            "() => { const wanted = window.__petekSockets = []; window.WebSocket = class { constructor(url) { " +
                "wanted.push(String(url).split('?')[0]); throw new DOMException('not opened', 'SecurityError'); } }; }"
        private const val SOCKETS = "() => window.__petekSockets || []"
        private const val BLOCKED_BY_CLIENT = "blockedbyclient"
        private val READING = setOf("GET", "HEAD", "OPTIONS")

        // Only the start: a pattern over the whole text runs out of stack on a long query. What a search field sends as its
        // "query" is a word, GraphQL's opens a brace or says that it is a query.
        private val QUERY = Regex("\"query\"\\s*:\\s*\"(?:\\s|\\\\[nrt])*(?:\\{|(?:query|fragment)\\b)")
        private val WRITES = Regex("\\b(mutation|subscription)\\b")

        /** Whether [body] asks a GraphQL service for data and nothing in it could change any. */
        fun isGraphQlQuery(body: String): Boolean {
            val start = QUERY.find(body) ?: return false
            return body.indexOf('{', start.range.last) >= 0 && !WRITES.containsMatchIn(body)
        }
    }
}
