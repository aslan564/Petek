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
    /** Writes that pass all the same, as `POST https://site.example/search`, when they ask what one of [opening] asked. */
    private val passing: Set<String> = emptySet(),
    private val opening: List<SentWrite> = emptyList(),
) {
    private val stopped = mutableListOf<String>()

    /** From now on nothing is let out, not even a question: `GET /tasks/1/archive` changes something as well. */
    var everything = false
    private val handler =
        Consumer<Route> { route ->
            val request = route.request()
            when {
                !everything && (reads(request) || passes(request)) -> {
                    route.fallback()
                }

                else -> {
                    stopped += PageWrites.nameOf(request)
                    // A page that would open by a post stays where it is instead of showing the browser's error page.
                    if (request.isNavigationRequest) {
                        route.fulfill(Route.FulfillOptions().setStatus(NO_CONTENT))
                    } else {
                        route.abort(BLOCKED_BY_CLIENT)
                    }
                }
            }
        }

    private var sockets: HeldSockets? = null
    private val tabs = context.pages().toSet()

    fun hold() = context.route(EVERYTHING, handler)

    /** What was stopped since this was last asked. */
    fun take(): List<String> = stopped.toList().also { stopped.clear() }

    /** Keeps whatever [page] shows from opening a WebSocket; false when the browser cannot promise that. */
    fun holdSockets(page: Page): Boolean {
        sockets = HeldSockets.of(page) { stopped += "WEBSOCKET $it" }
        return sockets != null
    }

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
        sockets?.release()
        return stopped.toList()
    }

    /** One address may answer questions and take orders, so what is sent there is compared as well; GraphQL queries are read apart. */
    private fun passes(request: Request): Boolean {
        val name = PageWrites.nameOf(request)
        if (name !in passing) return false
        val body = PageWrites.bodyOf(request) ?: return false
        return !isGraphQl(name, body) && opening.any { it.name == name && ReadingBodies.alike(it.body, body) }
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

        private val GRAPHQL_ADDRESS = Regex("/[^/]*(?:graphql|gql)[^/]*(?:/|$)", RegexOption.IGNORE_CASE)
        private val GRAPHQL_BODY = Regex("\"operationName\"\\s*:|\"query\"\\s*:\\s*\"(?:\\s|\\\\[nrt])*(?:mutation|subscription)\\b")

        /** A key that is given once: whoever asks for a new one in a tester's name takes away the tester's own. */
        private val RENEWS =
            Regex(
                "(?:^|[/_.-])(?:auth\\w*|oauth2?|o?token|refresh\\w*|renew\\w*|sessions?|(?:log|sign)-?(?:in|out)|sso)(?:$|[/_.-])",
                RegexOption.IGNORE_CASE,
            )

        /** Whether [name], as `POST https://site.example/auth/refresh`, may change who is signed in. */
        fun renewsSession(name: String): Boolean = RENEWS.containsMatchIn(name.substringAfter("://").substringAfter('/', ""))

        /** Whether [body], sent to [address], speaks GraphQL. */
        fun isGraphQl(
            address: String,
            body: String,
        ): Boolean = GRAPHQL_ADDRESS.containsMatchIn(address) || GRAPHQL_BODY.containsMatchIn(body) || QUERY.containsMatchIn(body)

        /** Whether [body] asks a GraphQL service for data and nothing in it could change any. */
        fun isGraphQlQuery(body: String): Boolean {
            val start = QUERY.find(body) ?: return false
            return body.indexOf('{', start.range.last) >= 0 && !WRITES.containsMatchIn(body)
        }
    }
}
