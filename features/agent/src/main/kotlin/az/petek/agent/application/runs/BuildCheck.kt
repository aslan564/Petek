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
import az.petek.browser.domain.ClosedPageException
import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.WordMatching
import az.petek.core.time.HarnessTimestamp
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * One run of `build_checks` ([BuildChecksRunFunction]): builds things of its own with one button, uses each and compares what
 * the site shows after it was opened anew. Every difference is seen twice before it counts.
 */
internal class BuildCheck(
    private val trace: RunTrace,
    private val page: String,
    button: String,
    /** What the owner asked about: a kind of that name is built first. */
    private val about: String?,
    private val budget: Duration,
) {
    private val session get() = trace.runtime.session
    private val maker = OwnWorkMaker(trace, page, button)
    private val findings = RecordFindings(trace, page)
    private val start = trace.now().wall
    private val built = mutableListOf<String>()
    private val notBuilt = mutableListOf<String>()

    suspend fun run(): ActionOutcome {
        val kinds = maker.kinds().sortedByDescending(::askedFor)
        for (kind in kinds.take(MOST_KINDS).ifEmpty { listOf(null) }) {
            if (late()) {
                findings.untried += "building '$kind'"
                continue
            }
            val work = build(kind) ?: continue
            built += "'${work.kind}'"
            follow(work)
        }
        if (built.isEmpty()) return findings.outcome("nothing could be built with it: ${notBuilt.joinToString("; ")}")
        findings.untried += notBuilt
        return findings.outcome(null)
    }

    /** How many of the words the owner asked with [kind] is called by. */
    private fun askedFor(kind: String): Int =
        about.orEmpty().split(',').map(String::trim).filter(String::isNotEmpty).count { word ->
            WordMatching.containsStem(kind, listOf(word)) || WordMatching.containsStem(word, listOf(kind))
        }

    private suspend fun build(kind: String?): OwnWork? {
        repeat(2) { attempt ->
            val said = kind?.let { "'$it'" } ?: "it"
            val result =
                try {
                    maker.make(kind)
                } catch (e: ClosedPageException) {
                    OwnWorkMaker.Built.Not(e.message.orEmpty())
                } catch (e: BrowserActionException) {
                    // A button that went away or lies under something: what cannot be pressed is not built.
                    OwnWorkMaker.Built.Not(
                        e.message
                            .orEmpty()
                            .lineSequence()
                            .first(),
                    )
                }
            when (result) {
                is OwnWorkMaker.Built.Made -> {
                    findings.judged++
                    return result.work
                }

                is OwnWorkMaker.Built.Not -> {
                    if (result.broke && attempt == 0) return@repeat
                    if (result.broke) findings.found(FailureReason.UNHEALTHY_PAGE, "making $said broke the site twice: ${result.why}")
                    notBuilt += "$said (${result.why})"
                    return null
                }
            }
        }
        return null
    }

    private suspend fun follow(work: OwnWork) {
        var renames = false
        part("renaming ${work.kind}") { renames = renamed(work) }
        if (renames) {
            part("Escape in the name of ${work.kind}") { escaped(work) }
            part("a name of blanks for ${work.kind}") { blanked(work) }
        }
        part("the fields of ${work.kind}") { OwnFields(trace, work, findings, ::late, maker::name).check() }
        part("deleting ${work.kind}") { deleted(work) }
    }

    private suspend fun late(): Boolean = (trace.now().wall.toEpochMilli() - start.toEpochMilli()).milliseconds > budget

    private suspend fun part(
        name: String,
        check: suspend () -> Unit,
    ) {
        if (late()) {
            findings.untried += name
            return
        }
        try {
            check()
        } catch (e: BrowserActionException) {
            findings.untried += "$name (${e.message.orEmpty().lineSequence().first().take(MAX_SAID)})"
        }
    }

    // --- its name --------------------------------------------------------------------------------------------------------

    /** Gives [work] another name on its own page; true when the site kept it, so the name can be used for more. */
    private suspend fun renamed(work: OwnWork): Boolean {
        val field =
            nameField(work) ?: return false.also { findings.untried += "renaming ${work.kind} (its page has no field with its name)" }
        val name = maker.name("dəyişdi")
        val answers = typed(field, name.whole)
        repeat(2) { look ->
            if (look > 0) delay(LOOK_AGAIN)
            if (work.open(name.code)) {
                work.renamed(name)
                findings.judged++
                return true
            }
        }
        // Only the old name in its place, after an answer that says it was saved, tells that the new one was lost.
        if (work.shows() && accepted(answers)) {
            findings.judged++
            findings.found(
                FailureReason.EDIT_LOST,
                "the site saved a new name for ${work.kind} (${describe(
                    answers,
                )}), but its page shows the old one after it was opened again",
            )
        } else {
            findings.untried += "renaming ${work.kind} (${describe(answers)})"
        }
        return false
    }

    /**
     * Another name typed and left with Escape is not to be kept. Where it is, one more is typed and the page left without Escape: a
     * page that keeps that one too saves whatever is typed, and Escape has nothing to take back there.
     */
    private suspend fun escaped(work: OwnWork) {
        val name = maker.name("saxlanmadı")
        if (!typedOnly(work, name)) return
        val since = mark()
        val box = holding(name.code) ?: return
        trace.paced("press Escape in '${box.name}'") { session.press(box.ref, "Escape") }
        delay(SAVES_WITHIN)
        val answers = session.mutations(since)
        findings.judged++
        if (!work.open(name.code) || !work.open(name.code)) return again(work, name)
        work.renamed(name)
        val other = maker.name("yazıldı")
        if (!typedOnly(work, other)) return
        if (work.open(other.code)) return work.renamed(other)
        findings.found(
            FailureReason.RECORD_WRONG,
            "a new name typed into '${box.name}' of ${work.kind} and left with Escape was saved (${describe(answers)})",
        )
    }

    /** Types [name] over the name of [work] and nothing more. */
    private suspend fun typedOnly(
        work: OwnWork,
        name: RecordText,
    ): Boolean {
        val field = nameField(work) ?: return false
        trace.act("fill '${field.name}' '${name.whole}'") { session.fill(field.ref, name.whole) }
        delay(SAVES_WITHIN)
        return true
    }

    /** Whichever of its names [work] has now is the one to find it by. */
    private suspend fun again(
        work: OwnWork,
        other: RecordText,
    ) {
        if (!work.open() && work.shows(other.code)) work.renamed(other)
    }

    /** A name of blanks, where the form for a new one takes none, must not leave [work] without a name. */
    private suspend fun blanked(work: OwnWork) {
        if (!work.needsName) return
        val field = nameField(work) ?: return
        val answers = typed(field, BLANKS)
        findings.judged++
        if (work.open() || work.open()) return
        val left = session.snapshot()
        // A page that shows neither its name nor the empty field may be another page altogether.
        if (BuildWords.saysGone(left.visibleText)) return
        findings.found(
            FailureReason.RULE_BROKEN,
            "the site saved nothing but blanks as the name of ${work.kind} (${describe(
                answers,
            )}), which its form for a new one does not take",
        )
        val empty = left.elements.firstOrNull { BuildWords.isText(it) && it.name == field.name && it.value.isNullOrBlank() } ?: return
        typed(empty, work.name.whole)
    }

    /** The field of its own page that holds the name of [work], at once or after what says that it edits was pressed. */
    private suspend fun nameField(work: OwnWork): PageElement? {
        if (!work.open()) return null
        holding(work.name.code)?.let { return it }
        val before = session.snapshot().elements
        // The name itself, last where it stands on the thing rather than on the way to it.
        val itself = before.lastOrNull { it.role == "clickable" && it.name == work.name.whole }
        val opener = itself ?: before.firstOrNull { it.enabled && BuildWords.edits(it) } ?: inMenu(before, BuildWords::edits) ?: return null
        trace.paced("press '${opener.name}'") { session.click(opener.ref) }
        repeat(FIELD_LOOKS) {
            delay(LOOK_GAP)
            holding(work.name.code)?.let { return it }
        }
        return null
    }

    private suspend fun holding(code: String): PageElement? =
        session.snapshot().elements.firstOrNull { BuildWords.isText(it) && it.value.orEmpty().contains(code, ignoreCase = true) }

    /** Types [text] into [field], leaves it as a person does (Enter, the button that saves) and tells what the site answered. */
    private suspend fun typed(
        field: PageElement,
        text: String,
    ): List<ObservedMutation> {
        val since = mark()
        trace.act("fill '${field.name}' '$text'") { session.fill(field.ref, text) }
        trace.paced("press Enter in '${field.name}'") { session.press(field.ref, "Enter") }
        delay(SAVES_WITHIN)
        session.mutations(since).takeIf { it.isNotEmpty() }?.let { return it }
        val save =
            session
                .snapshot()
                .elements
                .filter { it.enabled && BuildWords.saves(it) }
                .singleOrNull() ?: return emptyList()
        trace.paced("press '${save.name}'") { session.click(save.ref) }
        repeat(ANSWER_LOOKS) {
            delay(LOOK_GAP)
            session.mutations(since).takeIf { it.isNotEmpty() }?.let { return it }
        }
        return emptyList()
    }

    // --- taking it away again --------------------------------------------------------------------------------------------

    /**
     * Deletes [work] by the button of its own page. The press is tried first while nothing that writes can leave the browser:
     * only when what it would send is about [work] alone ([OwnWork.isAbout]) is it pressed for good.
     */
    private suspend fun deleted(work: OwnWork) {
        if (work.id == null || !work.open()) return
        val stopped =
            if (session.holdWrites()) {
                try {
                    session.stoppedWrites()
                    if (!work.open() || !pressDelete()) return run { findings.untried += "deleting ${work.kind} (its page offers no way)" }
                    session.stoppedWrites()
                } finally {
                    session.releaseWrites()
                }
            } else {
                emptyList()
            }
        val changes = stopped.filterNot(BuildWords::asks)
        if (changes.isEmpty() || !changes.all(work::isAbout)) {
            findings.untried += "deleting ${work.kind} (it was not sure that only it would go)"
            return
        }
        if (!work.open()) return
        val since = mark()
        if (!pressDelete()) return
        delay(SAVES_WITHIN)
        val answers = session.mutations(since).filter { work.isAbout(it.describe().substringBefore(" -> ")) }
        if (answers.none { it.status < REFUSED }) return run { findings.untried += "deleting ${work.kind} (${describe(answers)})" }
        findings.judged++
        repeat(2) {
            // A page of the bin that says so, and offers to put it back, is how many sites keep what was deleted.
            if (!work.open() || BuildWords.saysGone(session.snapshot().visibleText)) return
            delay(LOOK_AGAIN)
        }
        findings.found(
            FailureReason.RECORD_WRONG,
            "the site took the deletion of ${work.kind} (${describe(answers)}), but its page still shows it as before",
        )
    }

    /** Presses "Delete" of the open page, in its menu when it stands there, and says yes when it asks. */
    private suspend fun pressDelete(): Boolean {
        val before = session.snapshot().elements
        val direct = before.filter { it.enabled && BuildWords.deletes(it) }
        val button =
            when (direct.size) {
                1 -> direct.single()
                0 -> inMenu(before, BuildWords::deletes)
                else -> null
            } ?: return false
        val standing = session.snapshot().elements
        trace.paced("press '${button.name}'") { session.click(button.ref) }
        delay(SAVES_WITHIN)
        val fresh = Confirmation.fresh(standing, session.snapshot().elements).filter { it.inDialog }
        val yes = fresh.filter { it.enabled && (BuildWords.deletes(it) || Confirmation.says(it)) }
        if (yes.isNotEmpty()) {
            val one = yes.singleOrNull() ?: return false
            trace.paced("press '${one.name}'") { session.click(one.ref) }
            delay(SAVES_WITHIN)
        }
        return true
    }

    /** The one entry like [which] in a menu of the page; the menus are opened one after another, the last of the page first. */
    private suspend fun inMenu(
        before: List<PageElement>,
        which: (PageElement) -> Boolean,
    ): PageElement? {
        for (menu in before.filter(BuildWords::opensMenu).asReversed().take(MOST_MENUS)) {
            val standing = session.snapshot().elements
            val now = standing.lastOrNull { it.role == menu.role && it.name == menu.name } ?: continue
            trace.paced("press '${now.name}'") { session.click(now.ref) }
            delay(LOOK_GAP * 2)
            val offered = session.snapshot().elements
            val entries = offered.filter { it.enabled && which(it) }
            if (entries.isNotEmpty()) return entries.singleOrNull()
            trace.paced("press Escape") { session.pressSelector("body", "Escape") }
            delay(LOOK_GAP)
        }
        return null
    }

    // --- what the site answered ------------------------------------------------------------------------------------------

    /** Now, with the answers to earlier requests read before it. */
    private suspend fun mark(): HarnessTimestamp {
        session.mutations(trace.now())
        return trace.now()
    }

    private fun accepted(answers: List<ObservedMutation>) = answers.any { it.status < REFUSED && BuildWords.writes(it) }

    private fun describe(answers: List<ObservedMutation>) =
        answers.filter(BuildWords::writes).joinToString { it.describe() }.ifEmpty { "no answer was seen" }

    private companion object {
        const val MOST_KINDS = 3
        const val MOST_MENUS = 4
        const val FIELD_LOOKS = 8
        const val ANSWER_LOOKS = 10
        const val MAX_SAID = 120
        const val REFUSED = 400
        const val BLANKS = "   "
        val LOOK_GAP = 300.milliseconds
        val SAVES_WITHIN = 1500.milliseconds
        val LOOK_AGAIN = 2.seconds
    }
}
