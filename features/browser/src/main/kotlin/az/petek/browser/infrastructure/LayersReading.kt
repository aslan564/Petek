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

import az.petek.browser.domain.LayerFact
import com.microsoft.playwright.Page
import com.microsoft.playwright.PlaywrightException

/** Opens the page's menus with `open-layers.js` and reads which open outside the screen; names pass through [of]'s `redact`. */
internal object LayersReading {
    fun of(
        page: Page,
        redact: (String) -> String,
    ): List<LayerFact> {
        // A control that leaves the page after all ends the look.
        val raw =
            try {
                page.evaluate(BundledScripts.openLayers) as? List<*>
            } catch (e: PlaywrightException) {
                if (!PlaywrightFailures.isNavigation(e.message.orEmpty())) throw e
                null
            }
        return raw.orEmpty().filterIsInstance<Map<*, *>>().mapNotNull { layer ->
            val name = redact(layer["name"] as? String ?: return@mapNotNull null)
            LayerFact(name, layer["side"] as? String ?: return@mapNotNull null, (layer["px"] as? Number)?.toInt() ?: 0)
        }
    }
}
