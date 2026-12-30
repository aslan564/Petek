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
import az.petek.agent.domain.FailedRequests
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.Relation
import az.petek.agent.domain.SuspicionDesk
import az.petek.browser.domain.BrowserActionException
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
            is AgentAction.UploadFile -> "No file is attached while looking for mistakes."
            is AgentAction.Navigate -> LOOKING.takeIf { ListActs.asksForDeed(action.url, home) }
            is AgentAction.Select -> LOOKING.takeIf { ListActs.does(action.option) }
            is AgentAction.Click -> LOOKING.takeIf { snapshot.element(action.ref)?.let(::mayAct) == true }
            is AgentAction.Press -> LOOKING.takeIf { snapshot.element(action.ref)?.let(::mayAct) == true }
            else -> null
        }
    }

    private fun PageSnapshot.element(ref: Int): PageElement? = reachable.firstOrNull { it.ref == ref }

    /**
     * What a plain link leads to is judged by its address when it is asked for; what a button does without a page of its own is
     * seen by nobody but its name.
     */
    private fun mayAct(element: PageElement): Boolean {
        val said =
            listOfNotNull(element.name, element.description, element.value.takeIf { element.tag == "input" && element.role == BUTTON })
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
        return Answer.Wrong(
            "back ${text.plain()}",
            "after going back to ${ShownList.pathOf(returned.url)} the page still shows \"$text\" as chosen, as if nobody had gone back",
        )
    }

    private suspend fun reload(text: String): Answer {
        val at = chosenAt(text)
        if (at < 0) return notChosen(text)
        made.take(at).forEach { again(it) }
        val without = standing().url
        val with = again(made[at])
        made.drop(at + 1).forEach { again(it) }
        val before = standing()
        val asksForIt = with.url != without || ClaimWords.isIn(before.url, text)
        if (!asksForIt) return Answer.Untold("the address does not say \"$text\", so a reload may forget it")
        if (before.standing(text) == 0) return Answer.Untold("no control shows \"$text\"")
        val rows = list(null)
        trace.act("reload the page") { session.reload() }
        val after = still()
        if (after.url != before.url) return Answer.Untold("the reload led to another address")
        if (after.standing(text) > 0) return Answer.Right("\"$text\" is there after a reload")
        // An empty field above rows that are still the chosen ones, or beside words that name the choice, loses nothing.
        val now = list(rows?.facts?.mark)
        val lost = if (rows == null || now == null) text.plain() !in after.visibleText.plain() else rows.ids != now.ids
        if (!lost) return Answer.Untold("the page may still go by \"$text\" after a reload")
        return Answer.Wrong("reload ${text.plain()}", "${ShownList.pathOf(after.url)} opened again does not show \"$text\" any more")
    }

    private fun notChosen(text: String) = Answer.Untold("\"$text\" was neither typed nor chosen, or something else was in its place later")

    /** The action that chose [text] and was not undone by another one with the same field; -1 for none. */
    private fun chosenAt(text: String): Int =
        made.indices.lastOrNull { at ->
            made[at].chosen.any { it.plain() == text.plain() } && made.drop(at + 1).none { it.replaces(made[at]) }
        } ?: -1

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
        val trail = follow(made) ?: return NO_LIST
        val after = trail.last ?: return Answer.Untold("the list is not there any more")
        val at = if (claim.comparison?.needsValue == true) chosenAt(claim.value) else 0
        if (at < 0) return notChosen(claim.value)
        if (claim.value.isNotEmpty() &&
            !inForce(claim.value)
        ) {
            return Answer.Untold("nothing on the page shows that \"${claim.value}\" is chosen")
        }
        val before = trail.before[at]
        // The same rows at the same address: the choice may still have to be applied.
        if (before != null && before.ids == after.ids && before.address == after.address) {
            return Answer.Untold("the list shows the same rows as before the choice")
        }
        return RowClaims.rowsObey(claim, after, made.map { it.named }, made.flatMap { it.chosen })
    }

    /** Whether a control, the address or a mark of the page (`Price ≥ 80`) says [value] now. */
    private suspend fun inForce(value: String): Boolean {
        val now = standing()
        return ClaimWords.isIn(now.url, value) ||
            now.elements.any { element ->
                element.value?.let { ClaimWords.isIn(it, value) } == true ||
                    (element.role !in OFFERS && ClaimWords.isIn(element.name, value))
            }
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
        val trail = follow(made) ?: return NO_LIST
        val after = trail.last ?: return Answer.Untold("the list is not there any more")
        val now = standing()
        val lines = now.visibleText.lines() + now.dialogText.lines()
        if (lines.none { it.plain() == claim.text.plain() }) return Answer.Untold("no line of the page is \"${claim.text}\"")
        return if (claim.relation == Relation.COUNT) {
            RowClaims.count(claim.text, after, trail.most)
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
        elsewhere?.let { trace.openUrl(it) } ?: trace.open(page)
        requireHold()
        still()
    }

    private suspend fun requireHold() {
        if (!session.stillHoldsWrites()) {
            throw RunFailure(FailureReason.BROWSER_ERROR, "the browser can no longer keep the page from changing something")
        }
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
            val enough = if (from != null && now.visibleText == from.visibleText && now.dialogText == from.dialogText) LONG_CALM else CALM
            if (calm >= enough && session.listFacts(null)?.busy != true) return now.also { shown = it }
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
        const val COMBO = "combobox"
        val PRESSED = setOf(BUTTON, PageSnapshot.CLICKABLE)
        const val LOOKING = "It may change or end something. This step only looks: use what shows the page otherwise."
        val NO_LIST = Answer.Untold("the page shows no list that can be read")

        /** Claims about the page as it opens, too. */
        val STANDING = setOf(Relation.COUNT, Relation.SUM, Relation.BREAKS)

        /** Nothing more can be tried after these. */
        val OVER = setOf(FailureReason.BROWSER_ERROR, FailureReason.BOT_CHECK)
        val OFFERS = setOf("link", "option", "menuitem", "menuitemradio", "menuitemcheckbox", "tab") + PageSnapshot.OWN_ROLES
        val GAP = 250.milliseconds
        const val CALM = 2
        const val LONG_CALM = 5
        const val MAX_LOOKS = 60
        const val MAX_NAMED = 3
        const val MOST_SAID = 500
    }
}
