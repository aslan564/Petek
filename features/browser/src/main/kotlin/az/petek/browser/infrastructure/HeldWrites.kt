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

import az.petek.browser.domain.UnsafeLinks
import com.microsoft.playwright.BrowserContext
import com.microsoft.playwright.Page
import com.microsoft.playwright.Request
import com.microsoft.playwright.Route
import java.util.function.Consumer

/**
 * Keeps everything the pages of [context] would write in the browser: while a button is pressed only to see what it opens
 * ([PlaywrightBrowserSession.lookBehind]), and in the copy buttons are pressed in ([PlaywrightButtonTrial]). Reading passes: GET,
 * HEAD, OPTIONS, a GraphQL query, which is sent as a POST, what [opening] asked before, and with [questions] a POST that only
 * asks ([isQuestion]). After [holdEverything] nothing passes, reading neither. Session thread only.
 */
internal class HeldWrites(
    private val context: BrowserContext,
    /** Writes that pass all the same, as `POST https://site.example/search`, when they ask what one of [opening] asked. */
    private val passing: Set<String> = emptySet(),
    private val opening: List<SentWrite> = emptyList(),
    /** Whether a POST passes that asks for a page of a list, a search or a filter and says nothing else ([isQuestion]). */
    private val questions: Boolean = false,
) {
    private val stopped = mutableListOf<String>()

    var everything = false
        private set

    /** Whether a page here ever wanted a WebSocket: what it says through one, nobody hears. */
    var wantedSocket = false
        private set
    private val handler =
        Consumer<Route> { route ->
            val request = route.request()
            when {
                !everything && (reads(request) || passes(request) || (questions && asks(request))) -> {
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

    /** From now on nothing is let out, not even a question: `GET /tasks/1/archive` changes something as well. There is no way back. */
    fun holdEverything() {
        everything = true
    }

    /**
     * Keeps whatever [page] shows from opening a WebSocket, which it hears at once or, with [silently], never; false when the
     * browser cannot promise that.
     */
    fun holdSockets(
        page: Page,
        silently: Boolean = false,
    ): Boolean {
        sockets =
            HeldSockets.of(page, if (silently) HeldSockets.SILENT else HeldSockets.HOLD) {
                wantedSocket = true
                stopped += "WEBSOCKET $it"
            }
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

    private fun asks(request: Request): Boolean =
        // Nobody hears what a beacon brings, so it asks nothing.
        request.resourceType() != "ping" &&
            PageWrites.bodyOf(request)?.let { isQuestion("${request.method()} ${request.url()}", it) } == true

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

        /** An address that keeps what it is sent, however much it looks like a question. */
        private val KEEPS =
            Regex(
                "histor|preferenc|setting|track|reorder|(?<![a-z])views?/[^/]+/|" +
                    "(?<![a-z])(?:recents?|saved?|favou?rites?|profile|session|state|visits?|" +
                    "seen|read|mark|" +
                    "update|create|add|set|insert|edit|sync|put)(?![a-z])",
                RegexOption.IGNORE_CASE,
            )

        /** Kept when sent there, unless the address ends in a word that asks: `/events/search`. */
        private val NOTED = Regex("(?<![a-z])(?:views?|log|logs|events?|filters|store(?=$|&))(?![a-z])", RegexOption.IGNORE_CASE)
        private val ASKED = Regex("(?:^|/)(?:search|list|query|find|filter)/?$", RegexOption.IGNORE_CASE)
        private val CODED = Regex("%[0-9a-f]{2}", RegexOption.IGNORE_CASE)
        private val HUMP = Regex("(?<=[a-z])(?=[A-Z])")

        /** Whether [address], a path with its query, says that something is kept there; `saveOrder` is two words. */
        private fun keeps(address: String): Boolean {
            val words = HUMP.replace(address, "-")
            // Any mark may stand in a query as a code: `r=site%2Flog`.
            val query = CODED.replace(address.substringAfter('?', ""), "/").let { HUMP.replace(it, "-") }
            if (KEEPS.containsMatchIn(words) || KEEPS.containsMatchIn(query) || NOTED.containsMatchIn(query)) return true
            return !ASKED.containsMatchIn(address.substringBefore('?')) && NOTED.containsMatchIn(words.substringBefore('?'))
        }

        /** Whether [body], sent by [name] (`POST https://site.example/list`), asks for a part of a list and changes nothing. */
        fun isQuestion(
            name: String,
            body: String,
        ): Boolean =
            name.startsWith("POST ") && !UnsafeLinks.looksUnsafe(name) &&
                !keeps(name.substringAfter("://").substringAfter('/', "")) &&
                !isGraphQl(name, body) && ReadingBodies.asks(body)

        private val GRAPHQL_ADDRESS = Regex("/[^/]*(?:graphql|gql)[^/]*(?:/|$)", RegexOption.IGNORE_CASE)
        private val GRAPHQL_BODY = Regex("\"operationName\"\\s*:|\"query\"\\s*:\\s*\"(?:\\s|\\\\[nrt])*(?:mutation|subscription)\\b")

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
