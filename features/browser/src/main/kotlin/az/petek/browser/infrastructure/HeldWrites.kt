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

import az.petek.browser.domain.OrdersByBody
import az.petek.browser.domain.StoppedWrite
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
    private val stopped = mutableListOf<StoppedWrite>()

    /** Says which writes go out all the same ([az.petek.browser.domain.BrowserSession.letThrough]). */
    private var rule: ((StoppedWrite) -> Boolean)? = null
    private var words: Set<String> = emptySet()

    fun let(
        words: Set<String>,
        rule: ((StoppedWrite) -> Boolean)?,
    ) {
        this.words = words
        this.rule = rule
    }

    private val handler =
        Consumer<Route> { route ->
            val request = route.request()
            when {
                reads(request) || passes(request) || isLet(request) -> {
                    route.fallback()
                }

                else -> {
                    // What cannot be read is held all the same.
                    stopped +=
                        runCatching {
                            told(
                                request,
                            )
                        }.getOrElse { StoppedWrite("${request.method()} ${request.url().substringBefore('?')}", known = false) }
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
    fun take(): List<StoppedWrite> = stopped.toList().also { stopped.clear() }

    /** Keeps whatever [page] shows from opening a WebSocket; false when the browser cannot promise that. */
    fun holdSockets(page: Page): Boolean {
        sockets = HeldSockets.of(page) { stopped += socket(it) }
        return sockets != null
    }

    /** Also keeps [page], as it stands, from opening a WebSocket: what goes through one is seen by nobody here. */
    fun hold(page: Page) {
        hold()
        page.evaluate(NO_SOCKETS)
    }

    /** Notes the sockets [page] wanted and closes the tabs that were opened meanwhile, before the page is left. */
    fun endOn(page: Page) {
        (runCatching { page.evaluate(SOCKETS) }.getOrNull() as? List<*>).orEmpty().forEach { stopped += socket(it) }
        context.pages().filterNot { it in tabs }.forEach { it.close() }
    }

    /** Lets writes through again; what was stopped meanwhile. */
    fun release(): List<String> {
        // What a tab opened meanwhile wants to send again would go out now.
        context.pages().filterNot { it in tabs }.forEach { tab -> runCatching { tab.close() } }
        context.unroute(EVERYTHING, handler)
        sockets?.release()
        return stopped.map { it.name }
    }

    /** What goes through a socket is seen by nobody. */
    private fun socket(address: Any?) = StoppedWrite("${StoppedWrite.SOCKET}$address", known = false)

    /** A rule that fails lets nothing out. */
    private fun isLet(request: Request): Boolean = rule?.let { rule -> runCatching { rule(told(request)) }.getOrDefault(false) } == true

    private fun told(request: Request): StoppedWrite {
        val name = PageWrites.nameOf(request)
        val body = PageWrites.bodyOf(request)
        val query = request.url().substringAfter('?', "")
        val said = body.orEmpty()
        val byBody = isGraphQl(name, said)
        val asked = NamedIds.of(query)
        val named = if (body == null) null else NamedIds.of(said)
        return StoppedWrite(
            name = name,
            ids = asked.orEmpty() + named.orEmpty(),
            known = asked != null && named != null,
            byBody = byBody,
            order = orderOf(request),
            makes = byBody && OrdersByBody.makes(said),
            says = words.filter { said.contains(it, ignoreCase = true) || query.contains(it, ignoreCase = true) }.toSet(),
        )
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
        private val QUERY = Regex("\"query\"\\s*:\\s*\"(?:\\s|\\\\[nrt])*+(?:\\{|(?:query|fragment)\\b)")
        private val WRITES = Regex("\\b(mutation|subscription)\\b")

        private val GRAPHQL_BODY = Regex("\"operationName\"\\s*:|\"query\"\\s*:\\s*\"(?:\\s|\\\\[nrt])*+(?:mutation|subscription)\\b")

        /** What [request] calls its order where one address takes them all; empty when it does not, or does not say. */
        fun orderOf(request: Request): String {
            if (request.method().uppercase() in READING) return ""
            val body = PageWrites.bodyOf(request).orEmpty()
            return runCatching { if (isGraphQl(PageWrites.nameOf(request), body)) OrdersByBody.nameOf(body) else "" }.getOrDefault("")
        }

        /** Whether [body], sent to [address], speaks GraphQL. */
        fun isGraphQl(
            address: String,
            body: String,
        ): Boolean = OrdersByBody.isGraphQl(address) || GRAPHQL_BODY.containsMatchIn(body) || QUERY.containsMatchIn(body)

        /** Whether [body] asks a GraphQL service for data and nothing in it could change any. */
        fun isGraphQlQuery(body: String): Boolean {
            val start = QUERY.find(body) ?: return false
            return body.indexOf('{', start.range.last) >= 0 && !WRITES.containsMatchIn(body)
        }
    }
}
