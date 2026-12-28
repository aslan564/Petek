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

import com.microsoft.playwright.Request
import java.util.Collections
import java.util.IdentityHashMap

/**
 * The page's own calls (`fetch`, XHR) and page loads that were sent and have no complete answer yet. A request leaves
 * when it finished or failed; one the browser drops with its page fails. Fed and read on the session's thread.
 */
internal class PendingCalls {
    private val open: MutableSet<Request> = Collections.newSetFromMap(IdentityHashMap())

    val count: Int get() = open.size

    /** The calls that were already open when the page last went to another address: what it waits for is not the new screen. */
    private var older: Set<Request> = emptySet()

    /** How many were sent since the page last went to another address ([addressChanged]). */
    val ofThisScreen: Int get() = open.count { it !in older }

    fun addressChanged() {
        older = Collections.newSetFromMap<Request>(IdentityHashMap()).apply { addAll(open) }
    }

    fun sent(request: Request) {
        if (request.resourceType() in AWAITED_TYPES) open += request
    }

    fun ended(request: Request) {
        open -= request
    }

    private companion object {
        val AWAITED_TYPES = setOf("fetch", "xhr", "document")
    }
}
