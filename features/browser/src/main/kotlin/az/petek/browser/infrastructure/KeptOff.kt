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

import az.petek.core.security.ProductionHosts
import com.microsoft.playwright.BrowserContext
import com.microsoft.playwright.Route

/** Keeps the pages of [context] off the addresses nobody may open ([az.petek.browser.domain.BrowserSession.keepOff]). Session thread only. */
internal class KeptOff(
    private val context: BrowserContext,
) {
    /** The page the site was not asked for, until somebody takes it. */
    private var wanted: String? = null

    fun add(
        host: String,
        frames: Boolean,
        closed: (String) -> Boolean,
    ) = context.route(
        { url -> closedPathOf(url, host, closed) != null },
        { route ->
            val request = route.request()
            // Only what a tester opens: a part of an open page the site fetches itself belongs to that page.
            val top = runCatching { request.frame().parentFrame() == null }.getOrDefault(true)
            if (request.isNavigationRequest && (top || frames)) {
                // The page opens its frames itself, so one that stays empty is no answer to what the tester did.
                if (top) wanted = closedPathOf(request.url(), host, closed)
                route.fulfill(Route.FulfillOptions().setStatus(HTTP_NO_CONTENT))
            } else {
                route.fallback()
            }
        },
    )

    fun take(): String? = wanted.also { wanted = null }

    companion object {
        private const val HTTP_NO_CONTENT = 204
        private val PATH = Regex("^[a-z]+://[^/?#\\\\]*([^?#]*)(\\?[^#]*)?", RegexOption.IGNORE_CASE)

        /**
         * The path of [url] when it is a [closed] one of [host]. Browsers send addresses that `java.net.URI` does not read
         * (`?next=a|b`, `?note=50%`), so it is taken apart by hand.
         */
        fun closedPathOf(
            url: String,
            host: String,
            closed: (String) -> Boolean,
        ): String? {
            if (ProductionHosts.hostOf(url) != ProductionHosts.normalize(host)) return null
            val (path, query) = PATH.find(url)?.destructured ?: return null
            val asked = path.ifEmpty { "/" }
            return asked.takeIf { closed(it + query) }
        }
    }
}
