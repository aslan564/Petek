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

import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.ListControl
import az.petek.browser.domain.RangeFilter
import az.petek.browser.domain.VisitCounters
import az.petek.browser.domain.mutationsSeen
import az.petek.evidence.domain.StepStatus
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

private val logger = KotlinLogging.logger {}

/** Works the list of one page for `list_checks`: opens it, presses what stands beside it and waits until its rows stand still. */
internal class ListDriver(
    private val trace: RunTrace,
    private val page: String,
    private val named: String?,
) {
    private val session get() = trace.runtime.session
    private var mark: String? = named
    private var address = ""
    private var base: Pair<List<String>, Int?>? = null
    private var asked: Set<String> = emptySet()

    /** Whether a press since [stopped] was last asked left the list as it was. */
    private var stoodStill = false

    /** The sockets the page wants by only being opened. */
    private var usual: Set<String> = emptySet()

    /** Whether the page asks for an open connection whenever it is opened. */
    val connects: Boolean get() = usual.isNotEmpty()

    /** What was stopped and not asked for yet. */
    private val pending = mutableListOf<String>()
    private var passedOver: Set<String> = emptySet()

    /** The most rows the page showed at once: a view with fewer is no full page of a longer list. */
    var most = 0
        private set

    /** Opens the page for the first time; null when it shows no list. */
    suspend fun first(): ListView? {
        val since = trace.now()
        trace.open(page)
        address = trace.currentUrl()
        val shown = settled(null) ?: empty()
        // One a lost browser sent is not among them, and is held back then.
        asked = session.mutationsSeen(since).map { "${it.method} ${it.origin.orEmpty()}${it.path}" }.toSet()
        val view = shown?.takeIf { it.facts.mark.isNotEmpty() } ?: return null
        mark = view.facts.mark
        passedOver = ListView.strangers(view.facts.lines, view.facts.rows.size)
        base = view.ids to view.stated?.total
        return view
    }

    /** The page of a list with nothing in it, by its own words, or of a search alone: what stands beside the list can be asked. A list asked for by [named] is not another one. */
    private suspend fun empty(): ListView? {
        mark = NO_LIST
        return settled(null)?.takeIf { it.isEmptyList || (named == null && it.isSearchOnly) }
    }

    /** Keeps the page from changing anything from now on; why it cannot be judged so, or null. */
    suspend fun hold(): String? {
        if (!trace.act("let the page change nothing on the site") { session.holdWrites(asked) }) {
            return "the browser cannot keep $page from changing something"
        }
        noteOpening()
        // A page that had no list to begin with loses none.
        if (usual.isEmpty() || base == null) return null
        val view = settled(null)
        noteOpening()
        return "$page does not show its list without its open connection".takeIf { view == null || view.ids to view.stated?.total != base }
    }

    private suspend fun collect(): List<String> = session.stoppedWrites().also { pending += it }

    /** Tells what the page just opened wants by itself: a socket for that is no trial's. For who opens the page by itself, too. */
    suspend fun noteOpening() {
        usual = usual + collect().filter { it.startsWith(SOCKET) }
    }

    /**
     * What was stopped since this was last asked, without what only counts visits and what every opening wants. What merely looks
     * like a counter (`/api/events`) counts as one only when the list showed something else all the same: a list that stood still
     * may have asked for its rows there.
     */
    suspend fun stopped(): List<String> {
        collect()
        val all = pending.toList().also { pending.clear() }
        val moved = !stoodStill
        stoodStill = false
        return all.filterNot {
            it in usual || (!it.startsWith(SOCKET) && (VisitCounters.covers(it) || (moved && VisitCounters.probablyCovers(it, address))))
        }
    }

    /**
     * What a press showed. A page that lives by a socket may ask for its rows there: that nothing came says nothing then.
     */
    private fun ListView?.after(from: ListView): ListView? {
        val same = this?.sameAs(from) == true
        if (same) stoodStill = true
        return takeUnless { usual.isNotEmpty() && same }
    }

    /**
     * For who presses by itself: the list is the same after a choice as before it. Whether it may have asked for its rows by the
     * connection that is held back; what looks like a counter only counts as one no more ([stopped]).
     */
    fun stoodStill(): Boolean {
        stoodStill = true
        return usual.isNotEmpty()
    }

    /** Lets the tester's browser write again, whatever ended the checks: the steps after this one need it. */
    suspend fun release() =
        withContext(NonCancellable) {
            try {
                // What the page puts off for a moment must not go out behind the last trial.
                leave()
            } catch (e: BrowserActionException) {
                logger.debug { "The page was not left before writes were let out again: ${e.message}" }
            } finally {
                session.releaseWrites()
                if (usual.isNotEmpty()) reconnect()
            }
        }

    /** The page was refused its socket; the steps after this one find it as a visitor does. */
    private suspend fun reconnect() =
        try {
            trace.act("open the page as visitors see it") { session.reload() }
        } catch (e: BrowserActionException) {
            logger.debug { "The page was not opened again: ${e.message}" }
        }

    private suspend fun leave() =
        try {
            trace.act("leave the page as it was") { session.reload() }
        } catch (_: BrowserActionException) {
            trace.act("leave the page") { session.navigate("about:blank") }
        }

    private suspend fun requireHold() {
        if (!session.stillHoldsWrites()) throw BrowserActionException("the browser can no longer keep the page from changing something")
    }

    /** Whether [selector], which says [label], would do something to the list instead of showing it otherwise; that is never pressed. */
    private suspend fun isAct(
        selector: String,
        label: String,
        sends: Boolean = false,
    ): Boolean {
        val said = WORDS.mapNotNull { trace.attribute(selector, it) } + label + session.readText(trace.selector(selector)).orEmpty()
        val address = trace.attribute(selector, "href") ?: trace.attribute(selector, "formaction")
        val act =
            said.any { if (sends) ListActs.sends(it) else ListActs.does(it) } ||
                (address != null && ListActs.does("", address, trace.currentUrl()))
        if (act) trace.note("press ${trace.describe(selector)}", StepStatus.SKIPPED, "not pressed: it looks like it changes something")
        return act
    }

    /** The page opened anew, showing the list the step began with. */
    suspend fun start(): ListView {
        collect()
        trace.openUrl(address)
        requireHold()
        val view = settled(null)
        noteOpening()
        if (view == null || view.ids to view.stated?.total != base) throw ListChanged()
        return view
    }

    /** The list at [address], opened as a visitor's link opens it. */
    suspend fun visit(address: String): ListView? {
        trace.openUrl(address)
        return settled(null)
    }

    suspend fun press(
        selector: String,
        from: ListView,
        label: String = "",
        sends: Boolean = false,
    ): ListView? {
        if (isAct(selector, label, sends)) return null
        trace.click(selector)
        return settled(from).after(from)
    }

    /** What the menu [control] offers once it is open; one that offers nothing until somebody types gets the tester's own name. */
    suspend fun items(
        control: ListControl,
        from: ListView,
    ): List<ListControl> {
        fun ListView?.offered() =
            this
                ?.facts
                ?.controls
                .orEmpty()
                .filter { it.type == ListControl.Type.ITEM }
        val offered = press(control.selector, from).offered()
        val own =
            trace.runtime.identity.email
                .substringBefore('@')
        if (offered.any { !Choice.isAll(it.label) } || own.isBlank() || !trace.isVisible(TYPED_INTO)) return offered
        trace.fill(TYPED_INTO, own)
        return settled(from).offered().filter { it.label.contains(own, ignoreCase = true) }
    }

    /** Makes [choice] and applies it where the page wants a button for that. */
    suspend fun choose(
        choice: Choice,
        from: ListView,
    ): ListView? {
        val control = choice.control
        if (control.type == ListControl.Type.SELECT) {
            // The words are read before the value, and a value may be the words of another option.
            if (ListActs.does(choice.name)) return null
            val label = control.options.firstOrNull { it.value == choice.value }?.label
            trace.select(control.selector, label?.takeIf { it.isNotBlank() } ?: choice.value.orEmpty())
        } else {
            if (isAct(control.selector, control.label)) return null
            trace.click(control.selector)
        }
        val seen = settled(from)
        val submit = control.submit ?: return seen.after(from)
        if (seen == null || !seen.sameAs(from)) return seen
        // Something has to be pressed, and nobody can tell what.
        if (submit.isEmpty()) return null
        return if (trace.isVisible(submit)) press(submit, from, sends = true) else seen.after(from)
    }

    suspend fun search(
        word: String,
        from: ListView,
    ): ListView? {
        val field = from.facts.search ?: return null
        trace.fill(field.selector, word)
        val seen = settled(from)
        if (seen == null || !seen.sameAs(from)) return seen
        field.submit?.let { submit ->
            if (submit.isEmpty()) return null
            if (trace.isVisible(submit)) return press(submit, from, sends = true)
            // The key presses the button that is not shown.
            if (isAct(submit, "", sends = true)) return null
        }
        trace.press(field.selector, "Enter")
        return settled(from).after(from)
    }

    suspend fun reload(): ListView? {
        trace.act("reload the page") { session.reload() }
        requireHold()
        return settled(null)
    }

    suspend fun back(): ListView? {
        trace.back()
        return settled(null)
    }

    /** The open pairs of fields that narrow the list to the numbers between them. */
    suspend fun ranges(): List<RangeFilter> = session.rangeFilters()

    /** Types [least] and [most] into [range] and applies them; null when they cannot be applied for sure. */
    suspend fun narrow(
        range: RangeFilter,
        least: String,
        most: String,
        from: ListView,
    ): ListView? {
        val submit = range.submit
        // Nothing is typed where it cannot be applied: some pages act on the typing alone.
        if (submit != null && (submit.isEmpty() || !trace.isVisible(submit) || isAct(submit, "", sends = true))) return null
        trace.fill(range.least, least)
        trace.fill(range.most, most)
        if (submit != null) {
            // Where typing draws the form anew, the same place may hold another button now.
            if (trace.isHeldBack(submit) || ranges().none { it.submit == submit }) return null
            return press(submit, from, sends = true)
        }
        val typed = settled(from)
        // A page that applies each field by itself has the first one alone by now, and may have been opened anew.
        val now = again(range)?.takeIf { it.submit == null } ?: return null
        if (typedIn(now.most) != most) trace.fill(now.most, most)
        val still = again(now)?.takeIf { it.submit == null } ?: return null
        trace.press(still.most, "Enter")
        val entered = settled(typed ?: from)
        // Some take a field only once it is left.
        again(range)?.takeIf { !typedIn(it.most).isNullOrBlank() }?.let { trace.press(it.most, "Tab") }
        return settled(entered ?: from).after(from)
    }

    /** [range] as it stands on the page now: in its place, or under its name. */
    suspend fun again(range: RangeFilter): RangeFilter? {
        val all = ranges().filter { it.name == range.name }
        return all.firstOrNull { it.least == range.least && it.most == range.most } ?: all.singleOrNull()
    }

    /** Whether the page says that it does not take what was typed. */
    suspend fun refuses(): Boolean = trace.isVisible(REFUSAL)

    /** What stands in the field [selector] now. */
    suspend fun typedIn(selector: String): String? = session.fieldValue(selector)

    /** The `value` attribute of the field [selector]: what the page wrote there, whatever was typed over it since. */
    suspend fun valueAttribute(selector: String): String? = trace.attribute(selector, "value")

    /** Every line a visitor reads on the page, any number but none at all alike: times and counters differ between two looks. */
    suspend fun lines(): Set<String> =
        session
            .readText("body")
            .orEmpty()
            .lines()
            .map { line -> line.trim().replace(NUMBER) { if (it.value.all { sign -> sign == '0' || !sign.isDigit() }) NONE else "1" } }
            .filter { it == NONE || it.any(Char::isLetter) }
            .toSet()

    /** The list as it was after its row [opened] was opened and left again. */
    class Returned(
        val view: ListView,
        val opened: String,
    )

    /** Opens the first row that has a link which only opens a page of its own and goes back; null when none has. */
    suspend fun openAndBack(from: ListView): Returned? {
        val here = trace.currentUrl()
        val (row, link) = ListActs.opening(from.facts.rows, here) ?: return null
        val path = ShownList.pathOf(here)
        trace.click(link.selector)
        repeat(MAX_OPENING) { if (ShownList.pathOf(trace.currentUrl()) == path) delay(GAP) }
        if (ShownList.pathOf(trace.currentUrl()) == path) return null
        trace.back()
        return settled(null)?.takeIf { ShownList.pathOf(it.address) == path }?.let { Returned(it, ListView.idOf(row)) }
    }

    /**
     * The list once it stands still. After a press it is given longer while nothing differs [from] before: some pages wait
     * a moment before they ask the site.
     */
    suspend fun settled(from: ListView?): ListView? {
        var last: ListView? = null
        var calm = 0
        repeat(MAX_LOOKS) {
            delay(GAP)
            val shown = session.listFacts(mark)
            val here = trace.currentUrl()
            val now = shown?.let { ListView(ListActs.without(it, here), here, passedOver) }
            val waiting = session.networkObservation().pendingCalls > 0 || now?.facts?.busy == true
            val same = if (now == null) last == null else last?.sameAs(now) == true
            calm = if (same && !waiting) calm + 1 else 0
            last = now
            val enough = if (now == null || (from != null && now.sameAs(from)) || now.ids.isEmpty()) LONG_CALM else CALM
            if (calm >= enough) {
                most = maxOf(most, now?.ids?.size ?: 0)
                return now
            }
        }
        // It never came to rest, so it is not known what it shows.
        return null
    }

    private fun ListView.sameAs(other: ListView): Boolean =
        ids == other.ids && address == other.address && facts.lines == other.facts.lines && facts.columns == other.facts.columns &&
            facts.rows.map { it.text } == other.facts.rows.map { it.text } && facts.lost == other.facts.lost

    companion object {
        /** How [lines] writes a count of zero. */
        const val NONE = "0"

        private val GAP = 200.milliseconds
        private const val REFUSAL = "[role=alert], [aria-invalid=true]"
        private const val SOCKET = "WEBSOCKET "

        /** Gives nothing back, so a page cannot make it slow or deep with a long row of numbers. */
        private val NUMBER = Regex("\\d++(?:[.,:]\\d++)*+")
        private val WORDS = listOf("value", "name", "title", "aria-label")
        private const val CALM = 2

        /** A mark no list has. */
        private const val NO_LIST = "{\"kind\":\"none\"}"
        private const val LONG_CALM = 6
        private const val MAX_LOOKS = 60
        private const val MAX_OPENING = 15

        /** The field an open menu puts the cursor in. */
        private const val TYPED_INTO = "input:focus"
    }
}
