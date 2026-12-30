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

import az.petek.agent.domain.FailureReason
import az.petek.browser.domain.AboutOthers
import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.RecordCandidate
import az.petek.core.time.HarnessTimestamp
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What becomes of the name of [work] on its own page: changed, left with Escape, and changed to nothing but blanks. */
internal class OwnName(
    private val trace: RunTrace,
    private val work: OwnWork,
    private val findings: RecordFindings,
    private val another: (String) -> RecordText,
) {
    private val session get() = trace.runtime.session
    private val escape = EscapeCheck(trace, findings)

    /** The field that holds the name, and the buttons that could be pressed before it was opened. */
    private class Opened(
        val field: PageElement,
        val standing: List<PageElement>,
        /** What the page sends by only being opened. */
        val opening: Set<String>,
    )

    /** Gives [work] another name; true when the site kept it, so the name can be used for more. */
    suspend fun renamed(): Boolean {
        val opened = nameField() ?: return false.also { untried("renaming ${work.kind}", "its page has no field with its name") }
        val name = another("dəyişdi")
        val before = refusals()
        besides(opened)?.let {
            return false.also { _ ->
                untried("renaming ${work.kind}", "beside its name stands '$it', which may do more than keep it")
            }
        }
        val answers = typed(opened, name.whole)
        val refused = refusals() > before || session.isSelectorVisible(INVALID)
        for (wait in LOOKS) {
            delay(wait)
            if (work.open(name.code)) {
                work.renamed(name)
                findings.judged++
                return true
            }
        }
        // Only the old name in its place, after an answer that says it was saved, tells that the new one was lost.
        if (!refused && work.isHere() && work.shows() && accepted(answers)) {
            findings.judged++
            findings.found(
                FailureReason.EDIT_LOST,
                "the site saved a new name for ${work.kind} (${describe(
                    answers,
                )}), but its page shows the old one after it was opened again",
            )
        } else {
            untried("renaming ${work.kind}", if (refused) "the site did not take the name" else describe(answers))
        }
        return false
    }

    suspend fun escaped() {
        val names = listOf(another("saxlanmadı"), another("yazıldı"))
        escape.check(
            what = "the name of ${work.kind}",
            values = names.map { it.whole },
            type = { value -> nameField()?.field?.also { type(it, value) } },
            stands = { value ->
                names.first { it.whole == value }.let { name -> work.open(name.code).also { if (it) work.renamed(name) } }
            },
        )
        // Whichever of its names it has now is the one to find it by.
        if (!work.open()) names.firstOrNull { work.shows(it.code) }?.let(work::renamed)
    }

    /** A name of blanks, where the form for a new one takes none, must not leave [work] without a name. */
    suspend fun blanked() {
        if (!work.needsName) return
        val what = "a name of blanks for ${work.kind}"
        val opened = nameField() ?: return untried(what, "its name did not open")
        val answers = typed(opened, BLANKS)
        if (work.open() || work.open()) {
            findings.judged++
            return
        }
        // Another page, a name the site gives by itself or a text kept in the browser alone shows no name of its own either.
        val empty =
            session.snapshot().elements.firstOrNull {
                BuildWords.isText(it) && it.name == opened.field.name &&
                    it.value.isNullOrBlank()
            }
        if (empty == null || !work.isHere() || !accepted(answers) || givesName(empty)) return untried(what, describe(answers))
        findings.judged++
        findings.found(
            FailureReason.RULE_BROKEN,
            "the site saved nothing but blanks as the name of ${work.kind} (${describe(
                answers,
            )}), which its form for a new one does not take",
        )
        typed(Opened(empty, session.snapshot().elements, opened.opening), work.name.whole)
    }

    /** The field of its own page that holds the name of [work], at once or after what says that it edits was pressed. */
    private suspend fun nameField(): Opened? {
        val opening = trace.openingOf(work) ?: return null
        val before = session.snapshot().elements
        holding(before)?.let { return Opened(it, before, opening) }
        // The name itself, last where it stands on the thing rather than on the way to it.
        val itself = before.lastOrNull { it.role == "clickable" && it.name == work.name.whole }
        val opener =
            itself ?: before.firstOrNull { it.enabled && BuildWords.edits(it) } ?: trace.inMenu(before, BuildWords::edits) ?: return null
        trace.paced("press '${opener.name}'") { session.click(opener.ref) }
        repeat(FIELD_LOOKS) {
            delay(LOOK_GAP)
            holding(session.snapshot().elements)?.let { return Opened(it, before, opening) }
        }
        return null
    }

    private fun holding(elements: List<PageElement>): PageElement? =
        elements.firstOrNull { BuildWords.isText(it) && it.value.orEmpty().contains(work.name.code, ignoreCase = true) }

    /** The button that came up with the field, or shares its dialog, and does more than keep a name; Enter may press it. */
    private suspend fun besides(opened: Opened): String? {
        val stood =
            opened.standing
                .filter { it.role == "button" }
                .map { it.name }
                .toSet()
        return session
            .snapshot()
            .elements
            .filter { it.role == "button" && ((it.inDialog && opened.field.inDialog) || it.name !in stood) }
            .firstOrNull {
                BuildWords.doesMore(it) ||
                    AboutOthers.refusal(RecordCandidate(page = "", button = it.name, fields = emptyList(), listed = true)) != null
            }?.name
    }

    /** The empty [field] shows a name of the site's own, such as "Untitled", where one is missing. */
    private suspend fun givesName(field: PageElement): Boolean =
        BuildWords.isNoName(
            "${field.name} ${field.description.orEmpty()} " +
                session.readAttribute("[data-petek-ref=\"${field.ref}\"]", "placeholder").orEmpty(),
        )

    private suspend fun type(
        field: PageElement,
        text: String,
    ) = trace.act("fill '${field.name}' '$text'") { session.fill(field.ref, text) }

    /**
     * Types [text], leaves the field as a person does (Enter, the button that saves) and tells what the site answered. Only a button
     * that came up, or could be pressed, since the field was opened is the one that saves it, or one of the same dialog.
     */
    private suspend fun typed(
        opened: Opened,
        text: String,
    ): List<ObservedMutation> {
        val field = opened.field
        session.mutations(trace.now())
        val since = trace.now()
        type(field, text)
        trace.paced("press Enter in '${field.name}'") { session.press(field.ref, "Enter") }
        answered(opened, since).let { if (accepted(it)) return it }

        fun saving(elements: List<PageElement>) = elements.filter { it.enabled && BuildWords.saves(it) }.map { it.name to it.inDialog }
        val stood = saving(opened.standing)
        val now = session.snapshot().elements
        val save =
            now
                .filter { it.enabled && BuildWords.saves(it) }
                .filter {
                    (it.inDialog && field.inDialog) ||
                        saving(now).count { one -> one == it.name to it.inDialog } > stood.count { one -> one == it.name to it.inDialog }
                }.singleOrNull() ?: return answered(opened, since)
        trace.paced("press '${save.name}'") { session.click(save.ref) }
        return answered(opened, since)
    }

    /** What the site answered since, without what opening the page asks for by itself. */
    private suspend fun answered(
        opened: Opened,
        since: HarnessTimestamp,
    ): List<ObservedMutation> {
        var answers = emptyList<ObservedMutation>()
        repeat(ANSWER_LOOKS) {
            delay(LOOK_GAP)
            answers = session.mutations(since).filterNot { requestOf(it) in opened.opening }
            if (accepted(answers)) return answers
        }
        return answers
    }

    private suspend fun refusals(): Int = SiteWords.REFUSAL.findAll(session.snapshot().visibleText).count()

    private fun accepted(answers: List<ObservedMutation>) = answers.any(work::tookNow)

    private fun describe(answers: List<ObservedMutation>) =
        answers.filter { BuildWords.mayWrite(it, work.kind) }.joinToString { it.describe() }.ifEmpty { "no answer was seen" }

    private fun untried(
        what: String,
        why: String,
    ) {
        findings.untried += "$what ($why)"
    }

    private companion object {
        const val FIELD_LOOKS = 8
        const val ANSWER_LOOKS = 8
        const val BLANKS = "   "
        const val INVALID = "[aria-invalid=\"true\"]"
        val LOOK_GAP = 300.milliseconds
        val LOOKS = listOf(0.seconds, 2.seconds, 3.seconds)
    }
}
