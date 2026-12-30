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

import az.petek.browser.domain.ObservedMutation
import com.microsoft.playwright.Request
import com.microsoft.playwright.WebSocket

/** One request that could change something, as it was sent; the body stays in memory and is never logged. */
internal data class SentWrite(
    /** `POST https://site.example/search`. */
    val name: String,
    val body: String,
)

/**
 * What the page in the tab has sent since it was opened that could change something, and the sockets it holds open, for
 * [HeldWrites]: only what a page sent by being opened may pass later. Fed and read on the session's thread.
 */
internal class PageWrites {
    private val sent = ArrayDeque<SentWrite>()
    private val sockets = mutableListOf<WebSocket>()

    val hasOpenSocket: Boolean get() = sockets.also { all -> all.removeIf { it.isClosed } }.isNotEmpty()

    fun sent(request: Request) {
        if (request.isNavigationRequest && runCatching { request.frame().parentFrame() == null }.getOrDefault(false)) return sent.clear()
        if (request.method().uppercase() !in ObservedMutation.METHODS) return
        val body = bodyOf(request)
        if (body == null || body.length > MAX_BODY) return
        sent.addLast(SentWrite(nameOf(request), body))
        while (sent.size > CAPACITY) sent.removeFirst()
    }

    fun opened(socket: WebSocket) {
        sockets += socket
    }

    /** The tab shows an empty page now, which closed every socket; the browser does not always tell that. */
    fun left() = sockets.clear()

    fun all(): List<SentWrite> = sent.toList()

    companion object {
        private const val CAPACITY = 200
        private const val MAX_BODY = 65_536

        fun nameOf(request: Request) = "${request.method()} ${SiteOrigins.addressOf(request.url())}"

        /** Empty for a request without a body, null for one that is no text. */
        fun bodyOf(request: Request): String? = runCatching { request.postData().orEmpty() }.getOrNull()
    }
}
