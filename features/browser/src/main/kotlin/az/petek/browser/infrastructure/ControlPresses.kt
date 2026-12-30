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

import az.petek.browser.domain.PageControl
import az.petek.browser.domain.PageControls
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.PlaywrightException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Reads the controls of a page (`page-controls.js`) and presses one while `press-watch.js` looks for what comes of it. */
internal object ControlPresses {
    /** What [press] answers when the press left the page. */
    const val LEFT = "another page"
    private val HOVERED = 300.milliseconds
    private val LOOK_EVERY = 100.milliseconds

    fun read(
        page: Page,
        watched: Duration,
        redact: (String) -> String,
    ): PageControls {
        val moving =
            if (watched.isPositive()) {
                page.evaluate(BundledScripts.pressWatch)
                page.waitForTimeout(watched.inWholeMilliseconds.toDouble())
                (
                    page.evaluate(
                        "() => { const moving = window.__petekPress.moving(); window.__petekPress.stop(); return moving; }",
                    ) as? List<*>
                ).orEmpty()
                    .filterIsInstance<String>()
                    .toSet()
            } else {
                emptySet()
            }
        val raw = page.evaluate(BundledScripts.pageControls) as? List<*>
        val controls =
            raw.orEmpty().filterIsInstance<Map<*, *>>().mapNotNull {
                PageControl(
                    selector = it["selector"] as? String ?: return@mapNotNull null,
                    name = redact(it["name"] as? String ?: return@mapNotNull null),
                    looksOnly = it["looks"] == true,
                    beside = (it["beside"] as? Number)?.toInt() ?: 0,
                    passed = (it["passed"] as? String)?.ifEmpty { null },
                )
            }
        return PageControls(controls, moving)
    }

    /** What came of pressing [control] within [within], or null when nothing did. */
    fun press(
        page: Page,
        control: Locator,
        selector: String,
        moving: Set<String>,
        within: Duration,
    ): String? {
        control.scrollIntoViewIfNeeded()
        // What a pointer over it already shows is no answer to the press.
        control.hover()
        page.evaluate(BundledScripts.pressWatch, moving.toList())
        page.waitForTimeout(HOVERED.inWholeMilliseconds.toDouble())
        page.evaluate("(selector) => window.__petekPress.begin(selector)", selector)
        control.click()
        var left = within
        while (left.isPositive()) {
            page.waitForTimeout(LOOK_EVERY.inWholeMilliseconds.toDouble())
            left -= LOOK_EVERY
            try {
                (page.evaluate("(left) => (window.__petekPress ? window.__petekPress.answer() : left)", LEFT) as? String)?.let { return it }
            } catch (e: PlaywrightException) {
                if (!PlaywrightFailures.isNavigation(e.message.orEmpty())) throw e
                return LEFT
            }
        }
        page.evaluate("() => window.__petekPress && window.__petekPress.stop()")
        return null
    }
}
