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

package az.petek.agent.application.runs

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.FailureReason
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.ButtonTrial
import az.petek.browser.domain.PageControl
import az.petek.browser.domain.PressAnswer
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** One go of `control_checks` ([ControlChecksRunFunction]) over [pages], for at most [longest]. */
internal class ControlCheck(
    private val trace: RunTrace,
    private val pages: List<String>,
    longest: Duration,
) {
    private val session = trace.runtime.session
    private val end = TimeSource.Monotonic.markNow() + longest
    private val problems = mutableListOf<String>()
    private val unread = LinkedHashMap<String, String>()

    /** What was pressed on an earlier page, with what stands beside it: the menu is the same everywhere. */
    private val known = HashSet<String>()

    /** Silent buttons of a menu by name, with the page: the place one is at leads nowhere, so another page has to agree. */
    private val ofMenu = LinkedHashMap<String, String>()
    private var pressed = 0
    private var gone = 0
    private var leftOver = 0
    private var firstFailing: String? = null

    suspend fun run(): ActionOutcome {
        for (page in pages) {
            val why = if (end.hasPassedNow()) "there was no time left" else look(page)
            if (why != null) unread[page] = why
        }
        return outcome()
    }

    /** Presses what [page] has to press; why it was not judged, or not to its end, or null. */
    private suspend fun look(page: String): String? {
        val since = trace.now()
        if (!trace.opens(page)) return "it could not be opened"
        val address = session.currentUrl()
        val asked = session.mutations(since).map { "${it.method} ${it.origin.orEmpty()}${it.path}" }.toSet()
        val trial = session.buttonTrial(asked) ?: return "the browser cannot tell"
        return try {
            val first = trace.act("watch $page and read its buttons") { trial.open(address, WATCHED) }
            when {
                first.stopped.isNotEmpty() -> {
                    "it wants to send something as soon as it opens"
                }

                ShownList.pathOf(first.address) != ShownList.pathOf(address) -> {
                    "it did not open a second time"
                }

                else -> {
                    OnePage(trial, page, address, first.controls, first.moving).pressAll()
                    null
                }
            }
        } catch (e: BrowserActionException) {
            "the browser stopped there (${e.message})"
        } finally {
            withContext(NonCancellable) { throwAway(trial) }
        }
    }

    private suspend fun throwAway(trial: ButtonTrial) {
        try {
            withTimeoutOrNull(CLOSING) { trial.close() }
        } catch (_: BrowserActionException) {
            // It ends with the session then.
        }
    }

    /** What one press showed; [found] is false when the button was not there or could not be pressed. */
    private class Pressed(
        val found: Boolean,
        val answer: PressAnswer? = null,
    ) {
        val silent get() = found && answer == null
    }

    private inner class OnePage(
        private val trial: ButtonTrial,
        private val page: String,
        private val address: String,
        private val controls: List<PageControl>,
        private val moving: Set<String>,
    ) {
        private val silent = mutableListOf<PageControl>()

        /** Tells what was silent also when the browser stops half way. */
        suspend fun pressAll() {
            try {
                val chosen = chosen()
                for ((at, control) in chosen.withIndex()) {
                    if (end.hasPassedNow()) {
                        leftOver += chosen.size - at
                        break
                    }
                    // Two of a row of like things tell enough.
                    if (control.looksOnly && silent.count { it.looksOnly && it.beside == control.beside } >= ALIKE) continue
                    if (isSilent(control)) silent += control else ofMenu -= control.name
                }
            } finally {
                tell()
            }
        }

        private suspend fun isSilent(control: PageControl): Boolean {
            trial.open(address)
            val first = press(control, FIRST_WAIT)
            if (first.found) pressed++ else gone++
            if (!first.silent) return false
            // The page may have needed longer to wake up than the first press left it.
            trial.open(address)
            delay(WATCHED)
            return press(control, SECOND_WAIT).silent && !choosesAmongOthers(control)
        }

        /** One of every kind of button, the page's own order kept: a list of forty things has forty buttons that do the same. */
        private fun chosen(): List<PageControl> {
            val rows = controls.groupBy { it.beside }
            val (looks, buttons) = controls.filter(ControlWords::worthAPress).partition { it.looksOnly }
            val once = buttons.distinctBy { it.name } + looks.groupBy { it.beside }.flatMap { (_, row) -> row.take(ALIKE) }
            return once.filter { control ->
                known.add("${control.looksOnly} ${control.name} in ${rows.getValue(control.beside).map { it.name }}") ||
                    control.name in ofMenu
            }
        }

        /** Presses [control] on the page as it is now. */
        private suspend fun press(
            control: PageControl,
            wait: Duration,
        ): Pressed {
            fun List<PageControl>.alike() = filter { it.name == control.name && it.looksOnly == control.looksOnly }
            val place = controls.alike().indexOf(control)
            val there =
                trial
                    .controls()
                    .alike()
                    .getOrNull(place)
                    ?.takeIf { it.passed == null } ?: return Pressed(false)
            return try {
                val answer =
                    trace.paced("press '${ControlWords.shown(control)}'", { it?.what ?: "nothing happened" }) {
                        trial.press(there.selector, moving, wait)
                    }
                Pressed(true, answer)
            } catch (_: BrowserActionException) {
                // Something lies over it, or it went away: other checks tell that.
                Pressed(false)
            }
        }

        /**
         * Whether [control] is one of several to choose from and stood chosen already: another one leads to a page of its own, or
         * [control] answers once another was pressed.
         */
        private suspend fun choosesAmongOthers(control: PageControl): Boolean {
            val others = controls.filter { it.beside == control.beside && it.name != control.name && ControlWords.worthAPress(it) }
            for (other in others.take(ALIKE)) {
                trial.open(address)
                val answer = press(other, FIRST_WAIT).answer ?: continue
                // Not told either when it is gone now: nobody can say what it would do.
                if (answer.leads || !press(control, SECOND_WAIT).silent) return true
            }
            return false
        }

        private fun tell() {
            val (menu, rest) = silent.partition { it.inMenu }
            for (control in menu) {
                val before = ofMenu[control.name]
                if (before == null) {
                    ofMenu[control.name] = page
                } else if (before != page) {
                    ofMenu -= control.name
                    add(
                        "${trace.addressOf(
                            before,
                        )} and ${trace.addressOf(page)}: '${ControlWords.shown(control)}' of the menu does nothing",
                    )
                }
            }
            val where = trace.addressOf(page)
            val (looks, buttons) = rest.partition { it.looksOnly }
            buttons.forEach { add("$where: '${ControlWords.shown(it)}' does nothing when it is pressed") }
            looks.groupBy { it.beside }.values.forEach { row ->
                val like = controls.count { it.looksOnly && it.beside == row.first().beside }
                val more = if (like > row.size) " (and ${like - row.size} more like it)" else ""
                add("$where: ${row.joinToString { "'${ControlWords.shown(it)}'" }}$more looks like something to press, but does nothing")
            }
        }

        private fun add(problem: String) {
            if (firstFailing == null) firstFailing = page
            problems += problem
        }
    }

    private suspend fun outcome(): ActionOutcome {
        val rest =
            listOfNotNull(
                unread.entries.joinToString("; ") { (page, why) -> "$page was not looked at to the end: $why" }.ifEmpty { null },
                ofMenu.entries
                    .joinToString(
                        "; ",
                    ) { (name, page) -> "'${ControlWords.shown(name)}' of the menu does nothing on $page, which may be its own page" }
                    .ifEmpty { null },
                "$gone could not be pressed".takeIf { gone > 0 },
                "$leftOver more were not pressed for want of time".takeIf { leftOver > 0 },
            ).joinToString("; ").let { if (it.isEmpty()) "" else " $it." }
        if (problems.isNotEmpty()) {
            // The step's evidence is the page with the first silent button.
            firstFailing?.let { trace.opens(it) }
            trace.captureScreenshot()
            return failed(FailureReason.CONTROL_DEAD, "${problems.size} problem(s): ${problems.take(MAX_LISTED).joinToString("; ")}.$rest")
        }
        if (pressed == 0) return couldNotJudge("the buttons of ${pages.joinToString()}", "none could be tried.$rest")
        val silent = if (ofMenu.isEmpty()) "each did something" else "each but those of the menu did something"
        return succeeded("Pressed $pressed button(s) of ${pages.size - unread.size} page(s): $silent.$rest")
    }

    private companion object {
        /** Longer than the usual five seconds a slide or a notice stands. */
        val WATCHED = 5500.milliseconds
        val FIRST_WAIT = 1200.milliseconds
        val SECOND_WAIT = 3.seconds
        val CLOSING = 10.seconds
        const val ALIKE = 2
        const val MAX_LISTED = 12
    }
}
