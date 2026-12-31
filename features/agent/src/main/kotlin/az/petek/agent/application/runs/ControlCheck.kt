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
import kotlinx.coroutines.delay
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
    private val ofMenu = LinkedHashMap<OfMenu, String>()

    /** How many buttons did something. */
    private var judged = 0
    private var gone = 0
    private var leftOver = 0

    /** Names of what may rightly do nothing now, so that no press can prove anything. */
    private val passedOver = HashSet<String>()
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
        if (!trace.opens(page)) return "it could not be opened"
        val address = session.currentUrl()
        val trial = session.buttonTrial() ?: return "it leads to another site, or the browser cannot tell"
        return try {
            val first = trace.act("watch $page and read its buttons") { trial.open(address, WATCHED) }
            when {
                first.missing.isNotEmpty() -> {
                    "a script of it did not come a second time"
                }

                first.stopped.isNotEmpty() -> {
                    "it wants to send something as soon as it opens"
                }

                !samePlace(first.address, address) -> {
                    "it did not open a second time"
                }

                else -> {
                    OnePage(trial, page, address, first.controls).pressAll()
                    null
                }
            }
        } catch (e: BrowserActionException) {
            "the browser stopped there (${e.message})"
        } finally {
            trial.close()
        }
    }

    /** Whether [one] and [other] are the same page of the same site, whatever either is asked with. */
    private fun samePlace(
        one: String,
        other: String,
    ) = NewAddress.sameSite(one, other) && ShownList.pathOf(one) == ShownList.pathOf(other)

    /** What one press showed; [found] is false when the page or the button was not there or could not be pressed. */
    private class Pressed(
        val found: Boolean,
        val answer: PressAnswer? = null,
    ) {
        val verdict get() =
            when {
                !found || answer?.sure == false -> Verdict.NOT_JUDGED
                answer == null -> Verdict.SILENT
                else -> Verdict.ANSWERED
            }
    }

    /** A button of a menu: one with other neighbours is another button, whatever its name. */
    private data class OfMenu(
        val name: String,
        val row: List<String>,
    )

    private enum class Verdict { SILENT, ANSWERED, NOT_JUDGED }

    private inner class OnePage(
        private val trial: ButtonTrial,
        private val page: String,
        private val address: String,
        private val controls: List<PageControl>,
    ) {
        private val silent = mutableListOf<PageControl>()
        private val rows = controls.groupBy { it.beside }

        /** Tells what was silent also when the browser stops half way. */
        suspend fun pressAll() {
            try {
                val chosen = chosen()
                controls.filterNot(ControlWords::worthAPress).mapNotNullTo(passedOver) { it.name.ifEmpty { null } }
                for ((at, control) in chosen.withIndex()) {
                    if (end.hasPassedNow()) {
                        leftOver += chosen.size - at
                        break
                    }
                    // Two of a row of like things tell enough.
                    if (control.looksOnly && silent.count { it.looksOnly && it.beside == control.beside } >= ALIKE) continue
                    when (judge(control)) {
                        Verdict.SILENT -> {
                            silent += control
                        }

                        Verdict.ANSWERED -> {
                            judged++
                            ofMenu -= ofMenu(control)
                        }

                        Verdict.NOT_JUDGED -> {
                            gone++
                        }
                    }
                }
            } finally {
                tell()
            }
        }

        private suspend fun judge(control: PageControl): Verdict {
            val first = anew(control, FIRST_WAIT)
            if (!first.found) return Verdict.NOT_JUDGED
            if (first.verdict == Verdict.ANSWERED) return Verdict.ANSWERED
            if (first.answer?.lasting == true) return Verdict.NOT_JUDGED
            // The page may have needed longer to wake up than the first press left it.
            val second = anew(control, SECOND_WAIT, WATCHED).verdict
            return if (second == Verdict.SILENT) amongOthers(control) else second
        }

        /**
         * Presses [control] on the page opened anew and left alone for [awake]. What the page may have done by itself just then is
         * chance, so such a press is made again unless that can tell no more;
         * what comes with every press is the button's or not, which nobody can tell.
         */
        private suspend fun anew(
            control: PageControl,
            wait: Duration,
            awake: Duration = Duration.ZERO,
        ): Pressed {
            repeat(TRIES) {
                if (!reopen()) return Pressed(false)
                delay(awake)
                val now = press(control, wait)
                if (now.answer?.sure != false || now.answer.lasting) return now
            }
            return Pressed(true, UNSURE)
        }

        /** Opens the page anew; whether it came up as it did before. */
        private suspend fun reopen(): Boolean {
            val now = trace.paced("open $page anew to press on it", { it.address }) { trial.open(address) }
            return samePlace(now.address, address) && now.stopped.isEmpty() && now.missing.isEmpty()
        }

        /** One of every kind of button, the page's own order kept: a list of forty things has forty buttons that do the same. */
        private fun chosen(): List<PageControl> {
            val (looks, buttons) = controls.filter(ControlWords::worthAPress).partition { it.looksOnly }
            val once = buttons.distinctBy { it.name } + looks.groupBy { it.beside }.flatMap { (_, row) -> row.take(ALIKE) }
            return once.filter { control ->
                known.add("${control.looksOnly} ${control.name} in ${rowOf(control)}") ||
                    ofMenu(control) in ofMenu
            }
        }

        private fun ofMenu(control: PageControl) = OfMenu(control.name, rowOf(control))

        /** What stands in one row with [control], by name. */
        private fun rowOf(control: PageControl): List<String> = rows.getValue(control.beside).map { it.name }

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
                        trial.press(there.selector, wait)
                    }
                Pressed(true, answer)
            } catch (_: BrowserActionException) {
                // Something lies over it, or it went away: other checks tell that.
                Pressed(false)
            }
        }

        /**
         * Whether [control], silent so far, is one of several to choose from and stood chosen already: another one leads to a page
         * of its own, or [control] answers once another was pressed.
         */
        private suspend fun amongOthers(control: PageControl): Verdict {
            val others = controls.filter { it.beside == control.beside && it.name != control.name && ControlWords.mayBePressed(it) }
            for (other in others.take(ALIKE)) {
                val answer = anew(other, FIRST_WAIT).answer ?: continue
                if (!answer.sure) return Verdict.NOT_JUDGED
                if (answer.leads) return Verdict.ANSWERED
                val again = press(control, SECOND_WAIT).verdict
                // Gone now: nobody can say what it would do.
                if (again != Verdict.SILENT) return again
            }
            return Verdict.SILENT
        }

        private fun tell() {
            val (menu, rest) = silent.partition { it.inMenu }
            for (control in menu) {
                val before = ofMenu[ofMenu(control)]
                if (before == null) {
                    ofMenu[ofMenu(control)] = page
                } else if (before != page) {
                    ofMenu -= ofMenu(control)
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
                    ) { (one, page) -> "'${ControlWords.shown(one.name)}' of the menu does nothing on $page, which may be its own page" }
                    .ifEmpty { null },
                "$gone could not be judged".takeIf { gone > 0 },
                passedOver.take(FEW).joinToString { "'${ControlWords.shown(it)}'" }.ifEmpty { null }?.let {
                    "${passedOver.size} were not pressed, as they may rightly do nothing now ($it${if (passedOver.size > FEW) ", …" else ""})"
                },
                "$leftOver more were not pressed for want of time".takeIf { leftOver > 0 },
            ).joinToString("; ").let { if (it.isEmpty()) "" else " $it." }
        if (problems.isNotEmpty()) {
            // The step's evidence is the page with the first silent button.
            firstFailing?.let { trace.opens(it) }
            trace.captureScreenshot()
            return failed(FailureReason.CONTROL_DEAD, "${problems.size} problem(s): ${problems.take(MAX_LISTED).joinToString("; ")}.$rest")
        }
        if (judged == 0) {
            val why =
                when {
                    gone > 0 -> "none could be judged"
                    ofMenu.isEmpty() -> "none could be tried"
                    else -> "only buttons of the menu could be tried"
                }
            return couldNotJudge("the buttons of ${pages.joinToString()}", "$why.$rest")
        }
        return succeeded("Pressed $judged button(s) of ${pages.size - unread.size} page(s): each did something.$rest")
    }

    private companion object {
        /** Longer than the usual five seconds a slide or a notice stands. */
        val WATCHED = 5500.milliseconds
        val FIRST_WAIT = 1200.milliseconds
        val SECOND_WAIT = 3.seconds
        val UNSURE = PressAnswer("something that may come by itself", sure = false)

        /** The most presses of a button on a page that may have answered by itself. */
        const val TRIES = 3
        const val FEW = 5
        const val ALIKE = 2
        const val MAX_LISTED = 12
    }
}
