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
import az.petek.browser.domain.BrowserActionException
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
    private val guard: OwnGuard,
    private val findings: RecordFindings,
    private val another: (String) -> RecordText,
) {
    private val session get() = trace.runtime.session
    private val escape = EscapeCheck(trace, guard, findings)

    /** The field that holds the name, and the buttons that could be pressed before it was opened. */
    private class Opened(
        val field: PageElement,
        val standing: List<PageElement>,
    )

    /** Gives [work] another name; true when the site kept it, so the name can be used for more. */
    suspend fun renamed(): Boolean {
        val name = another("dəyişdi")
        return guard.letting(listOf(name.code), work::names) { rename(name) }
    }

    private suspend fun rename(name: RecordText): Boolean {
        val opened = nameField() ?: return false.also { untried("renaming ${work.kind}", "its page has no field with its name") }
        val before = session.refusals()
        besides(opened)?.let {
            return false.also { _ ->
                untried("renaming ${work.kind}", "beside its name stands '$it', which may do more than keep it")
            }
        }
        val answers = typed(opened, name.whole)
        val carried = guard.carried()
        val refused = session.isRefused(before)
        val held = guard.heldBack()
        for (wait in LOOKS) {
            delay(wait)
            if (work.open(name.code)) {
                work.renamed(name)
                work.wasNamedBy(carried)
                findings.judged++
                return true
            }
        }
        // Only the old name in its place, after an answer that says it was saved, tells that the new one was lost.
        if (!refused && !held && work.isHere() && work.shows() && guard.took(answers)) {
            findings.judged++
            findings.found(
                FailureReason.EDIT_LOST,
                "the site answered as if it had saved a new name for ${work.kind} (${describe(
                    answers,
                )}), but its page shows the old one after it was opened again",
            )
        } else {
            untried(
                "renaming ${work.kind}",
                when {
                    // A word of refusal may be the page's answer to what was held back.
                    held -> HELD

                    refused -> "the site did not take the name"

                    else -> describe(answers)
                },
            )
        }
        return false
    }

    suspend fun escaped() {
        val names = listOf(another("saxlanmadı"), another("yazıldı"))
        guard.letting(names.map { it.code }, work::names) { escape(names) }
    }

    private suspend fun escape(names: List<RecordText>) {
        escape.check(
            what = "the name of ${work.kind}",
            values = names.map { it.whole },
            type = { value ->
                nameField()?.field?.also { field ->
                    trace.act("fill '${field.name}' '$value'") { session.fill(field.ref, value) }
                }
            },
            stands = { value ->
                val name = names.first { it.whole == value }
                when {
                    work.open(name.code) -> true.also { work.renamed(name) }
                    work.isHere() && work.shows() -> false
                    else -> null
                }
            },
        )
        // Whichever of its names it has now is the one to find it by.
        if (!work.open()) names.firstOrNull { work.shows(it.code) }?.let(work::renamed)
    }

    /** A name of blanks, where the form for a new one takes none, must not leave [work] without a name. */
    suspend fun blanked() {
        if (work.needsName) guard.letting(listOf(work.name.code), work::names) { blank() }
    }

    private suspend fun blank() {
        val what = "a name of blanks for ${work.kind}"
        val opened = nameField() ?: return untried(what, "its name did not open")
        val answers = typed(opened, BLANKS)
        if (work.open() || work.open()) {
            findings.judged++
            return
        }
        val nameless = namelessField(opened)
        // Another page, a name the site gives by itself or a text kept in the browser alone shows no name of its own either.
        if (nameless == null || !nameless.field.value.isNullOrBlank() || !guard.tookSome(answers) || givesName(nameless.field)) {
            untried(what, describe(answers))
        } else {
            findings.judged++
            findings.found(
                FailureReason.RULE_BROKEN,
                "the site saved nothing but blanks as the name of ${work.kind} (${describe(
                    answers,
                )}), which its form for a new one does not take",
            )
        }
        // Without its name it would be found by nothing, and stay on the site as nobody's.
        if (nameless != null) typed(nameless, work.name.whole)
        if (!work.open()) untried("giving ${work.kind} its name back", "it may stand at ${trace.addressOf(work.address)} without one")
    }

    /** The field its name stood in, on its own page, now that it says nothing, or what the site puts there itself. */
    private suspend fun namelessField(before: Opened): Opened? {
        fun isIt(element: PageElement) =
            BuildWords.isText(element) && element.name == before.field.name && element.inDialog == before.field.inDialog &&
                (element.value.isNullOrBlank() || BuildWords.isNoName(element.value.orEmpty()))
        if (!work.isHere()) return null
        return opened(session.snapshot().elements, ::isIt) { BuildWords.isNoName(it.name) }
    }

    /** The field of its own page that holds the name of [work], at once or after what says that it edits was pressed. */
    private suspend fun nameField(): Opened? {
        if (!work.open()) return null
        return opened(
            session.snapshot().elements,
            { BuildWords.isText(it) && it.value.orEmpty().contains(work.name.code, true) },
        ) {
            it.name == work.name.whole
        }
    }

    /** The only field that [holds] says is the one: at once among [before], or after the name [itself] or what says that it edits was pressed. */
    private suspend fun opened(
        before: List<PageElement>,
        holds: (PageElement) -> Boolean,
        itself: (PageElement) -> Boolean,
    ): Opened? {
        before.filter(holds).let { if (it.isNotEmpty()) return it.singleOrNull()?.let { field -> Opened(field, before) } }
        // The name itself, last where it stands on the thing rather than on the way to it.
        val name = before.lastOrNull { it.role == "clickable" && itself(it) }
        val opener =
            name ?: before.firstOrNull { it.enabled && BuildWords.edits(it) } ?: trace.inMenu(before, BuildWords::edits) ?: return null
        trace.paced("press '${opener.name}'") { session.click(opener.ref) }
        repeat(FIELD_LOOKS) {
            delay(LOOK_GAP)
            session
                .snapshot()
                .elements
                .singleOrNull(holds)
                ?.let { return Opened(it, before) }
        }
        return null
    }

    /** The button that came up with the field, or shares its dialog or its form, and does more than keep a name; Enter may press it. */
    private suspend fun besides(opened: Opened): String? {
        val stood =
            opened.standing
                .filter { it.role == "button" }
                .map { it.name }
                .toSet()
        val field = session.again(opened.field) ?: return opened.field.name
        val near =
            session
                .snapshot()
                .elements
                .filter { it.role == "button" && ((it.inDialog && field.inDialog) || it.name !in stood) }
                .map { it.name }
        return (near + session.submits(session.again(field) ?: return field.name)).firstOrNull {
            BuildWords.doesMore(it) ||
                AboutOthers.refusal(RecordCandidate(page = "", button = it, fields = emptyList(), listed = true)) != null
        }
    }

    /** The empty [field] shows a name of the site's own, such as "Untitled", where one is missing. */
    private suspend fun givesName(field: PageElement): Boolean =
        BuildWords.isNoName(
            "${field.name} ${field.description.orEmpty()} " +
                session.readAttribute("[data-petek-ref=\"${field.ref}\"]", "placeholder").orEmpty(),
        )

    /**
     * Types [text], leaves the field as a person does (Enter, the button that saves) and tells what the site answered. Only a button
     * that came up, or could be pressed, since the field was opened is the one that saves it, or one of the same dialog.
     */
    private suspend fun typed(
        opened: Opened,
        text: String,
    ): List<ObservedMutation> {
        val field =
            session.again(opened.field) ?: throw BrowserActionException("the field with its name does not stand there alone any more")
        val since = guard.begin()
        trace.act("fill '${field.name}' '$text'") { session.fill(field.ref, text) }
        // A page that draws itself anew while it is typed into has put another element in its place.
        session.again(field, text)?.let { trace.paced("press Enter in '${it.name}'") { session.press(it.ref, "Enter") } }
        answered(since).let { if (guard.took(it)) return it }

        fun saving(elements: List<PageElement>) = elements.filter { it.enabled && BuildWords.saves(it) }.map { it.name to it.inDialog }
        val stood = saving(opened.standing)
        val now = session.snapshot().elements
        val save =
            now
                .filter { it.enabled && BuildWords.saves(it) }
                .filter {
                    (it.inDialog && field.inDialog) ||
                        saving(now).count { one -> one == it.name to it.inDialog } > stood.count { one -> one == it.name to it.inDialog }
                }.singleOrNull() ?: return answered(since)
        trace.paced("press '${save.name}'") { session.click(save.ref) }
        return answered(since)
    }

    /** What the site answered since, until it took what was typed. */
    private suspend fun answered(since: HarnessTimestamp): List<ObservedMutation> {
        repeat(ANSWER_LOOKS) {
            delay(LOOK_GAP)
            session.mutations(since).let { if (guard.took(it)) return it }
        }
        return session.mutations(since)
    }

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
        val LOOK_GAP = 300.milliseconds
        val LOOKS = listOf(0.seconds, 2.seconds, 3.seconds)
    }
}
