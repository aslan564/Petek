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
import com.microsoft.playwright.Route
import java.net.URI

/** Pages of [host] nobody may open, by [closed] of their path and query. */
internal class ClosedPages(
    private val host: String,
    private val closed: (String) -> Boolean,
) {
    /** Answers whatever would open one in [context] itself, so that the site is not asked and the tab stays; [told] its path. */
    fun keepOff(
        context: BrowserContext,
        told: (String?) -> Unit,
    ) = context.route(
        { url -> closedPathOf(url) != null },
        { route ->
            val request = route.request()
            // Only what a tester opens: a part of an open page the site fetches itself belongs to that page.
            val opens = request.isNavigationRequest && runCatching { request.frame().parentFrame() == null }.getOrDefault(true)
            if (opens) {
                told(closedPathOf(request.url()))
                route.fulfill(Route.FulfillOptions().setStatus(NO_CONTENT))
            } else {
                route.fallback()
            }
        },
    )

    private fun closedPathOf(url: String): String? {
        val address = runCatching { URI(url) }.getOrNull()?.takeIf { it.host.equals(host, ignoreCase = true) } ?: return null
        val path = address.rawPath.orEmpty().ifEmpty { "/" }
        return path.takeIf { closed(path + address.rawQuery?.let { "?$it" }.orEmpty()) }
    }

    private companion object {
        const val NO_CONTENT = 204
    }
}
