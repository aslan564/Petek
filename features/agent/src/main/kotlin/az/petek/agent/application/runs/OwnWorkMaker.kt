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
import az.petek.browser.domain.UnsafeLinks
import az.petek.browser.domain.awaitDrawn
import az.petek.core.time.HarnessTimestamp
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Builds a thing of the run's own the way a person does: presses the button that starts something new ([button] on [page]),
 * chooses what it is made of from what the site offers then, leads on, gives it a marked name and saves it.
 *
 * Nothing that stood on the page before the press is ever pressed, except the button itself: only what came up since, by a
 * word that saves or leads on, or as one of several to choose. A form about people, access, money or messages is left alone
 * by the rule `record_checks` has ([AboutOthers]). What was made counts only once its own address shows the name again.
 */
internal class OwnWorkMaker(
    private val trace: RunTrace,
    private val page: String,
    private val button: String,
) {
    sealed interface Built {
        class Made(
            val work: OwnWork,
        ) : Built

        /** [broke]: the site answered with an error of its own (status 500 or more). */
        class Not(
            val why: String,
            val broke: Boolean = false,
        ) : Built
    }

    private val session get() = trace.runtime.session
    private val start = trace.now().wall
    private var codes = 0

    private var standing: Map<Key, Int> = emptyMap()
    private val pressed = HashSet<Key>()

    /** The words of all that was pressed on the way, the button first: what they lead to is about what they say. */
    private val way = mutableListOf<String>()

    /** The button was pressed and nothing after it. */
    private var begun = false

    /** What the button itself says. */
    private var words = ""

    /** A name of the run's own that no page has yet. */
    fun name(word: String = "iş"): RecordText = RecordText.plain(RecordText.code(start.toEpochMilli() * CODES_APART + codes++), word)

    /** What the button offers to make, each by its words; empty when it starts one thing at once or offers nothing to a tester. */
    suspend fun kinds(): List<String> {
        begin()
        begun = true
        val fresh = fresh()
        if (nameField(fresh) != null) return emptyList()
        return fresh.filter { mayChoose(it) }.map { it.name.trim() }.distinct()
    }

    /**
     * Builds one thing, the one called [kind] in the button's menu when it has one. Goes on from [kinds] when nothing was done
     * since: a button that makes a thing at once would leave one without a name behind.
     */
    suspend fun make(kind: String?): Built {
        if (!begun) begin()
        begun = false
        val from = pathOf(session.currentUrl())
        if (kind != null) {
            val item = fresh().firstOrNull { it.name.trim() == kind } ?: return Built.Not("'$kind' was not offered again")
            press(item)
        }
        repeat(MOST_PRESSES) {
            val fresh = fresh()
            val field = nameField(fresh)
            if (field != null) return named(field, fresh, BuildWords.thing(kind ?: words), from)
            val next =
                fresh.firstOrNull { BuildWords.leadsOn(it) && it.enabled }
                    ?: fresh.firstOrNull {
                        BuildWords.saves(it) && it.enabled &&
                            refusal(it.name, fresh.filter(BuildWords::isText).map(PageElement::name)) == null
                    }
                    ?: fresh.firstOrNull { mayChoose(it) }
                    ?: return Built.Not("nothing more could be chosen, and nothing asked for a name")
            press(next)
        }
        return Built.Not("no name was asked for after $MOST_PRESSES choices")
    }

    private suspend fun mayChoose(element: PageElement) =
        BuildWords.isChoice(element) && refusal("create", emptyList(), element.name) == null

    private suspend fun begin() {
        trace.open(page)
        if (!trace.waitFor(button, START_WAIT)) {
            throw RunFailure(
                FailureReason.MISSING_PREREQUISITE,
                "${trace.addressOf(page)} has no button ${trace.describe(button)} now",
            )
        }
        standing =
            session
                .snapshot()
                .elements
                .groupingBy(::keyOf)
                .eachCount()
        pressed.clear()
        way.clear()
        words =
            listOfNotNull(
                trace.attribute(button, "aria-label"),
                session.readText(button),
            ).firstOrNull { it.any(Char::isLetter) }.orEmpty().trim()
        way += words
        trace.click(button)
        settle()
    }

    /** What came up since the button was pressed and was not pressed itself; of a dialog that is open, only what it holds. */
    private suspend fun fresh(): List<PageElement> {
        repeat(LOOKS) { look ->
            val elements = session.snapshot().elements
            val seen = HashMap<Key, Int>()
            val fresh =
                elements.filter { element ->
                    val key = keyOf(element)
                    val count = seen.merge(key, 1, Int::plus) ?: 1
                    count > (standing[key] ?: 0) && key !in pressed && !UnsafeLinks.looksUnsafe(element.name)
                }
            val inDialog = fresh.filter { it.inDialog }
            if (fresh.isNotEmpty() || look == LOOKS - 1) return inDialog.ifEmpty { fresh }
            delay(LOOK_GAP)
        }
        return emptyList()
    }

    private fun nameField(fresh: List<PageElement>): PageElement? = fresh.firstOrNull(BuildWords::takesName)

    private suspend fun named(
        field: PageElement,
        fresh: List<PageElement>,
        kind: String,
        from: String,
    ): Built {
        val asked = fresh.filter(BuildWords::isText).map { it.name }
        val save = fresh.lastOrNull(BuildWords::saves)
        refusal(save?.name ?: "create", asked)?.let { return Built.Not(it) }
        val needsName = save != null && holdsBack(field, save, "")
        val name = name()
        type(field, name.whole)
        // Read once before the start, so answers to earlier requests are not taken for this one's.
        session.mutations(trace.now())
        val since = trace.now()
        val button =
            save?.let { named ->
                now { it.name == named.name && it.role == named.role && it.inDialog == named.inDialog }.lastOrNull()
            }
        if (button == null) {
            trace.paced("press Enter in '${field.name}'") { session.press(refOf(field, name.code), "Enter") }
        } else {
            if (!button.enabled) return Built.Not("'${button.name}' stayed held back after a name was typed")
            press(button)
        }
        val answers = answered(since)
        answers.firstOrNull { it.status >= SERVER_ERROR }?.let { return Built.Not("the site answered ${it.describe()}", broke = true) }
        if (answers.none { it.status < REFUSED }) {
            return Built.Not("nothing was saved" + answers.firstOrNull()?.let { " (${it.describe()})" }.orEmpty())
        }
        val address = find(name, from) ?: return Built.Not("no page of its own shows it after it was saved")
        return Built.Made(OwnWork(trace, name, kind, address, needsName))
    }

    /** Whether [save] cannot be pressed while [text] stands in [field]. */
    private suspend fun holdsBack(
        field: PageElement,
        save: PageElement,
        text: String,
    ): Boolean {
        type(field, text)
        delay(LOOK_GAP)
        return now { it.name == save.name && it.role == save.role && it.inDialog == save.inDialog }.lastOrNull()?.enabled == false
    }

    private suspend fun type(
        field: PageElement,
        text: String,
    ) {
        val box = now { it.role == field.role && it.name == field.name && it.inDialog == field.inDialog }.lastOrNull() ?: field
        trace.act("fill '${field.name}' '$text'") { session.fill(box.ref, text) }
    }

    /** The field that holds [code] now; every look at the page numbers its elements anew. */
    private suspend fun refOf(
        field: PageElement,
        code: String,
    ): Int = now { it.role == field.role && code in it.value.orEmpty() }.firstOrNull()?.ref ?: field.ref

    private suspend fun now(which: (PageElement) -> Boolean): List<PageElement> = session.snapshot().elements.filter(which)

    /** The address of the page that is about the thing called [name] alone: where a link of that name leads, or where the site went. */
    private suspend fun find(
        name: RecordText,
        from: String,
    ): String? {
        repeat(FIND_ROUNDS) {
            delay(FIND_GAP)
            session.awaitDrawn()
            val here = session.currentUrl()
            val site = originOf(here)
            val links =
                session
                    .pageFacts()
                    ?.links
                    .orEmpty()
                    .filter {
                        it.text.contains(
                            name.code,
                            ignoreCase = true,
                        ) && originOf(it.url) == site && !UnsafeLinks.looksUnsafe(it.url)
                    }.map { it.url }
            val places = (listOf(here).filter { pathOf(it) != from } + links).filter { OwnWork.idIn(it) != null }.distinct()
            for (place in places) {
                trace.openUrl(place)
                if (session.showsWithin(name.code)) {
                    return place.substringBefore('#')
                }
            }
            if (places.isNotEmpty()) trace.openUrl(here)
        }
        return null
    }

    private suspend fun answered(since: HarnessTimestamp): List<ObservedMutation> {
        repeat(ANSWER_LOOKS) {
            delay(LOOK_GAP)
            val answers = session.mutations(since)
            if (answers.isNotEmpty()) return answers
        }
        return emptyList()
    }

    private suspend fun press(element: PageElement) {
        pressed += keyOf(element)
        way += element.name.trim()
        trace.paced("press '${element.name}'") { session.click(element.ref) }
        settle()
    }

    private suspend fun settle() {
        delay(SETTLE)
        session.awaitDrawn()
    }

    /**
     * Why nothing is made with the button [saves] and the fields [asked], reached by what was pressed so far and [next]; null
     * when it makes a thing of the tester's own.
     */
    private suspend fun refusal(
        saves: String,
        asked: List<String>,
        next: String = "",
    ): String? =
        AboutOthers.refusal(
            RecordCandidate(
                page = pathOf(trace.addressOf(page)),
                button = saves,
                opener = "new ${(way + next).joinToString(" ")}".trim(),
                fields = asked.map { RecordCandidate.Asked(it, "text") },
                listed = false,
            ),
        )

    /** A "Save" of a dialog is another button than the "Save" of the page that opened it. */
    private data class Key(
        val role: String,
        val name: String,
        val inDialog: Boolean,
    )

    private fun keyOf(element: PageElement) = Key(element.role, element.name, element.inDialog)

    private companion object {
        const val CODES_APART = 100L
        const val MOST_PRESSES = 8
        const val LOOKS = 6
        const val ANSWER_LOOKS = 20
        const val FIND_ROUNDS = 3
        const val REFUSED = 400
        const val SERVER_ERROR = 500
        val LOOK_GAP = 300.milliseconds
        val SETTLE = 400.milliseconds
        val FIND_GAP = 1.seconds
        val START_WAIT = 10.seconds

        fun pathOf(url: String): String =
            url
                .substringAfter("://")
                .substringAfter('/', "")
                .substringBefore('#')
                .substringBefore('?')
                .let { "/$it" }

        fun originOf(url: String): String = url.split('/').take(3).joinToString("/")
    }
}
