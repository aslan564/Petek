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
import az.petek.browser.domain.PageControl
import az.petek.browser.domain.PageControls
import az.petek.browser.domain.VisitCounters
import az.petek.evidence.domain.NOT_JUDGED
import az.petek.evidence.domain.StepStatus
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
    private var pressed = 0
    private var leftOver = 0
    private var firstFailing: String? = null

    /** What the page now looked at moves by itself, and what it asks when it opens. */
    private var moving = emptySet<String>()

    suspend fun run(): ActionOutcome {
        for (page in pages) {
            if (end.hasPassedNow()) {
                unread[page] = "there was no time left"
                continue
            }
            val why = look(page)
            if (why != null) unread[page] = why
        }
        return outcome()
    }

    /** Presses what [page] has to press; why it was not judged, or null. */
    private suspend fun look(page: String): String? {
        val since = trace.now()
        if (!trace.opens(page)) return "it could not be opened"
        val asked = session.mutations(since).map { "${it.method} ${it.origin.orEmpty()}${it.path}" }.toSet()
        if (!trace.act("let the page change nothing on the site") { session.holdWrites(asked) }) {
            return "the browser cannot keep it from changing something"
        }
        try {
            // Opened anew with nothing let out: a page that cannot live like that says nothing about its buttons.
            session.stoppedWrites()
            open(page)
            val controls =
                trace.act("watch $page and read its buttons") { session.pageControls(WATCHED) } ?: return "the browser cannot tell"
            if (session.stoppedWrites().any { !VisitCounters.covers(it) }) return "it wants to send something as soon as it opens"
            moving = controls.moving
            pressAll(page, controls)
            return null
        } finally {
            withContext(NonCancellable) { leave() }
        }
    }

    private suspend fun open(page: String) {
        trace.open(page)
        delay(DRAWN)
        if (!session.stillHoldsWrites()) throw BrowserActionException("the browser can no longer keep the page from changing something")
    }

    /** What the page puts off for a moment must not go out once writes are let through again. */
    private suspend fun leave() {
        try {
            withTimeoutOrNull(LEAVING) { session.navigate("about:blank") }
        } catch (e: BrowserActionException) {
            trace.note("the page was not left after its buttons were pressed", StepStatus.SKIPPED, e.message)
        } finally {
            session.releaseWrites()
        }
    }

    private suspend fun pressAll(
        page: String,
        found: PageControls,
    ) {
        val chosen = chosen(found.controls)
        val silent = mutableListOf<PageControl>()
        var fresh = true
        for ((at, control) in chosen.withIndex()) {
            if (end.hasPassedNow()) {
                leftOver += chosen.size - at
                break
            }
            // Two of a row of like things tell enough.
            if (control.looksOnly && silent.count { it.looksOnly && it.beside == control.beside } >= ALIKE) continue
            if (!fresh) open(page)
            fresh = false
            val answer = press(control, found.controls, FIRST_WAIT) ?: continue
            pressed++
            if (answer != NOTHING) continue
            open(page)
            if (press(control, found.controls, SECOND_WAIT) != NOTHING) continue
            if (!answersAfterAnother(page, control, found.controls)) silent += control
        }
        tell(page, silent, found.controls)
    }

    /** One of every kind of button, the page's own order kept: a list of forty things has forty buttons that do the same. */
    private fun chosen(controls: List<PageControl>): List<PageControl> {
        val rows = controls.groupBy { it.beside }
        val (looks, buttons) = controls.filter(ControlWords::worthAPress).partition { it.looksOnly }
        val once = buttons.distinctBy { it.name } + looks.groupBy { it.beside }.flatMap { (_, row) -> row.take(ALIKE) }
        return once.filter { control ->
            known.add("${control.looksOnly} ${control.name} in ${rows.getValue(control.beside).map { it.name }}")
        }
    }

    /**
     * Presses [control], one of [all] when the page was first read, on the page as it is now: what came of it, [NOTHING], or null
     * when it is not there now or cannot be pressed.
     */
    private suspend fun press(
        control: PageControl,
        all: List<PageControl>,
        wait: Duration,
    ): String? {
        fun List<PageControl>.alike() = filter { it.name == control.name && it.looksOnly == control.looksOnly }
        val place = all.alike().indexOf(control)
        val now =
            session
                .pageControls()
                ?.controls
                .orEmpty()
                .alike()
        val there = now.getOrNull(place)?.takeIf { it.passed == null } ?: return null
        return try {
            trace.paced("press '${control.name}'", { it }) { session.pressAndWatch(there.selector, moving, wait) ?: NOTHING }
        } catch (e: BrowserActionException) {
            // Something lies over it, or it went away: other checks tell that.
            null
        }
    }

    /** Whether [control] answers once the one beside it was pressed: it was the choice that stood already. */
    private suspend fun answersAfterAnother(
        page: String,
        control: PageControl,
        all: List<PageControl>,
    ): Boolean {
        if (control.looksOnly) return false
        val others = all.filter { it.beside == control.beside && it.name != control.name && ControlWords.worthAPress(it) }
        for (other in others.take(ALIKE)) {
            open(page)
            val answer = press(other, all, FIRST_WAIT)
            if (answer == null || answer == NOTHING) continue
            // The other one led away, so the two are no choice between views of this page.
            if (ShownList.pathOf(trace.currentUrl()) != ShownList.pathOf(trace.addressOf(page))) return false
            // Not told when it is gone now: nobody can say what it would do.
            if (press(control, all, SECOND_WAIT) != NOTHING) return true
        }
        return false
    }

    private suspend fun tell(
        page: String,
        silent: List<PageControl>,
        all: List<PageControl>,
    ) {
        if (silent.isEmpty()) return
        if (firstFailing == null) firstFailing = page
        val where = trace.addressOf(page)
        val (looks, buttons) = silent.partition { it.looksOnly }
        buttons.forEach { problems += "$where: '${it.name}' does nothing when it is pressed" }
        looks.groupBy { it.beside }.values.forEach { row ->
            val like = all.count { it.looksOnly && it.beside == row.first().beside }
            val more = if (like > row.size) " (and ${like - row.size} more like it)" else ""
            problems += "$where: ${row.joinToString { "'${it.name.take(MAX_NAME)}'" }}$more looks like something to press, but does nothing"
        }
    }

    private suspend fun outcome(): ActionOutcome {
        val rest =
            listOfNotNull(
                unread.entries.joinToString("; ") { (page, why) -> "$page was not looked at: $why" }.ifEmpty { null },
                "$leftOver more were not pressed for want of time".takeIf { leftOver > 0 },
            ).joinToString("; ").let { if (it.isEmpty()) "" else " $it." }
        if (problems.isNotEmpty()) {
            // The step's evidence is the page with the first silent button.
            firstFailing?.let { trace.opens(it) }
            trace.captureScreenshot()
            return failed(FailureReason.CONTROL_DEAD, "${problems.size} problem(s): ${problems.take(MAX_LISTED).joinToString("; ")}.$rest")
        }
        if (pressed == 0) return succeeded("$NOT_JUDGED the buttons of ${pages.joinToString()}: none could be tried.$rest")
        return succeeded("Pressed $pressed button(s) of ${pages.size - unread.size} page(s): each did something.$rest")
    }

    private companion object {
        const val NOTHING = "nothing happened"

        /** Longer than the usual five seconds a slide or a notice stands. */
        val WATCHED = 5500.milliseconds
        val DRAWN = 700.milliseconds
        val FIRST_WAIT = 1200.milliseconds
        val SECOND_WAIT = 3.seconds
        val LEAVING = 10.seconds
        const val ALIKE = 2
        const val MAX_NAME = 60
        const val MAX_LISTED = 12
    }
}
