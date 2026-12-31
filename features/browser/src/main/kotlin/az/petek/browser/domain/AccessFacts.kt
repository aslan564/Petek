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

package az.petek.browser.domain

/** What keeps a visitor who cannot see well, or works with the keyboard alone, from using a page. Names are as the page shows them. */
data class AccessFacts(
    /** Fields without a label a screen reader could say; where a text stands beside one, that text. */
    val unnamedFields: List<String> = emptyList(),
    /** How many buttons and links have no name at all, and what stands around the first of them. */
    val unnamedControls: Int = 0,
    val nearUnnamed: List<String> = emptyList(),
    /** Names of buttons that are only a sign: `+`. */
    val signs: List<String> = emptyList(),
    /** How many parts of the page a mouse presses and the Tab key never reaches, and the first of them. */
    val mouseOnly: Int = 0,
    val firstMouseOnly: List<String> = emptyList(),
    /** Two controls the Tab key reaches one after the other though the second stands above the first; else null. */
    val tabJump: Pair<String, String>? = null,
    /** Fields marked with a star that the browser and a screen reader take for optional. */
    val starred: List<String> = emptyList(),
    val faint: List<FaintText> = emptyList(),
)

/** A [text] whose colour differs from its background only [ratio] times; 4.5 is what people need, 3 for large letters. */
data class FaintText(
    val text: String,
    val ratio: Double,
)
