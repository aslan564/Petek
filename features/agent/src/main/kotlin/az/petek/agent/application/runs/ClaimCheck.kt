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

import az.petek.agent.application.runs.RowClaims.oneLine
import az.petek.agent.application.runs.RowClaims.plain
import az.petek.agent.domain.AgentAction
import az.petek.agent.domain.Claim
import az.petek.agent.domain.Comparison
import az.petek.agent.domain.FailedRequests
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.Relation
import az.petek.agent.domain.SuspicionDesk
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.ListControl
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.PageSnapshot
import az.petek.browser.domain.awaitDrawn
import az.petek.browser.domain.saysLoading
import az.petek.core.security.ProductionHosts
import az.petek.evidence.domain.StepStatus
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Tries what a tester suspects on [page]: it makes the tester's own actions again on the page opened anew, each on a page that
 * stands still, and looks up the claim by code. Only what is wrong twice in the same way is a finding; a claim that needs a
 * request that was held back, or that the page gives no sure answer to, is not judged.
 *
 * [driver] has opened the page and holds back what could change something. When it no longer can, [refusal] and [check] throw a
 * [RunFailure]: nothing more is pressed, and what was confirmed before stays in [confirmed].
 */
internal class ClaimCheck(
    private val trace: RunTrace,
    private val page: String,
    private val driver: ListDriver,
) : SuspicionDesk {
    private val session get() = trace.runtime.session
    private val made = mutableListOf<MadeAction>()

    /** The address the tester opened instead of [page]. */
    private var elsewhere: String? = null
    private val home get() = trace.addressOf(page)

    /** What was suspected already, and after which actions. */
    private val tried = mutableSetOf<Triple<Claim, String?, List<String>>>()

    /** An action was made that cannot be made again, so nothing about the page as it stands can be tried. */
    private var lostTrack = false

    /** The page as it stood still last, since it was opened anew. */
    private var shown: PageSnapshot? = null
    private var opened = trace.now()

    /** What was wrong both times, in the words of the report. */
    val confirmed = mutableListOf<String>()

    /** Claims that code could answer, right or wrong. */
    var judged = 0
        private set
    var untold = 0
        private set

    override suspend fun refusal(
        action: AgentAction,
        snapshot: PageSnapshot,
    ): String? {
        requireHold()
        return when (action) {
            is AgentAction.UploadFile -> {
                "No file is attached while looking for mistakes."
            }

            is AgentAction.Navigate -> {
                LOOKING.takeIf { ListActs.asksForDeed(action.url, home) }
            }

            is AgentAction.Select -> {
                LOOKING.takeIf { ListActs.does(action.option) && !ClaimWords.onlyCompares(action.option) }
            }

            is AgentAction.Click -> {
                LOOKING.takeIf { snapshot.element(action.ref)?.let(::mayAct) == true }
            }

            // A form filled in at once chooses its options by the same words.
            is AgentAction.Type -> {
                LOOKING.takeIf {
                    snapshot.element(action.ref)?.tag == "select" && ListActs.does(action.text) &&
                        !ClaimWords.onlyCompares(action.text)
                }
            }

            is AgentAction.Press -> {
                LOOKING.takeIf { snapshot.element(action.ref)?.let(::mayAct) == true }
            }

            else -> {
                null
            }
        }
    }

    private fun PageSnapshot.element(ref: Int): PageElement? = reachable.firstOrNull { it.ref == ref }

    /**
     * What a plain link leads to is judged by its address when it is asked for; what a button does without a page of its own is
     * seen by nobody but its name.
     */
    private fun mayAct(element: PageElement): Boolean {
        // "Is empty" in a menu asks for the empty ones.
        val asks = element.role !in PRESSED && ClaimWords.onlyCompares(element.name)
        val said =
            listOfNotNull(
                element.name.takeUnless { asks },
                element.description,
                element.value.takeIf {
                    element.tag == "input" &&
                        element.role == BUTTON
                },
            )
        if (element.role !in PRESSED) return said.any(ListActs::does)
        if (element.inDialog && ClaimWords.closes(element.name)) return false
        return said.any(ListActs::sends) && !ClaimWords.narrows(element.name)
    }

    override fun did(
        action: AgentAction,
        text: String?,
        snapshot: PageSnapshot,
    ) {
        if (action is AgentAction.Navigate) {
            elsewhere = action.url
            made.clear()
            lostTrack = false
            return
        }
        val changes =
            action is AgentAction.Click || action is AgentAction.Press || action is AgentAction.Type || action is AgentAction.Select
        if (!changes) return
        MadeAction.of(action, text, snapshot)?.let(made::add) ?: run { lostTrack = true }
    }

    override suspend fun check(claim: Claim): String {
        requireHold()
        if (!tried.add(
                Triple(
                    claim.copy(note = ""),
                    elsewhere,
                    made.map {
                        it.said
                    },
                ),
            )
        ) {
            return "You suspected this already; look for something else."
        }
        val name = "suspicion ${claim.relation.key} ${listOf(claim.text, claim.column, claim.value).filter { it.isNotEmpty() }}"
        val answer =
            when {
                lostTrack -> Answer.Untold("one of the actions before it cannot be made again")
                made.isEmpty() && claim.relation !in STANDING -> Answer.Untold("nothing was done on the page yet")
                else -> twice(claim)
            }
        val steps = made.joinToString(", then ") { it.said }.ifEmpty { "nothing" }
        val said =
            when (answer) {
                is Answer.Wrong -> {
                    judged++
                    trace.note(name, StepStatus.FAILED, "seen twice after $steps: ${answer.words}. ${claim.note}")
                    trace.captureScreenshot()
                    confirmed += "on ${elsewhere?.let(ShownList::pathOf) ?: home}, after $steps: ${answer.words}"
                    "Confirmed by code: ${answer.words}. It is in the report; look for another mistake."
                }

                is Answer.Right -> {
                    judged++
                    trace.note(name, StepStatus.PASSED, "not so: ${answer.words}")
                    "Not so: ${answer.words}."
                }

                is Answer.Untold -> {
                    untold++
                    trace.note(name, StepStatus.SKIPPED, "not judged: ${answer.why}")
                    "Code cannot tell: ${answer.why}."
                }
            }
        made.clear()
        lostTrack = false
        val anew =
            try {
                reopen()
                "The page was opened anew."
            } catch (e: BrowserActionException) {
                "The page could not be opened anew: ${e.message}"
            } catch (e: Lost) {
                "The page was opened anew, but ${e.why}."
            }
        // What the page says stands in one line: it must not look like more of the harness's own words.
        return "$said $anew".oneLine(MOST_SAID)
    }

    private suspend fun twice(claim: Claim): Answer {
        val first = attempt(claim)
        if (first !is Answer.Wrong) return first
        val second = attempt(claim)
        return if (second is Answer.Wrong && second.key == first.key) second else Answer.Untold("it was seen once only")
    }

    private suspend fun attempt(claim: Claim): Answer {
        driver.stopped()
        val answer =
            try {
                look(claim)
            } catch (e: Lost) {
                Answer.Untold(e.why)
            } catch (e: BrowserActionException) {
                Answer.Untold("the browser could not do it again: ${e.message}")
            } catch (e: RunFailure) {
                if (e.reason in OVER) throw e
                Answer.Untold(e.message)
            }
        val stopped = driver.stopped()
        if (stopped.isEmpty()) return answer
        return Answer.Untold("the page wanted to send ${stopped.distinct().take(MAX_NAMED).joinToString()}, which this step holds back")
    }

    private suspend fun look(claim: Claim): Answer {
        reopen()
        return when (claim.relation) {
            Relation.BACK -> back(claim.text)
            Relation.RELOAD -> reload(claim.text)
            Relation.BREAKS -> breaks()
            Relation.FINDS -> finds(claim.text)
            Relation.ROWS_OBEY -> rowsObey(claim)
            Relation.COUNT, Relation.SUM -> number(claim)
        }
    }

    /** Whether what a page without a list shows may come by the connection it always opens. */
    private suspend fun livesByConnection(): Boolean = driver.connects && session.listFacts(null)?.rows.isNullOrEmpty()

    private suspend fun back(text: String): Answer {
        if (chosenAt(text) < 0) return notChosen(text)
        made.dropLast(1).forEach { again(it) }
        val before = standing()
        val since = trace.now()
        val after = again(made.last())
        if (after.url == before.url) return Answer.Untold("the last action did not lead to another address")
        if (after.standing(text) <= before.standing(text)) return Answer.Untold("no control shows \"$text\" after it")
        // After a page of its own was loaded, it is the browser that fills in the fields again on the way back.
        if (session.health(since, Duration.INFINITE).lastPage != null) return Answer.Untold("it opened a page of its own")
        trace.back()
        val returned = still(after)
        if (returned.url != before.url) return Answer.Untold("going back did not lead to the address before it")
        if (returned.standing(text) <= before.standing(text)) return Answer.Right("going back takes \"$text\" away")
        if (livesByConnection()) return LIVES_ELSEWHERE
        return Answer.Wrong(
            "back ${text.plain()}",
            "after going back to ${ShownList.pathOf(returned.url)} the page still shows \"$text\" as chosen, as if nobody had gone back",
        )
    }

    private suspend fun reload(text: String): Answer {
        val at = chosenAt(text)
        if (at < 0) return notChosen(text)
        made.take(at).forEach { again(it) }
        val without = standing()
        val with = again(made[at])
        made.drop(at + 1).forEach { again(it) }
        val before = standing()
        val asksForIt = isAskedFor(made[at], text, without.url, with.url, before.url)
        if (!asksForIt) return Answer.Untold("the address does not say \"$text\", so a reload may forget it")
        if (before.standing(text) == 0) return Answer.Untold("no control shows \"$text\"")
        val rows = list(null)
        val empty = made[at].valueOn(without)
        trace.act("reload the page") { session.reload() }
        val after = still()
        if (after.url != before.url) return Answer.Untold("the reload led to another address")
        if (after.standing(text) > 0 ||
            after.elements.any { it.role !in OFFERS && it.value?.let { said -> saysTheSame(said, text) } == true }
        ) {
            return Answer.Right("\"$text\" is there after a reload")
        }
        val kept = made[at].valueOn(after)
        if (!kept.isNullOrBlank() && kept != empty) return Answer.Untold("after a reload its field says \"$kept\"")
        // An empty field above rows that are still the chosen ones, or beside words that name the choice, loses nothing;
        // nor do fewer of them, where more were asked for before.
        val now = list(rows?.facts?.mark)
        val lost = if (rows == null || now == null) !ClaimWords.isIn(after.visibleText, text) else !rows.ids.containsAll(now.ids)
        if (!lost) return Answer.Untold("the page may still go by \"$text\" after a reload")
        if (livesByConnection()) return LIVES_ELSEWHERE
        return Answer.Wrong("reload ${text.plain()}", "${ShownList.pathOf(after.url)} opened again does not show \"$text\" any more")
    }

    /**
     * Whether the [last] address promises [text], chosen by [chooser]: something in it that was not there before the choice
     * ([without]) says the text, or has a key about the field, or is the only key that came [with] the choice and one that lists
     * filter by (`?status=3`). A key that sorts promises only what it says.
     */
    private fun isAskedFor(
        chooser: MadeAction,
        text: String,
        without: String,
        with: String,
        last: String,
    ): Boolean {
        val new = partsOf(last) - partsOf(without).toSet()
        val own = new.filter(partsOf(with).toSet()::contains).filterNot { ListActs.LOOKS.matches(it.key) }
        val names = ListActs.keyWords("${chooser.field} ${chooser.section}")

        fun isAbout(part: AddressPart) = ListActs.keyWords(part.key).let { key -> ListActs.maySift(key) && key.any(names::contains) }

        fun says(part: AddressPart) = ClaimWords.isIn(part.text, text) && (!ListActs.LOOKS.matches(part.key) || text.any(Char::isLetter))
        return new.any { isAbout(it) || says(it) } || own.singleOrNull()?.let { it.isState || ListActs.sifts(it.key) } == true
    }

    /** A `key=value` of an address, a path (which has no key), or a whole [isState] nobody can read. */
    private data class AddressPart(
        val key: String,
        val text: String,
        val isState: Boolean = false,
    )

    /** The path of [address] and its keys with their values, those of its `#…` too, but for where in the list it stands. */
    private fun partsOf(address: String): List<AddressPart> {
        val state = ListActs.decoded(address.substringAfter('#', "")).trimEnd('=')
        // The name of a part of the page is long too, but is not written like this.
        val isState =
            state.length > MOST_PART && state.all { it.isLetterOrDigit() || it in "+_" } &&
                listOf(Char::isDigit, Char::isUpperCase, Char::isLowerCase).all { state.any(it) }
        if (isState) return partsOf(address.substringBefore('#')) + AddressPart("", state, isState = true)
        val shown = address.substringAfter('#', "").takeIf { '=' in it || '/' in it }
        return listOfNotNull(address.substringBefore('#').substringAfter("://").substringAfter('/', ""), shown)
            .flatMap { it.split('?', '&') }
            .map { part -> ListActs.decoded(part).trim('/') }
            .filterNot { it.isEmpty() || it.substringAfter('=', "-").isEmpty() }
            .map { AddressPart(if ('=' in it) it.substringBefore('=') else "", it) }
            .filterNot { ListActs.PAGING.matches(it.key) }
    }

    /** `10,000` is `10000`, and 01.05.2024 is 2024-05-01. */
    private fun saysTheSame(
        said: String,
        text: String,
    ): Boolean =
        (ClaimWords.isIn(said, text) && ClaimWords.isIn(text, said)) ||
            (ListValues.numbers(listOf(said, text)) + ListValues.dates(listOf(said, text)).map { read -> read.map(Long::toBigDecimal) })
                .any { (one, other) -> one.compareTo(other) == 0 }

    private fun notChosen(text: String) = Answer.Untold("\"$text\" was neither typed nor chosen, or something else was in its place later")

    /** The action that chose [text] and still [stands]; -1 for none. */
    private fun chosenAt(text: String): Int =
        made.indices.lastOrNull { at -> made[at].chosen.any { it.plain() == text.plain() } && stands(at) } ?: -1

    /** Whether nothing later took back what action [at] chose: another choice in its field, a second press, "Clear". */
    private fun stands(at: Int): Boolean =
        made.take(at).count { made[at].repeats(it) } % 2 == 0 &&
            made.drop(at + 1).none { it.replaces(made[at]) || it.repeats(made[at]) || it.clears }

    /** Whether what action [at] chose may still be chosen beside the rest. */
    private fun mayStand(at: Int): Boolean =
        made.take(at).count { made[at].repeats(it) } % 2 == 0 &&
            made.drop(at + 1).none { it.replaces(made[at]) || it.repeats(made[at]) || it.clears(made[at]) }

    private suspend fun breaks(): Answer {
        val onOpening = broken()
        if (made.isEmpty()) {
            if (onOpening.isEmpty()) return Answer.Right("the site answered everything the page asked")
            return broke(onOpening)
        }
        made.forEach { again(it) }
        val since = broken() - onOpening
        if (since.isNotEmpty()) return broke(since)
        if (onOpening.isNotEmpty()) return Answer.Untold("the page breaks already when it opens; suspect that before doing anything")
        return Answer.Right("the site answered everything")
    }

    private fun broke(on: Set<String>) =
        Answer.Wrong(on.sorted().toString(), "the site answered with an error: ${on.take(MAX_NAMED).joinToString()}")

    private suspend fun broken(): Set<String> {
        val health = session.health(trace.pageSince(opened), Duration.INFINITE)
        val page = health.lastPage?.takeIf { it.broken }?.describe()
        return (listOfNotNull(page) + FailedRequests.serverErrors(health.failedRequests)).toSet()
    }

    private suspend fun rowsObey(claim: Claim): Answer {
        val valued = claim.comparison?.needsValue == true
        val at = if (valued) chosenAt(claim.value) else made.indices.lastOrNull { made[it].asksForEmpty && stands(it) } ?: -1
        if (at < 0) return if (valued) notChosen(claim.value) else Answer.Untold("nothing that was used asks for what is empty")
        val trail = follow(made) ?: return NO_LIST
        val after = trail.last ?: return Answer.Untold("the list is not there any more")
        if (valued &&
            !inForce(claim.value, after, made[at])
        ) {
            return Answer.Untold("nothing on the page shows that \"${claim.value}\" is chosen")
        }
        if (!applied(trail, at)) return Answer.Untold("the list shows the same rows as before the choice, or changed for another reason")
        if (trail.before[at]?.hasRowsOf(after) == true && driver.stoodStill()) return LIVES_ELSEWHERE
        return RowClaims.rowsObey(claim, after, choosing(at, claim.comparison, after))
    }

    /** Whether the list went by action [at] when it was made, or by a button that applies it. */
    private fun applied(
        trail: Trail,
        at: Int,
    ): Boolean {
        val seen = trail.before + trail.last

        fun moved(i: Int): Boolean {
            val (from, to) = (seen[i] ?: return true) to (seen[i + 1] ?: return true)
            return !from.hasRowsOf(to) || from.address != to.address
        }
        if (moved(at)) return true
        val next = (at + 1 until made.size).firstOrNull(::moved) ?: return false
        return made[next].applies(made[at])
    }

    /** In another order they are the same rows. */
    private fun ListView.hasRowsOf(other: ListView): Boolean = ids.toSet() == other.ids.toSet()

    private suspend fun choosing(
        at: Int,
        comparison: Comparison?,
        view: ListView,
    ): RowClaims.Choosing {
        val chooser = made[at]
        val now = standing().elements
        val controls = view.facts.controls
        // The name of a select in a label may hold all it offers; what was read of it for the lists does not.
        val select =
            controls
                .filter { it.type == ListControl.Type.SELECT && chooser.selects && it.offers(chooser.chosen.first()) }
                .let { all -> all.singleOrNull { it.name == chooser.field } ?: all.singleOrNull() }
        val group = controls.filter { it.type != ListControl.Type.SELECT && ClaimWords.same(it.label, chooser.field) }.map { it.group }
        val besides = controls.filter { it.group in group }
        val ticked = (now.filter { it.value == CHECKED }.map { it.name } + controls.filter { it.chosen }.map { it.label }).distinct()
        val picked = now.filter { it.role == COMBO }.mapNotNull { it.value }
        val rest = made.withIndex().filter { (i, _) -> i != at && mayStand(i) }.map { it.value }
        val offered = select?.options?.map { it.label } ?: (chooser.beside + besides.map { it.label })
        // What is out of sight may still be chosen, and the address says it.
        val hidden = chooser.ticked + offered.filter { ClaimWords.isIn(view.address, it) }
        val opposite = OPPOSITE[comparison]
        return RowClaims.Choosing(
            field = select?.name ?: chooser.field,
            around = listOf(chooser.section) + besides.map { it.name }.distinct(),
            before =
                made
                    .take(at)
                    .reversed()
                    .takeWhile { it.typed == null }
                    .map { it.field },
            comparing =
                rest.flatMap { it.comparing } + picked.filter(ClaimWords::compares) + ticked.filter(ClaimWords::turnsRound) +
                    if (chooser.asksForEmpty) chooser.chosen else emptyList(),
            others =
                (rest.flatMap { it.chosen } + ticked + hidden + picked.flatMap { it.split(", ") })
                    .filterNot { text -> chooser.chosen.any { ClaimWords.same(it, text) } },
            offered = offered,
            otherEnd =
                rest
                    .filter { it.typed != null && opposite != null && ClaimWords.ask(opposite, listOf(it.field), it.typed) }
                    .mapNotNull { it.typed },
            typed = chooser.typed != null,
        )
    }

    private fun ListControl.offers(value: String): Boolean = options.any { it.label.plain() == value.plain() || it.value == value }

    /**
     * Whether a control, the address or a mark of the page (`Price ≥ 80`) says [value] now. The name of the button that was pressed
     * says it whether it is in or out.
     */
    private suspend fun inForce(
        value: String,
        view: ListView,
        chooser: MadeAction,
    ): Boolean {
        val now = standing()
        return ClaimWords.isIn(now.url, value) || view.facts.controls.any { it.chosen && ClaimWords.isIn(it.label, value) } ||
            now.elements.any { element ->
                element.value?.let { ClaimWords.isIn(it, value) } == true ||
                    (element.role !in OFFERS && element.saysItsState(chooser) && ClaimWords.isIn(element.name, value))
            }
    }

    /** A box that is not ticked chooses nothing, and the name of a select may hold all it offers. */
    private fun PageElement.saysItsState(chooser: MadeAction): Boolean =
        when {
            value == UNCHECKED -> false
            role == COMBO -> value == null
            role in PRESSED -> name != chooser.field
            else -> true
        }

    private suspend fun finds(text: String): Answer {
        val at = made.indices.lastOrNull { made[it].typed?.plain() == text.plain() } ?: return Answer.Untold("\"$text\" was not typed")
        if (made.drop(at + 1).any { it.typed != null || it.selects }) return Answer.Untold("something else was chosen after \"$text\"")
        val part = RowClaims.partOf(text) ?: return Answer.Untold("\"$text\" is too short to tell a row by")
        val trail = follow(made) ?: return NO_LIST
        val before = trail.before[at] ?: return NO_LIST
        val row = RowClaims.rowCalled(text, before) ?: return Answer.Untold("no row had exactly \"$text\" before the search")
        val answer = RowClaims.finds(text, row, trail.last, standing())
        if (answer !is Answer.Wrong) return answer
        RowClaims.mayLookElsewhere(text, part, row, before, made[at].field)?.let { return Answer.Untold(it) }
        // A search that does not look at this text at all is no mistake: a part of it has to find the row.
        reopen()
        val partly = follow(made.mapIndexed { i, action -> if (i == at) action.typing(part) else action })?.last
        val seen =
            partly
                ?.facts
                ?.rows
                .orEmpty()
                .any { ListView.idOf(it) == ListView.idOf(row) }
        val narrowed = seen && partly?.ids?.size != before.ids.size
        return if (narrowed) {
            answer.copy(
                words = "${answer.words}, while \"$part\" finds it",
            )
        } else {
            Answer.Untold("the search may not look at \"$text\"")
        }
    }

    private suspend fun number(claim: Claim): Answer {
        val opened = standing().visibleText.lines()
        val trail = follow(made) ?: return NO_LIST
        val after = trail.last ?: return Answer.Untold("the list is not there any more")
        val moved = trail.before.firstOrNull()?.hasRowsOf(after) == false
        if (made.isNotEmpty() && !moved && driver.stoodStill()) return LIVES_ELSEWHERE
        val now = standing()
        val lines = now.visibleText.lines() + now.dialogText.lines()
        if (lines.none { it.plain() == claim.text.plain() }) return Answer.Untold("no line of the page is \"${claim.text}\"")
        val isOfAll = claim.relation == Relation.SUM || !ClaimWords.saysFound(claim.text)
        if (isOfAll && moved && opened.any { it.plain() == claim.text.plain() }) {
            return Answer.Untold("\"${claim.text}\" was there before the choice, so it may be about all there is")
        }
        return if (claim.relation == Relation.COUNT) {
            RowClaims.count(claim.text, after, trail.most, lines)
        } else {
            RowClaims.sum(claim.text, claim.column, after, trail.most, lines)
        }
    }

    /** The list as it was [before] each action and after the [last]; [most] rows were shown at once. */
    private class Trail(
        val before: List<ListView?>,
        val last: ListView?,
        val most: Int,
    )

    /** Makes [actions] again, looking at the list between them; null when the page shows none to begin with. */
    private suspend fun follow(actions: List<MadeAction>): Trail? {
        val first = list(null) ?: return null
        val seen = mutableListOf<ListView?>(first)
        actions.forEach {
            again(it)
            seen += list(first.facts.mark)
        }
        return Trail(seen.dropLast(1), seen.last(), seen.maxOf { it?.ids?.size ?: 0 })
    }

    private suspend fun list(mark: String?): ListView? = session.listFacts(mark)?.let { ListView(it, session.currentUrl()) }

    private suspend fun reopen() {
        shown = null
        opened = trace.now()
        // What the tester was kept off by its own click says nothing about the actions made again.
        session.takeKeptOff()
        elsewhere?.let { trace.openUrl(it) } ?: trace.open(page)
        requireHold()
        still()
        driver.noteOpening()
    }

    private suspend fun requireHold() {
        val holds =
            try {
                session.stillHoldsWrites()
            } catch (e: BrowserActionException) {
                throw RunFailure(FailureReason.BROWSER_ERROR, "the browser was lost: ${e.message}")
            }
        if (!holds) throw RunFailure(FailureReason.BROWSER_ERROR, "the browser can no longer keep the page from changing something")
    }

    private suspend fun again(action: MadeAction): PageSnapshot {
        val before = standing()
        val ref = action.on(before) ?: throw Lost("what was used before is not on the page opened anew: ${action.said}")
        requireHold()
        trace.paced("again: ${action.said}") { action.again(session, ref) }
        session.awaitDrawn()
        if (session.takeKeptOff() != null) throw Lost("it leads to an address that may change something")
        return still(before)
    }

    private suspend fun standing(): PageSnapshot = shown ?: still()

    /**
     * The page once it stands still: nothing is asked of the site and some looks in a row show the same. It is given longer while
     * it says the same as [from] before: some pages wait a moment before they ask the site.
     */
    private suspend fun still(from: PageSnapshot? = null): PageSnapshot {
        var last: PageSnapshot? = null
        var calm = 0
        repeat(MAX_LOOKS) {
            delay(GAP)
            val now = session.snapshot()
            if (!isOurs(now.url)) throw Lost("it leads to another site")
            val waiting = now.saysLoading || session.networkObservation().pendingCalls > 0
            calm = if (!waiting && last?.sameAs(now) == true) calm + 1 else 0
            last = now
            if (calm < CALM) return@repeat
            val list = session.listFacts(null)
            // No list, or an empty one, may be one that has not asked for its rows yet, as for `list_checks`.
            val maySoonDiffer =
                (from != null && now.visibleText == from.visibleText && now.dialogText == from.dialogText) || list?.rows.isNullOrEmpty()
            if (list?.busy != true && calm >= (if (maySoonDiffer) LONG_CALM else CALM)) return now.also { shown = it }
        }
        throw Lost("the page never stands still")
    }

    private fun isOurs(address: String): Boolean {
        val hosts = trace.runtime.siteHosts.mapNotNull { ProductionHosts.hostOf("https://$it") }
        return hosts.isEmpty() || ProductionHosts.hostOf(address) in hosts
    }

    private fun PageSnapshot.sameAs(other: PageSnapshot): Boolean =
        url == other.url && visibleText == other.visibleText && dialogText == other.dialogText &&
            elements.map { it.name to it.value } == other.elements.map { it.name to it.value }

    /** How many controls hold [text] as their choice. A button or an option may say it whatever was chosen: a recent search, an offer. */
    private fun PageSnapshot.standing(text: String): Int =
        elements.count { element ->
            element.role !in OFFERS &&
                (element.value?.plain() == text.plain() || (element.role == COMBO && element.name.plain() == text.plain()))
        }

    /** The trial cannot go on, and nothing is said about the page. */
    private class Lost(
        val why: String,
    ) : RuntimeException(why)

    private companion object {
        const val BUTTON = "button"

        /** A longer `#…` holds the state of the page, a shorter one names a part of it. */
        const val MOST_PART = 20
        const val COMBO = "combobox"
        const val CHECKED = "checked"
        const val UNCHECKED = "unchecked"
        val PRESSED = setOf(BUTTON, PageSnapshot.CLICKABLE)
        const val LOOKING = "It may change or end something. This step only looks: use what shows the page otherwise."
        val LIVES_ELSEWHERE = Answer.Untold("the page may ask for its rows by its open connection, which this step holds back")
        val NO_LIST = Answer.Untold("the page shows no list that can be read")

        /** Claims about the page as it opens, too. */
        val STANDING = setOf(Relation.COUNT, Relation.SUM, Relation.BREAKS)

        /** Nothing more can be tried after these. */
        val OVER = setOf(FailureReason.BROWSER_ERROR, FailureReason.BOT_CHECK)

        /** The other end of a range. */
        val OPPOSITE =
            mapOf(
                Comparison.AT_LEAST to Comparison.AT_MOST,
                Comparison.MORE to Comparison.AT_MOST,
                Comparison.AT_MOST to Comparison.AT_LEAST,
                Comparison.LESS to Comparison.AT_LEAST,
            )
        val OFFERS = setOf("link", "option", "menuitem", "menuitemradio", "menuitemcheckbox", "tab") + PageSnapshot.OWN_ROLES
        val GAP = 250.milliseconds
        const val CALM = 2
        const val LONG_CALM = 5
        const val MAX_LOOKS = 60
        const val MAX_NAMED = 3
        const val MOST_SAID = 500
    }
}
