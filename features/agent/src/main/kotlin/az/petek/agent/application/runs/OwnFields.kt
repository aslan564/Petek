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
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val logger = KotlinLogging.logger {}

/**
 * The fields the page of [work] shows as plain text and turns into a box when they are pressed: each is given a value, which is
 * to be there when the page is opened again, and then another that is left with Escape, which is not.
 *
 * Which parts of the page are such fields is found while nothing that writes can leave the browser: a value is typed and entered there
 * first, and only where that would change [work] alone ([OwnWork.changes]) is it done for good. A page of one's own shows what belongs
 * to others too, as a view shows everybody's records, and a line for a comment looks like a field.
 */
internal class OwnFields(
    private val trace: RunTrace,
    private val work: OwnWork,
    private val guard: OwnGuard,
    private val findings: RecordFindings,
    private val late: suspend () -> Boolean,
    private val name: (String) -> RecordText,
) {
    private val session get() = trace.runtime.session
    private val escape = EscapeCheck(trace, guard, findings)

    /** One such field: the [place]th part of the page that can be pressed, as it stands when the page was just opened. */
    private class Field(
        val place: Int,
        /** How many parts the page had then. */
        val parts: Int,
        /** All it said then. */
        val words: String,
        val label: String,
        val box: String,
        val kind: Kind,
        /** What it was seen to take. */
        val value: Typed,
    )

    private enum class Kind { TEXT, NUMBER, LINK }

    /** What is typed into a box and what the page is looked through for afterwards. */
    private class Typed(
        val whole: String,
        val seen: String,
    ) {
        /** How a request may say it. */
        fun said() = listOf(whole, seen)
    }

    suspend fun check() {
        for (field in find()) {
            if (late()) {
                findings.untried += "'${field.label}' of ${work.kind}"
                continue
            }
            try {
                val typed = (0..2).map { value(field.kind, it) } + field.value
                follow(field, typed)
            } catch (e: BrowserContextLostException) {
                throw e
            } catch (e: BrowserActionException) {
                findings.untried += "'${field.label}' of ${work.kind} (${firstLine(e)})"
            }
        }
    }

    // --- which fields there are -----------------------------------------------------------------------------------------

    private suspend fun find(): List<Field> {
        val fields = mutableListOf<Field>()
        val noted = findings.untried.size
        val tried = guard.trial { page -> fields.also { look(page, it) } }
        if (tried == null) untried("the fields of ${work.kind}", "its page could not be tried without changing something")
        if (tried?.isEmpty() == true &&
            findings.untried.size == noted
        ) {
            untried("the fields of ${work.kind}", "none opened when it was pressed")
        }
        return fields
    }

    private suspend fun look(
        page: HeldPage,
        fields: MutableList<Field>,
    ) {
        val all = "the other fields of ${work.kind}"
        val here = session.currentUrl()
        val parts = parts()
        var unreached = 0
        var idle = 0
        for ((place, part) in parts.withIndex()) {
            // Fields stand together; a long row of parts that are none is a table or a list.
            if (fields.size >= MOST_FIELDS || idle >= MOST_IDLE) return untried(all, "no more were looked for")
            if (late()) return untried(all, "no time was left")
            if (work.name.code in part.name || UnsafeLinks.looksUnsafe(part.name) || part.name.length >= LONGEST_NAME) continue
            // A page opened since may have found a way past what holds it.
            if (!session.stillHoldsWrites()) return untried(all, "the browser could no longer keep the page from changing something")
            var touched = true
            var isField = false
            try {
                val box = opened(place, part.name)
                unreached = 0
                isField = box != null
                idle = if (box == null) idle + 1 else 0
                val sent = page.wanted().isNotEmpty()
                val offers = session.snapshot().elements.any { it.role == "option" }
                touched = box != null || sent || session.currentUrl() != here
                val kind = box?.let { kindOf("${part.name} ${it.name}", it.role) }
                if (box != null) {
                    val label = labelOf(part.name)
                    val value =
                        if (kind == null || sent || offers || session.currentUrl() != here) null else taken(page, box, label, kind)
                    if (kind == null || value == null) {
                        val why =
                            if (kind ==
                                null
                            ) {
                                "what is written there may reach somebody"
                            } else {
                                "it was not sure that only it would change"
                            }
                        untried("'${shortOf(label)}' of ${work.kind}", why)
                    } else {
                        fields += Field(place, parts.size, part.name, label, box.name, kind, value)
                    }
                }
            } catch (e: BrowserContextLostException) {
                throw e
            } catch (e: BrowserActionException) {
                // Something lies over it, or it went away: no field a person could press.
                logger.debug { "'${part.name}' could not be pressed: ${e.message}" }
                if (isField) {
                    untried("'${shortOf(labelOf(part.name))}' of ${work.kind}", firstLine(e))
                } else if (++unreached >= MOST_UNREACHED) {
                    return untried(all, "something lies over them")
                }
            }
            if (touched) {
                page.wanted()
                if (!work.open()) return untried(all, "its page did not open again")
                page.wanted()
            }
        }
    }

    /** The value [box] would send, when that would change [work] and nothing else; null when it sends none, or anything besides. */
    private suspend fun taken(
        page: HeldPage,
        box: PageElement,
        label: String,
        kind: Kind,
    ): Typed? {
        for (value in values(label, kind)) {
            val now = boxCalled(box.name) ?: return null
            trace.act("fill '${box.name}' '${value.whole}'") { session.fill(now.ref, value.whole) }
            // A page may draw its box anew while it is typed into.
            val filled = boxWith(value.whole, box.name) ?: return null
            trace.paced("press Enter in '${box.name}'") { session.press(filled.ref, "Enter") }
            repeat(SENT_LOOKS) {
                delay(LOOK_GAP)
                val sent = page.wanted()
                if (sent.isNotEmpty()) {
                    // What follows the first request belongs to it as well.
                    delay(LOOK_GAP)
                    return value.takeIf { (sent + page.wanted()).all { work.changes(it, value.said()) } }
                }
            }
        }
        return null
    }

    private suspend fun boxCalled(name: String): PageElement? =
        session.snapshot().elements.firstOrNull { BuildWords.takesText(it) && it.name == name }

    /** The box [text] was typed into: by that, as some are called by what they hold, or by its [name] where it writes the text its own way. */
    private suspend fun boxWith(
        text: String,
        name: String,
    ): PageElement? = session.snapshot().elements.firstOrNull { BuildWords.takesText(it) && it.value == text } ?: boxCalled(name)

    private suspend fun parts(): List<PageElement> =
        session.snapshot().elements.filter { it.role == "clickable" && it.enabled && !it.inDialog }

    /**
     * Presses the [place]th part, called [label] now, and gives the box that comes up. Where a part only changes under the mouse, what it
     * says last is pressed then, which is where its value stands; never a link, which leads away.
     */
    private suspend fun opened(
        place: Int,
        label: String,
    ): PageElement? {
        val before = session.snapshot().elements
        val standing = before.filter(BuildWords::takesText).map { it.name }
        val part = parts().getOrNull(place)?.takeIf { it.name == label } ?: return null
        trace.paced("press '${shortOf(label)}'") { session.click(part.ref) }
        delay(LOOK_GAP)
        fresh(standing)?.let { return it }
        val now = parts().getOrNull(place)?.takeIf { it.name.startsWith(label) } ?: return null
        val value = "[data-petek-ref=\"${now.ref}\"] >> :text-matches(\"\\\\S\"):not(a):not(a *) >> nth=-1"
        if (!session.isSelectorVisible(value)) return null
        trace.paced("press the value of '${shortOf(label)}'") { session.clickSelector(value) }
        delay(LOOK_GAP)
        return fresh(standing)
    }

    private suspend fun fresh(standing: List<String>): PageElement? =
        session.snapshot().elements.filter(BuildWords::takesText).let { boxes ->
            val left = standing.toMutableList()
            boxes.firstOrNull { !left.remove(it.name) }
        }

    // --- what becomes of a value ----------------------------------------------------------------------------------------

    private suspend fun follow(
        field: Field,
        typed: List<Typed>,
    ) {
        val said = typed.flatMap { it.said() } + NO_LINK
        guard.letting(said, { work.changes(it, said) }) { use(field, typed) }
    }

    private suspend fun use(
        field: Field,
        typed: List<Typed>,
    ) {
        val what = "'${field.label}' of ${work.kind}"
        if (field.kind == Kind.LINK && refusesSilently(field)) {
            findings.found(
                FailureReason.UNEXPECTED_RESULT,
                "$what did not take '$NO_LINK' and no word on the page says why",
            )
        }
        val answers = enter(field, field.value)
        if (answers == null) return untried(what, "it did not take what was typed")
        val refused = answers.any { it.status >= REFUSED_FROM } || session.isRefused(told)
        val held = guard.heldBack()
        if (!keeps(field, answers, sure = !refused && !held && guard.took(answers))) return
        if (late()) {
            untried("Escape in $what", "no time was left")
            return
        }
        // What the field holds now, so that its own part of the page is known again.
        var current = field.value
        val others = typed.slice(1..2)
        escape.check(
            what = what,
            values = others.map { it.whole },
            type = { whole ->
                open(field, current)?.also { trace.act("fill '${it.name}' '$whole'") { session.fill(it.ref, whole) } }
            },
            stands = { whole ->
                val value = others.first { it.whole == whole }
                when {
                    !work.open() -> null
                    shows(field, value) -> true.also { current = value }
                    parts().size == field.parts -> false
                    else -> null
                }
            },
        )
    }

    /** What the page said is wrong before a value was typed into it. */
    private var told: Map<String, Int> = emptyMap()

    /** Types [value] and presses Enter; what the site answered when the page took it: the box is gone and the value stands in its place. */
    private suspend fun enter(
        field: Field,
        value: Typed,
    ): List<ObservedMutation>? {
        val opened = open(field, null) ?: return null
        told = session.refusals()
        val box = session.again(opened) ?: return null
        val since = guard.begin()
        trace.act("fill '${box.name}' '${value.whole}'") { session.fill(box.ref, value.whole) }
        delay(LOOK_GAP)
        val filled = boxWith(value.whole, box.name) ?: return null
        trace.paced("press Enter in '${box.name}'") { session.press(filled.ref, "Enter") }
        // What a page saves a while after the last key is not to be cut off by leaving it.
        var looks = 0
        while (looks++ < ANSWER_LOOKS && !guard.took(session.mutations(since))) delay(LOOK_GAP)
        return session.mutations(since).takeIf { !isOpen(field) && shows(field, value) }
    }

    /** Whether the page still shows what was typed; told only when the site answered that it keeps it and it stands nowhere any more. */
    private suspend fun keeps(
        field: Field,
        answers: List<ObservedMutation>,
        sure: Boolean,
    ): Boolean {
        val value = field.value
        for (wait in LOST_LOOKS) {
            delay(wait)
            if (!work.open()) return false.also { untried("'${field.label}' of ${work.kind}", "its page did not open again") }
            if (shows(field, value)) {
                findings.judged++
                return true
            }
        }
        val own = answers.filter(work::isAbout)
        val before = parts().getOrNull(field.place)?.name == field.words
        val elsewhere = session.showsWithin(value.seen, LOOK_GAP) || words().contains(value.seen, ignoreCase = true)
        if (!before || elsewhere || !sure || own.isEmpty()) {
            untried("'${field.label}' of ${work.kind}", "it was not sure that the site had taken it")
            return false
        }
        findings.judged++
        findings.found(
            FailureReason.EDIT_LOST,
            "'${value.whole}' typed into '${field.label}' of ${work.kind} was shown there and is gone after its page was opened again " +
                "(${own.first().describe()})",
        )
        return false
    }

    /** Whether the empty [field] neither takes what is no link at all nor says a word about it, twice. */
    private suspend fun refusesSilently(field: Field): Boolean {
        val opened = open(field, null) ?: return false
        val before = words()
        val box = session.again(opened) ?: return false
        session.mutations(trace.now())
        val since = trace.now()
        trace.act("fill '${box.name}' '$NO_LINK'") { session.fill(box.ref, NO_LINK) }
        var said = false
        repeat(2) {
            val now = session.snapshot().elements.firstOrNull { BuildWords.takesText(it) && it.value == NO_LINK } ?: return false
            trace.paced("press Enter in '${now.name}'") { session.press(now.ref, "Enter") }
            // A word that goes again after a moment was said all the same.
            repeat(SAID_LOOKS) {
                delay(SAID_GAP)
                said = said || words() != before || session.isSelectorVisible(REFUSED)
            }
        }
        val stays = session.snapshot().elements.firstOrNull { BuildWords.takesText(it) && it.value == NO_LINK } ?: return false
        // An answer that is still on its way may bring the word.
        if (session.networkObservation().pendingCalls > 0) return false
        findings.judged++
        return !said && stays.description == box.description && session.mutations(since).none { BuildWords.mayWrite(it) }
    }

    private fun untried(
        what: String,
        why: String,
    ) {
        findings.untried += "$what ($why)"
    }

    private suspend fun words(): String =
        session
            .snapshot()
            .visibleText
            .replace(SPACES, " ")
            .trim()

    /**
     * Opens the page anew and the box of [field], which holds [current] now. Pressed only when the part in its place still says what it
     * said when nothing could leave the browser, or its own value: parts move when a page changes, and the next one may do anything.
     */
    private suspend fun open(
        field: Field,
        current: Typed?,
    ): PageElement? {
        if (!work.open()) return null
        val parts = parts()
        val part = parts.getOrNull(field.place) ?: return null
        val same = if (current == null) part.name == field.words else part.name.contains(current.seen, ignoreCase = true)
        if (!same || parts.size != field.parts) return null
        return opened(field.place, part.name)?.takeIf { it.name == field.box }
    }

    private suspend fun isOpen(field: Field): Boolean {
        val boxes = session.snapshot().elements.filter(BuildWords::takesText)
        return boxes.any { it.name == field.box && !it.value.isNullOrBlank() }
    }

    /** Whether the field itself shows [value]: elsewhere on the page it may stand in a list of what was changed. */
    private suspend fun shows(
        field: Field,
        value: Typed,
    ): Boolean {
        repeat(SHOWN_LOOKS) {
            val part = parts().getOrNull(field.place)
            if (part != null && part.name.contains(value.seen, ignoreCase = true)) return true
            delay(LOOK_GAP)
        }
        return false
    }

    /** What to type first; a link field called by the name of a service often takes only an address of that service. */
    private fun values(
        label: String,
        kind: Kind,
    ): List<Typed> {
        val any = value(kind, 0)
        if (kind != Kind.LINK || !SERVICE.matches(label) || LINKS.containsMatchIn(label)) return listOf(any)
        return listOf(any, Typed("https://www.${label.lowercase()}.com/${any.seen}", any.seen))
    }

    private fun value(
        kind: Kind,
        which: Int,
    ): Typed =
        when (kind) {
            // Three figures: no site writes them in another way.
            Kind.NUMBER -> NUMBERS[which].let { Typed(it, it) }

            Kind.LINK -> name("link").code.let { Typed("https://$it.example.com", it) }

            Kind.TEXT -> name("sahə").let { Typed(it.whole, it.code) }
        }

    private fun kindOf(
        words: String,
        role: String,
    ): Kind? =
        when {
            LEFT_ALONE.containsMatchIn(words) || BuildWords.namesSomebody(words) || toOthers(words) -> null
            role == "spinbutton" -> Kind.NUMBER
            LINKS.containsMatchIn(words) -> Kind.LINK
            NUMBER_WORDS.containsMatchIn(words) -> Kind.NUMBER
            else -> Kind.TEXT
        }

    private fun toOthers(words: String) =
        AboutOthers.refusal(
            RecordCandidate(page = "", button = "save", fields = listOf(RecordCandidate.Asked(words, "text")), listed = true),
        ) != null

    /** A field with nothing in it often says its name twice, the second time where the value will stand. */
    private fun labelOf(words: String): String {
        val half = words.length / 2
        return if (words.length % 2 == 1 && words.take(half) == words.drop(half + 1)) words.take(half) else words
    }

    private companion object {
        const val MOST_FIELDS = 6

        const val MOST_IDLE = 12

        /** With so many out of reach something lies over the page. */
        const val MOST_UNREACHED = 3
        const val LONGEST_NAME = 80
        const val SENT_LOOKS = 8
        const val ANSWER_LOOKS = 8
        const val SAID_LOOKS = 5
        const val SHOWN_LOOKS = 10
        const val NO_LINK = "pətək link deyil"
        val NUMBERS = listOf("417", "538", "649")
        val SERVICE = Regex("[A-Za-z]{3,20}")
        val SPACES = Regex("\\s+")
        val LOOK_GAP = 400.milliseconds
        val SAID_GAP = 300.milliseconds
        val LOST_LOOKS = listOf(0.seconds, 2.seconds, 3.seconds)

        /** Besides whoever [BuildWords.namesSomebody] knows: what is written there may reach somebody, and a date or a time is not typed like a text. */
        val LEFT_ALONE =
            BuildWords.word(
                "e-?mails?|phones?|mobile|tel|password|key|token|search|filter|date|time|due|birthday|" +
                    "comments?|messages?|reply|replies|invite\\p{L}*|share|contacts?|" +
                    "şərh\\p{L}*|rəy\\p{L}*|mesaj\\p{L}*|dəvət\\p{L}*|paylaş\\p{L}*|" +
                    "коммент\\p{L}*|сообщени\\p{L}*|пригла\\p{L}*|yorum\\p{L}*|davet\\p{L}*|" +
                    "e-?poçt|telefon\\p{L}*|parol|axtar\\p{L}*|tarix\\p{L}*|vaxt\\p{L}*|" +
                    "почта|телефон|пароль|поиск|дата|время|срок|e-?posta|şifre|ara|tarih\\p{L}*|saat",
            )
        val LINKS = BuildWords.word("urls?|links?|domains?(?: names?)?|website|web|sayt|keçid|ссылка|сайт|домен|bağlantı|site|alan adı")
        val NUMBER_WORDS =
            BuildWords.word(
                "amount|revenue|price|cost|total|number|count|quantity|employees|budget|currency|məbləğ|qiymət|say|miqdar|büdcə|valyuta|" +
                    "сумма|цена|количество|число|бюджет|валюта|tutar|fiyat|sayı|adet|miktar|bütçe|para birimi",
            )
    }
}
