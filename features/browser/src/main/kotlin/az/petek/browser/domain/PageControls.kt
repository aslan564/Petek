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

/** What on a page looks as if it could be pressed, and what on it changes [moving] with nobody pressing anything. */
data class PageControls(
    val controls: List<PageControl>,
    /** Marks of the changes seen while the page was only watched, for [BrowserSession.pressAndWatch]. */
    val moving: Set<String> = emptySet(),
)

/** A button, or a part of a page that looks like one. */
data class PageControl(
    /** Holds until the page is read again or draws the control anew. */
    val selector: String,
    val name: String,
    /** It is no button: only the pointer that turns into a hand says that it can be pressed. */
    val looksOnly: Boolean = false,
    /** The same number for like controls standing side by side: the steps of a switch, the tabs of a page. */
    val beside: Int = 0,
    /** Why pressing it proves nothing now (`disabled`, `chosen`, `nameless`, `here`, `form`, `field`); null when it can be judged. */
    val passed: String? = null,
)
