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

import az.petek.browser.domain.ListControl
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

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
    private var everStopped = false

    /** The most rows the page showed at once: a view with fewer is no full page of a longer list. */
    var most = 0
        private set

    /** Opens the page for the first time; null when it shows no list. */
    suspend fun first(): ListView? {
        val since = trace.now()
        trace.open(page)
        address = trace.currentUrl()
        val view = (settled(null) ?: empty())?.takeIf { it.facts.mark.isNotEmpty() } ?: return null
        mark = view.facts.mark
        base = view.ids to view.stated?.total
        asked = session.mutations(since).map { "${it.method} ${it.origin.orEmpty()}${it.path}" }.toSet()
        return view
    }

    /** The page of a list with nothing in it, by its own words; what stands beside the list can be asked all the same. */
    private suspend fun empty(): ListView? {
        mark = NO_LIST
        return settled(null)?.takeIf { it.isEmptyList }
    }

    suspend fun hold(): Boolean = trace.act("let the page change nothing on the site") { session.holdWrites(asked) }

    /** What was stopped since this was last asked, without what only counts visits. */
    suspend fun stopped(): List<String> {
        val all = session.stoppedWrites()
        if (all.isNotEmpty()) everStopped = true
        return all.filterNot(COUNTS_VISITS::containsMatchIn)
    }

    suspend fun release() {
        stopped()
        // A page that still wants to send something is left first.
        if (everStopped) trace.act("leave the page as it was") { session.reload() }
        session.releaseWrites()
    }

    /** The page opened anew, showing the list the step began with. */
    suspend fun start(): ListView {
        trace.openUrl(address)
        val view = settled(null)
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
    ): ListView? {
        trace.click(selector)
        return settled(from)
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
            val label = control.options.firstOrNull { it.value == choice.value }?.label
            trace.select(control.selector, label?.takeIf { it.isNotBlank() } ?: choice.value.orEmpty())
        } else {
            trace.click(control.selector)
        }
        val seen = settled(from)
        val submit = control.submit ?: return seen
        if (seen == null || !seen.sameAs(from) || !trace.isVisible(submit)) return seen
        return press(submit, from)
    }

    suspend fun search(
        word: String,
        from: ListView,
    ): ListView? {
        val field = from.facts.search ?: return null
        trace.fill(field.selector, word)
        val seen = settled(from)
        if (seen == null || !seen.sameAs(from)) return seen
        field.submit?.takeIf { trace.isVisible(it) }?.let { return press(it, from) }
        trace.press(field.selector, "Enter")
        return settled(from)
    }

    suspend fun reload(): ListView? {
        trace.act("reload the page") { session.reload() }
        return settled(null)
    }

    suspend fun back(): ListView? {
        trace.back()
        return settled(null)
    }

    /** What stands in the field [selector] now. */
    suspend fun typedIn(selector: String): String? = session.fieldValue(selector)

    /** Opens the first row that opens a page of its own and goes back; null when none does. */
    suspend fun openAndBack(from: ListView): ListView? {
        val link = from.facts.rows.firstNotNullOfOrNull { it.link } ?: return null
        val path = ShownList.pathOf(trace.currentUrl())
        trace.click(link)
        repeat(MAX_OPENING) { if (ShownList.pathOf(trace.currentUrl()) == path) delay(GAP) }
        if (ShownList.pathOf(trace.currentUrl()) == path) return null
        trace.back()
        return settled(null)?.takeIf { ShownList.pathOf(it.address) == path }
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
            val now = session.listFacts(mark)?.let { ListView(it, trace.currentUrl()) }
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

    private companion object {
        val GAP = 200.milliseconds
        const val CALM = 2

        /** A mark no list has. */
        const val NO_LIST = "{\"kind\":\"none\"}"
        const val LONG_CALM = 6
        const val MAX_LOOKS = 60
        const val MAX_OPENING = 15

        /** The field an open menu puts the cursor in. */
        const val TYPED_INTO = "input:focus"
        val COUNTS_VISITS =
            Regex(
                "/(?:[^ ]*[-_/.])?(?:collect|track|tracking|analytics|telemetry|metrics|beacon|rum|vitals)(?:$|[-_/.?])",
                RegexOption.IGNORE_CASE,
            )
    }
}
