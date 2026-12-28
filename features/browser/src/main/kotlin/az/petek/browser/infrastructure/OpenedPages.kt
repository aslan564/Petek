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

import az.petek.browser.domain.OpenedPage
import az.petek.browser.domain.PageTiming
import com.microsoft.playwright.PlaywrightException
import io.github.oshai.kotlinlogging.KotlinLogging

private val logger = KotlinLogging.logger {}

/**
 * The pages one session opened, read from the page by [BundledScripts.openedPages] ([evaluate] runs it with its argument)
 * and kept until somebody takes them. A page is lost with its document, so it is read after every step and before every
 * action. Reading never fails: what cannot be read is simply not timed. Session thread only.
 */
internal class OpenedPages(
    private val evaluate: (arguments: Map<String, Boolean>) -> Any?,
    /** Lets what the browser already reported in, for that many milliseconds. */
    private val breathe: (millis: Double) -> Unit,
) {
    private val kept = mutableListOf<OpenedPage>()

    /**
     * Keeps what can be timed now. A change of screen is left in the page while it still awaits an answer ([awaited],
     * asked after the first read, which also brings the session's own count up to date). A page often draws as soon as an
     * answer begins, so before an action, the last chance to time the screen, the answer gets [ENDING_MS] to end.
     */
    fun collect(
        acting: Boolean,
        awaited: () -> Int,
    ) {
        try {
            if (read(acting, screens = true, take = false).isEmpty()) return
            if (acting && awaited() > 0) breathe(ENDING_MS)
            read(acting, screens = awaited() == 0, take = true).mapNotNullTo(kept, ::page)
        } catch (e: PlaywrightException) {
            logger.debug { "the opened page was not timed: ${e.message}" }
        }
    }

    fun take(): List<OpenedPage> = kept.toList().also { kept.clear() }

    private fun read(
        acting: Boolean,
        screens: Boolean,
        take: Boolean,
    ): List<Map<*, *>> {
        val arguments = mapOf("acting" to acting, "screens" to screens, "take" to take)
        return (evaluate(arguments) as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
    }

    private fun page(raw: Map<*, *>): OpenedPage? {
        fun long(key: String) = (raw[key] as? Number)?.toLong()
        val url = raw["url"] as? String ?: return null
        long(SETTLED)?.let { return OpenedPage.ScreenChanged(url, it) }
        // How fast an error page came says nothing of the page the tester asked for.
        if ((long("status") ?: 0) >= FIRST_ERROR) return null
        val shift = (raw["layoutShift"] as? Number)?.toDouble()
        return OpenedPage.Loaded(
            url,
            PageTiming(long("ttfb"), long("domContentLoaded"), long("load"), long("largestPaint"), shift),
        )
    }

    private companion object {
        const val SETTLED = "settled"
        const val FIRST_ERROR = 400
        const val ENDING_MS = 100.0
    }
}
