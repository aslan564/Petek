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

import kotlin.time.Duration

/**
 * Presses buttons in a copy of a tester's browser: signed in like the tester, made anew for every [open] and thrown away
 * afterwards, so whatever a press does to the browser (signs out, keeps an answer for later, opens a tab) reaches neither the
 * tester nor the site. While a page opens, only what asks for something is let out, and a page that wants more is not to be judged
 * ([PageControls.stopped]); from the first press on, nothing at all is, not even a page or a picture: that the page wanted it is
 * the answer.
 */
interface ButtonTrial {
    /**
     * Opens [address] in a new copy and reads its controls. With [watched] the page is first left alone for that long, and then
     * clicked where nothing is, to learn what moves by itself and what follows any click, for every press of this trial; this copy is no good for a press then.
     */
    suspend fun open(
        address: String,
        watched: Duration = Duration.ZERO,
    ): PageControls

    /** The controls of the open page as they are now. */
    suspend fun controls(): List<PageControl>

    /**
     * Presses [selector] and tells the first thing that came of it [within] that time; null: nothing did. What the page was seen
     * doing by itself in this trial is no answer; what cannot be told apart from that is one that is not [PressAnswer.sure].
     */
    suspend fun press(
        selector: String,
        within: Duration,
    ): PressAnswer?

    /** Lets nothing out any more at once, and throws the copy away as soon as the browser is free, which is not waited for. */
    fun close()
}

/** What came of a press, in a word; [leads] away: the page asked for something to show, another page above all. */
data class PressAnswer(
    val what: String,
    val leads: Boolean = false,
    /** False when nobody can say that the button works, nor that it is dead: the page may have done it by itself. */
    val sure: Boolean = true,
    /** Whether pressing it again on this page can tell no more, as where it may have spoken through a WebSocket. */
    val lasting: Boolean = false,
)

/** What on a page looks as if it could be pressed. */
data class PageControls(
    val controls: List<PageControl>,
    /** Where the page stands once it has opened, without its query. */
    val address: String = "",
    /** What it wanted to write while it opened, and was not let to: `POST https://site.example/hello`. */
    val stopped: List<String> = emptyList(),
    /** Its scripts that did not come, though the tester's own page had them. */
    val missing: List<String> = emptyList(),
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
    /** It stands in a menu or at the head of the page, where the place one is at already leads nowhere. */
    val inMenu: Boolean = false,
    /**
     * Why pressing it proves nothing now (`disabled`, `chosen`, `nameless`, `here`, `hint`, `form`, `field`, `alone`); null when it can
     * be judged.
     */
    val passed: String? = null,
    /** It stands beside a field or a list to choose from that is filled in: what it works out may be shown already. */
    val besideField: Boolean = false,
)
