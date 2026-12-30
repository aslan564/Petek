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

/**
 * The scripts of the pages of one browser context that did not arrive. A page whose script stayed away in a copy of the browser
 * and not in the tester's own (a server that has enough of being asked) has silent buttons that are not the site's fault.
 * Session thread only.
 */
internal class MissingScripts {
    private val names = LinkedHashSet<String>()

    fun watch(context: BrowserContext) {
        // One that came after all is missing no more: a server that had enough of being asked may have again.
        context.onResponse { if (it.status() >= FIRST_ERROR) note(it.request()) else names -= nameOf(it.request()) }
        context.onRequestFailed { if (it.failure() != LEFT) note(it) }
    }

    fun all(): Set<String> = names.toSet()

    private fun note(request: Request) {
        if (request.resourceType() == "script" && names.size < MOST) names += nameOf(request)
    }

    private fun nameOf(request: Request) = request.url().substringBefore('?')

    private companion object {
        const val FIRST_ERROR = 400
        const val MOST = 300

        /** The page was left before the script came. */
        const val LEFT = "net::ERR_ABORTED"
    }
}
