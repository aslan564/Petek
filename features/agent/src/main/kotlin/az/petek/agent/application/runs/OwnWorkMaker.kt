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
import az.petek.browser.domain.BrowserContextLostException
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
 * word that saves or leads on, or as one of several to choose. Before each press the words on the way, the page that is open and
 * the fields that came up are judged by the rule `record_checks` has ([AboutOthers]): what is about people, access, money or
 * messages is left alone. What was made counts only once a page that is about it alone shows its name again.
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
    private val pages = RecordPages(trace, page, button, list = null)
    private val start = trace.now().wall
    private var codes = 0

    private var standing: Set<Key> = emptySet()
    private val pressed = HashSet<Key>()

    /** What the page of the button names already: whatever leads there was not made now. */
    private var known: Set<String> = emptySet()

    /** The words of all that was pressed on the way, the button first: what they lead to is about what they say. */
    private val way = mutableListOf<String>()

    /** Something was chosen on another page than that of the button: what is open now may be what others have. */
    private var choseElsewhere = false

    /** The button was pressed and nothing after it. */
    private var begun = false

    /** The site took something since the button was pressed, and it has no name yet. */
    private var unnamed = false

    /** Which of [SOMEBODY] the page of the button had before it was pressed. */
    private var asksAnyway: Set<String> = emptySet()

    /** What the button itself says, and the entry of its menu that was pressed. */
    private var words = ""
    private var chosenKind = ""

    /** A name of the run's own that no page has yet. */
    fun name(word: String = "iş"): RecordText = RecordText.plain(RecordText.code(start.toEpochMilli() * CODES_APART + codes++), word)

    /** What the button offers to make, each by its words; empty when it starts one thing at once or offers nothing to a tester. */
    suspend fun kinds(): List<String> {
        begin()
        begun = true
        val fresh = fresh()
        if (nameField(fresh) != null) return emptyList()
        return fresh.filter { mayChoose(it, fresh) }.map { it.name.trim() }.distinct()
    }

    /**
     * Builds one thing, the one called [kind] in the button's menu when it has one. Goes on from [kinds] when nothing was done
     * since: a button that makes a thing at once would leave one without a name behind.
     */
    suspend fun make(kind: String?): Built {
        if (!begun) begin()
        begun = false
        val built =
            try {
                lead(kind)
            } catch (e: BrowserContextLostException) {
                throw e
            } catch (e: BrowserActionException) {
                // A button that went away or lies under something: what cannot be pressed is not built.
                Built.Not(firstLine(e))
            }
        noteAnswers()
        if (built !is Built.Not || !unnamed) return built
        return Built.Not("${built.why}; something without a name may have stayed on the site", built.broke)
    }

    private suspend fun lead(kind: String?): Built {
        if (kind != null) {
            val item = fresh().firstOrNull { it.name.trim() == kind } ?: return Built.Not("'$kind' was not offered again")
            press(item)
        }
        repeat(MOST_PRESSES) {
            val fresh = fresh()
            val field = nameField(fresh)
            if (field != null) return named(field, fresh, BuildWords.thing(kind ?: words))
            val next = next(fresh) ?: return Built.Not("nothing more was offered that is surely no person, and nothing asked for a name")
            refusal(next.name, fresh)?.let { return Built.Not(it) }
            press(next)
        }
        return Built.Not("no name was asked for after $MOST_PRESSES choices")
    }

    /** What leads to the name; a form that asks for something else is not sent without one, as its thing would never be found again. */
    private suspend fun next(fresh: List<PageElement>): PageElement? =
        fresh.singleOrNull { BuildWords.leadsOn(it) && it.enabled }
            ?: fresh
                .singleOrNull { BuildWords.saves(it) && it.enabled }
                ?.takeIf { fresh.none(BuildWords::isText) && (it.inDialog || isThere() || BuildWords.keepsIt(it.name)) }
            ?: fresh.firstOrNull { mayChoose(it, fresh) }

    /** Whether the page of the button is still open; on another everything came up, what others have as well. */
    private suspend fun isThere() = pathOf(session.currentUrl()) == from

    private suspend fun mayChoose(
        element: PageElement,
        among: List<PageElement>,
    ) = BuildWords.isChoice(element) && (element.role == "menuitem" || isSource(element)) &&
        among.none(BuildWords::asksForSomebody) &&
        refusal("create", among.filter(BuildWords::isText), element) == null

    /** A heading that stood there before says nothing about a list that came up since, also in a dialog with an address of its own. */
    private suspend fun isSource(option: PageElement) =
        BuildWords.isSource(option) && !((option.inDialog || isThere()) && option.section in sections)

    /**
     * The headings that tell what is made: all those of a dialog, also one that stood there before, for what might reach somebody is left
     * alone. On a page only those over the [field] of the name and what is pressed, and of what came up before that field: it may have
     * other parts ("Meetings"). Another page may share its heading with the one before, and it tells all the same.
     */
    private suspend fun headingsOver(
        among: List<PageElement>,
        field: PageElement?,
        pressed: List<PageElement>,
    ): List<String> {
        val onPage =
            if (isThere()) {
                val before = if (field == null) emptyList() else among.takeWhile { it !== field }
                (before + listOfNotNull(field) + pressed).filter { it.section !in sections }
            } else {
                listOfNotNull(field) + pressed
            }
        return (among.filter { it.inDialog } + onPage).mapNotNull { it.section }.distinct()
    }

    /** What the page of the button sends by being opened: no answer to a press. */
    private var opening: Set<String> = emptySet()

    /** The path of that page, and its main headings: while it is open they say nothing about what came up on it. */
    private var from = ""
    private var titles: Set<String> = emptySet()

    /** The headings its elements stand under. */
    private var sections: Set<String> = emptySet()

    private suspend fun begin() {
        session.mutations(trace.now())
        val before = trace.now()
        trace.open(page)
        if (!trace.waitFor(button, START_WAIT)) throw missing("has no button ${trace.describe(button)} now")
        from = pathOf(session.currentUrl())
        titles =
            session
                .pageFacts()
                ?.headings
                .orEmpty()
                .toSet()
        opening =
            session
                .mutations(before)
                .filterNot(BuildWords::takesAllOrders)
                .map(::requestOf)
                .toSet()
        val stood = session.snapshot().elements
        standing = stood.map(::keyOf).toSet()
        sections = stood.mapNotNull { it.section }.toSet() + titles
        pressed.clear()
        way.clear()
        choseElsewhere = false
        chosenKind = ""
        known =
            (
                session
                    .pageFacts()
                    ?.links
                    .orEmpty()
                    .map { it.url } + session.currentUrl()
            ).flatMap { OwnWork.thingsIn(it) }.toSet()
        words =
            listOfNotNull(
                trace.attribute(button, "aria-label"),
                session.readText(button),
            ).firstOrNull { it.any(Char::isLetter) }.orEmpty().trim()
        asksAnyway = SOMEBODY.filter { session.isSelectorVisible(it) }.toSet()
        // The draft judged the button it saw; the selector may lead to another one by now.
        if (UnsafeLinks.looksUnsafe(words)) throw missing("has another button there now: '$words'")
        refusal(words, emptyList())?.let { throw missing("has a button '$words' that is not pressed: $it") }
        way += words
        noteAnswers()
        unnamed = false
        trace.click(button)
        settle()
    }

    private fun missing(what: String) = RunFailure(FailureReason.MISSING_PREREQUISITE, "${trace.addressOf(page)} $what")

    /** Reads what the site answered so far; what it took before a name was given has none. */
    private suspend fun noteAnswers() {
        if (session.mutations(marked ?: trace.now()).any { it.status < REFUSED_FROM && mayWrite(it, words) }) unnamed = true
        marked = trace.now()
    }

    private fun mayWrite(
        answer: ObservedMutation,
        about: String,
    ) = requestOf(answer) !in opening && BuildWords.mayWrite(answer, about)

    private var marked: HarnessTimestamp? = null

    /**
     * What came up since the button was pressed and was not pressed itself; of a dialog that is open, only what it holds. Where the page
     * had one that is called the same, nobody can tell which is new, so none is: a row that was there has a "Name" and a "Save" too.
     */
    private suspend fun fresh(): List<PageElement> {
        repeat(LOOKS) { look ->
            val elements = session.snapshot().elements
            val fresh =
                elements.filter { element ->
                    val key = keyOf(element)
                    key !in standing && key !in pressed && !UnsafeLinks.looksUnsafe(element.name)
                }
            val inDialog = fresh.filter { it.inDialog }
            if (fresh.isNotEmpty() || look == LOOKS - 1) return inDialog.ifEmpty { fresh }
            delay(LOOK_GAP)
        }
        return emptyList()
    }

    /** A field outside a dialog that says something already may be a row that was only drawn late. */
    private fun nameField(fresh: List<PageElement>): PageElement? =
        fresh.filter(BuildWords::takesName).firstOrNull { field ->
            (field.inDialog || field.value.isNullOrBlank()) && fresh.count { keyOf(it) == keyOf(field) } == 1
        }

    private suspend fun named(
        field: PageElement,
        fresh: List<PageElement>,
        kind: String,
    ): Built {
        val saves = savesOf(field, fresh)
        val save = saves.singleOrNull()
        if (saves.size > 1) return Built.Not("it was not sure which of ${saves.joinToString { "'${it.name}'" }} keeps it")
        if (save == null && fresh.any(BuildWords::saves)) return Built.Not("no button beside its name says that it keeps it")
        refusal(save?.name ?: "create", fresh)?.let { return Built.Not(it) }
        // Enter presses whatever button the form has.
        if (save == null) {
            if (choseElsewhere) return Built.Not("its name stands on another page, which may be about something chosen there")
            fresh.firstOrNull { BuildWords.doesMore(it) || (it.role == "button" && refusal(it.name, fresh) != null) }?.let {
                return Built.Not("beside its name stands '${it.name}', which may do more than keep it")
            }
        }
        // Where the way led through something, as a project with a form for its card, that is not what was made.
        known = known + OwnWork.thingsIn(session.currentUrl(), within = true)
        val needsName = save != null && holdsBack(field, save, "")
        val name = name()
        type(field, name.whole)
        noteAnswers()
        val since = marked ?: trace.now()
        val button =
            save?.let { named ->
                now { it.name == named.name && it.role == named.role && it.inDialog == named.inDialog }.singleOrNull()
                    ?: return Built.Not("'${named.name}' does not stand there alone any more")
            }
        if (button == null) {
            val box = now { it.role == field.role && name.code in it.value.orEmpty() }.singleOrNull()
            if (box == null) return Built.Not("its field did not keep the name that was typed")
            trace.paced("press Enter in '${field.name}'") { session.press(box.ref, "Enter") }
        } else {
            if (!button.enabled) return Built.Not("'${button.name}' stayed held back after a name was typed")
            press(button)
        }
        val answers = answered(since, kind)
        val taken = answers.filter { it.status < REFUSED_FROM }
        if (taken.isEmpty()) {
            val told = answers.joinToString { it.describe() }
            // Another refusal beside it may be the answer, and the error that of something else.
            val open = session.networkObservation().pendingCalls > 0
            return if (answers.isNotEmpty() && !open && answers.all { it.status >= SERVER_ERROR }) {
                Built.Not("the site answered $told", broke = true)
            } else {
                Built.Not(if (told.isEmpty()) "no answer was seen, so '${name.whole}' may have been made" else "nothing was saved ($told)")
            }
        }
        unnamed = false
        marked = trace.now()
        val address = find(name) ?: return Built.Not("no page about it alone was found after it was saved as '${name.whole}'")
        val called =
            taken
                .filter { it.method == "POST" }
                .map { it.path }
                .distinct()
                .singleOrNull()
                ?.let(OwnWork::calledIn)
        return Built.Made(OwnWork(trace, name, kind, address, needsName, called))
    }

    /** The buttons that may keep what [field] names: of its dialog or its form; elsewhere one that says so and names nothing else. */
    private suspend fun savesOf(
        field: PageElement,
        fresh: List<PageElement>,
    ): List<PageElement> {
        val saves = fresh.filter { BuildWords.saves(it) && it.inDialog == field.inDialog }
        if (field.inDialog) return saves.takeLast(1) + saves.dropLast(1).filter { keyOf(it) == keyOf(saves.last()) }
        val own = session.again(field)?.let { session.submits(it) }.orEmpty()
        if (own.isNotEmpty()) return saves.filter { it.name.trim() in own }
        return saves.filter { BuildWords.keepsIt(it.name) }.ifEmpty { if (isThere()) saves else emptyList() }
    }

    /** Whether [save] cannot be pressed while [text] stands in [field]. */
    private suspend fun holdsBack(
        field: PageElement,
        save: PageElement,
        text: String,
    ): Boolean {
        type(field, text)
        delay(LOOK_GAP)
        return now { it.name == save.name && it.role == save.role && it.inDialog == save.inDialog }.singleOrNull()?.enabled == false
    }

    private suspend fun type(
        field: PageElement,
        text: String,
    ) {
        val box =
            now { it.role == field.role && it.name == field.name && it.inDialog == field.inDialog }.singleOrNull()
                ?: throw BrowserActionException("'${field.name}' does not stand there alone any more")
        trace.act("fill '${field.name}' '$text'") { session.fill(box.ref, text) }
    }

    private suspend fun now(which: (PageElement) -> Boolean): List<PageElement> = session.snapshot().elements.filter(which)

    /**
     * The address of the page that is about the thing called [name] alone: where a link that says its name leads, or where the site went.
     * A page that only lists it (its project, a board with its card) is never that one: what it names may not have been there before, and
     * the page has to be called by the name.
     */
    private suspend fun find(name: RecordText): String? {
        repeat(FIND_ROUNDS) {
            delay(FIND_GAP)
            session.awaitDrawn()
            val here = session.currentUrl()
            // `/projects/12?task=7` cut to its path is the address of the project, which is not called by the name.
            val links = pages.ownLinks(name.code).filterNot(UnsafeLinks::looksUnsafe).map(::plain)
            val places = (links + plain(here)).distinct().filter(::isNew)
            for (place in places) {
                trace.openUrl(place)
                val shown = session.showsWithin(name.code) && OwnWork.idIn(session.currentUrl()) == OwnWork.idIn(place)
                if (shown && isCalled(name)) return place
            }
            if (places.isNotEmpty()) trace.openUrl(here)
        }
        return null
    }

    /** Whether [address] is that of one thing no page named before the button was pressed. */
    private fun isNew(address: String): Boolean =
        OwnWork.idIn(address) != null && (OwnWork.thingsIn(address) - OwnWork.thingsIn(address, within = true)).none { it in known }

    /** Whether the open page is called [name]: by its title, its heading or the field its own name stands in. */
    private suspend fun isCalled(name: RecordText): Boolean {
        val facts = session.pageFacts()
        if ((facts?.headings.orEmpty() + facts?.title.orEmpty()).any { it.contains(name.code, ignoreCase = true) }) return true
        // Of rows that are filled in where they stand each has such a field, below the name of what holds them.
        if (facts?.headings.orEmpty().any { it !in titles }) return false
        val boxes = session.snapshot().elements.filter { BuildWords.isText(it) && !BuildWords.looksFor(it) }
        return boxes
            .firstOrNull()
            ?.value
            .orEmpty()
            .trim() == name.whole && boxes.count { it.name == boxes.first().name } == 1
    }

    /** What the site answered until it took something; a side request that is refused, or fails, may be answered first. */
    private suspend fun answered(
        since: HarnessTimestamp,
        kind: String,
    ): List<ObservedMutation> {
        var answers = emptyList<ObservedMutation>()
        repeat(ANSWER_LOOKS) {
            delay(LOOK_GAP)
            answers = session.mutations(since).filter { mayWrite(it, kind) }
            if (answers.any { it.status < REFUSED_FROM }) return answers
        }
        return answers
    }

    private suspend fun press(element: PageElement) {
        if (element.role == "menuitem") chosenKind = element.name
        if (BuildWords.isChoice(element) && !isThere()) choseElsewhere = true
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
     * Why the button [saves] is not pressed among the elements [among] that came up, reached by what was pressed so far and [next]; null
     * when it makes a thing of the tester's own. A page is judged by its address, and a thing to choose by the page of such things.
     */
    private suspend fun refusal(
        saves: String,
        among: List<PageElement>,
        next: PageElement? = null,
    ): String? {
        val asked =
            among
                .filter(
                    BuildWords::isText,
                ).map { RecordCandidate.Asked("${it.name} ${it.description.orEmpty()}", "text", it.name) }
        if (asked.any { RecordForm.isNotForTrials(it.words) }) return "its form asks for a card, a connection or permissions"
        val field = nameField(among)
        val made =
            listOf(
                words,
                saves,
                chosenKind,
                next?.takeIf { it.role == "menuitem" }?.name,
                field?.name,
            )
        val shared = if (isThere()) titles else emptySet()
        val headings =
            session
                .pageFacts()
                ?.headings
                .orEmpty()
                .filter { it !in shared }
        val told = made.filterNotNull() + headings + headingsOver(among, field, among.filter { it.name == saves } + listOfNotNull(next))
        val open = listOf(trace.addressOf(page), session.currentUrl()).map(::pathOf)
        if (open.any { AboutOthers.gathersPeople(it, told) }) return "it brings people together, who hear of it"
        val special = if (among.isEmpty()) emptyList() else SOMEBODY.filter { it !in asksAnyway && session.isSelectorVisible(it) }
        if (PASSWORD in special) return "its form asks for a password"
        // An entry of a menu says what is made; what a list offers (a table called "Orders") is only what it is made from.
        val chosen =
            next
                ?.takeIf { it.role == "menuitem" }
                ?.name
                ?.trim()
                ?.replace(' ', '-')
        val places =
            listOf(trace.addressOf(page), session.currentUrl()).map(::pathOf) + listOfNotNull(chosen, chosen?.plus("s")).map { "/$it" }
        return places.firstNotNullOfOrNull { place ->
            AboutOthers.refusal(
                RecordCandidate(
                    page = place,
                    button = saves,
                    opener = (way + next?.name.orEmpty()).joinToString(" ").trim(),
                    fields = asked + listOfNotNull(RecordCandidate.Asked("", "email").takeIf { special.isNotEmpty() }),
                    listed = false,
                ),
            )
        }
    }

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
        const val SERVER_ERROR = 500
        const val PASSWORD = "input[type=password] >> nth=0"
        val SOMEBODY = listOf(PASSWORD, "input[type=email] >> nth=0", "input[type=tel] >> nth=0")
        val LOOK_GAP = 300.milliseconds
        val SETTLE = 400.milliseconds
        val FIND_GAP = 1.seconds
        val START_WAIT = 10.seconds

        fun plain(address: String): String = address.substringBefore('#').substringBefore('?')

        fun pathOf(url: String): String = plain(url).substringAfter("://").substringAfter('/', "").let { "/$it" }
    }
}
