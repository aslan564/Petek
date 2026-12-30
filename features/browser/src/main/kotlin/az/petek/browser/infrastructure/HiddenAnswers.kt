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

/**
 * Finds the answers a page's own calls got but the browser kept from the page, because the server sent no CORS headers
 * with them (an API's 429 or 500 often comes from a gateway that adds none). Playwright reports such a call as failed
 * without a status; the browser's network log knows it. Fed with the log's events, it hands on
 *
 * - every answer hidden from a page's call, and
 * - every preflight (the `OPTIONS` question the browser asks first) that was answered with an error,
 *
 * and nothing Playwright reports by itself. The status of a call may arrive before or after the call itself and its
 * failure, so each event only fills in what is known; an answer is handed on once. The status even comes after the end of a
 * preflight on a busy machine (the browser reports the two on different ways), so an ended one is kept until it is known.
 * At most [capacity] calls are
 * remembered. Not thread-safe: the browser's events arrive on the session's thread.
 */
internal class HiddenAnswers(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val found: (method: String, url: String, status: Int) -> Unit,
) {
    private class Call(
        var method: String? = null,
        var url: String? = null,
        var status: Int? = null,
        var preflight: Boolean = false,
        var hidden: Boolean = false,
    )

    private val calls = LinkedHashMap<String, Call>()

    /** The browser sends request [id]; [type] is its resource type as the log names it (`Fetch`, `XHR`, `Preflight`). */
    fun sent(
        id: String,
        method: String,
        url: String,
        type: String?,
    ) {
        val preflight = method == PREFLIGHT_METHOD && type !in PAGE_CALLS
        if (!preflight && type !in PAGE_CALLS) {
            calls.remove(id)
            return
        }
        update(id) {
            it.method = method
            it.url = url
            it.preflight = preflight
        }
    }

    fun answered(
        id: String,
        status: Int,
    ) = update(id) { it.status = status }

    /** Request [id] failed; [byCors] when the browser refused to show its answer to the page. */
    fun failed(
        id: String,
        byCors: Boolean,
    ) {
        if (byCors) update(id) { it.hidden = true } else ended(id)
    }

    /** Request [id] ended well, so the page read its answer itself; a preflight's answer no page ever reads. */
    fun finished(id: String) = ended(id)

    private fun ended(id: String) {
        if (calls[id]?.preflight != true) calls.remove(id)
    }

    private fun update(
        id: String,
        change: (Call) -> Unit,
    ) {
        val call = calls.getOrPut(id, ::Call).also(change)
        val method = call.method
        val url = call.url
        val status = call.status
        if (method != null && url != null && status != null && (call.hidden || call.preflight)) {
            calls.remove(id)
            if (call.hidden || status >= FIRST_ERROR) found(method, url, status)
        }
        while (calls.size > capacity) calls.remove(calls.keys.first())
    }

    private companion object {
        const val DEFAULT_CAPACITY = 500
        const val FIRST_ERROR = 400
        const val PREFLIGHT_METHOD = "OPTIONS"
        val PAGE_CALLS = setOf("Fetch", "XHR")
    }
}
