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

package az.petek.agent.application

import az.petek.browser.domain.PageSnapshot

/**
 * The sentence a tester reads when an action left the address the same and changed what is on the page (a language
 * link that sets a cookie and reloads). It does not change the page fingerprint the loop detector uses.
 */
internal object ObservationDiff {
    private const val MAX_LINES = 3

    fun sentence(
        before: PageSnapshot,
        after: PageSnapshot,
    ): String? {
        if (before.url.substringBefore('#') != after.url.substringBefore('#')) return null
        if (before.title == after.title && before.visibleText == after.visibleText) return null
        // Whole lines are compared, so "English" counts as new when the old page only had "Switch to English".
        val beforeLines = lines(before.visibleText).toSet()
        val afterLines = lines(after.visibleText).toSet()
        val appeared = lines(after.visibleText).filter { it !in beforeLines }.distinct().take(MAX_LINES)
        val gone = lines(before.visibleText).filter { it !in afterLines }.distinct().take(MAX_LINES)
        return buildString {
            append("The address stayed the same.")
            if (before.title != after.title) append(" Title changed from \"${before.title}\" to \"${after.title}\".")
            if (appeared.isNotEmpty()) append(" New text: ${appeared.joinToString(" | ")}.")
            if (gone.isNotEmpty()) append(" Text no longer shown: ${gone.joinToString(" | ")}.")
        }
    }

    private fun lines(text: String): List<String> = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
}
