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

import com.google.gson.JsonObject
import com.microsoft.playwright.CDPSession
import com.microsoft.playwright.Frame
import com.microsoft.playwright.Page
import com.microsoft.playwright.PlaywrightException

/**
 * Keeps every page the tab [page] shows from opening a WebSocket until [release]: what goes through one is seen by nobody
 * here. A page that wants one gets the browser's own refusal, or with [SILENT] one that never gets through, and `wanted` is told
 * its address. Session thread only.
 */
internal class HeldSockets private constructor(
    private val page: Page,
    private val browser: CDPSession,
    private val script: String,
) {
    fun release() {
        runCatching { browser.send("Page.removeScriptToEvaluateOnNewDocument", JsonObject().apply { addProperty("identifier", script) }) }
        runCatching { browser.detach() }
        page.frames().forEach { frame -> runCatching { within(frame, FREE) } }
    }

    companion object {
        private const val TELL = "__petekSocketWanted"

        /** For a page that has to run on as if it had its socket. It is put in for good. */
        val SILENT = BundledScripts.silentSocket
        const val HOLD =
            "(() => { if (window.__petekFreeSockets) return true; const real = window.WebSocket; " +
                "window.WebSocket = class extends real { constructor(url) { " +
                "try { window.$TELL(String(url).split('?')[0]); } catch (e) {} " +
                "throw new DOMException('not opened', 'SecurityError'); } }; " +
                "window.__petekFreeSockets = () => { window.WebSocket = real; delete window.__petekFreeSockets; }; return true; })()"
        private const val FREE = "(() => { if (window.__petekFreeSockets) window.__petekFreeSockets(); return true; })()"

        /** How long the page itself gets to answer on a busy machine, a frame in it, and one whose page did not begin to arrive. */
        private const val PAGE_ANSWER_MS = 20_000.0
        private const val ANSWER_MS = 5_000.0
        private const val EMPTY_ANSWER_MS = 300.0
        private const val POLLING_MS = 50.0

        /** Null when the browser cannot promise it (not Chromium). */
        fun of(
            page: Page,
            hold: String = HOLD,
            wanted: (String) -> Unit,
        ): HeldSockets? {
            val browser = runCatching { page.context().newCDPSession(page) }.getOrNull() ?: return null
            var held: HeldSockets? = null
            return try {
                browser.on("Runtime.bindingCalled") { event ->
                    if (event.get("name")?.asString == TELL) wanted(event.get("payload")?.asString.orEmpty())
                }
                browser.send("Runtime.enable")
                browser.send("Runtime.addBinding", JsonObject().apply { addProperty("name", TELL) })
                browser.send("Page.enable")
                val script = browser.send("Page.addScriptToEvaluateOnNewDocument", JsonObject().apply { addProperty("source", hold) })
                HeldSockets(page, browser, script.get("identifier").asString).also {
                    held = it
                    page.frames().forEach { frame -> holdIn(frame, hold) }
                }
            } catch (_: PlaywrightException) {
                held?.release() ?: runCatching { browser.detach() }
                null
            }
        }

        /** A frame that went away meanwhile, or whose page did not begin to arrive yet (a map further down), opens nothing. */
        private fun holdIn(
            frame: Frame,
            hold: String,
        ) {
            try {
                within(frame, hold)
            } catch (e: PlaywrightException) {
                if (!frame.isDetached && frame.url().isNotEmpty()) throw e
            }
        }

        /** `evaluate` waits for ever on a frame without a document, so [script] is waited for as a condition, which ends. */
        private fun within(
            frame: Frame,
            script: String,
        ) {
            val limit =
                when {
                    frame.parentFrame() == null -> PAGE_ANSWER_MS
                    frame.url().isEmpty() -> EMPTY_ANSWER_MS
                    else -> ANSWER_MS
                }
            frame.waitForFunction(script, null, Frame.WaitForFunctionOptions().setTimeout(limit).setPollingInterval(POLLING_MS))
        }
    }
}
