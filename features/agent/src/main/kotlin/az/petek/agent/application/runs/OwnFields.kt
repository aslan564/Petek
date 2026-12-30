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
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.PageElement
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
 * Which parts of the page are such fields is found while nothing that writes can leave the browser; a part that sends
 * something, leads away or offers things to choose from is left alone, and so is a box that asks how to reach somebody.
 */
internal class OwnFields(
    private val trace: RunTrace,
    private val work: OwnWork,
    private val findings: RecordFindings,
    private val late: suspend () -> Boolean,
    private val name: (String) -> RecordText,
) {
    private val session get() = trace.runtime.session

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
    )

    private enum class Kind { TEXT, NUMBER, LINK }

    /** What is typed into a box and what the page is looked through for afterwards. */
    private class Typed(
        val whole: String,
        val seen: String,
    )

    suspend fun check() {
        val fields = find()
        for (field in fields) {
            if (late()) {
                findings.untried += "'${field.label}' of ${work.kind}"
                continue
            }
            try {
                follow(field)
            } catch (e: BrowserActionException) {
                findings.untried += "'${field.label}' of ${work.kind} (${e.message.orEmpty().lineSequence().first().take(MAX_SAID)})"
            }
        }
    }

    // --- which fields there are -----------------------------------------------------------------------------------------

    private suspend fun find(): List<Field> {
        session.mutations(trace.now())
        val before = trace.now()
        if (!work.open()) return emptyList()
        val asked = session.mutations(before).map { "${it.method} ${it.origin.orEmpty()}${it.path}" }.toSet()
        val fields = mutableListOf<Field>()
        if (!session.holdWrites(asked)) return emptyList()
        try {
            if (!work.open()) return emptyList()
            session.stoppedWrites()
            val here = session.currentUrl()
            val parts = parts()
            for ((place, part) in parts.withIndex()) {
                if (fields.size >= MOST_FIELDS || late()) break
                if (work.name.code in part.name || UnsafeLinks.looksUnsafe(part.name) || part.name.length > LONGEST_NAME) continue
                val box =
                    try {
                        opened(place, part.name)
                    } catch (e: BrowserActionException) {
                        // Something lies over it, or it went away: no field a person could press.
                        logger.debug { "'${part.name}' could not be pressed: ${e.message}" }
                        null
                    }
                val left = session.currentUrl() != here
                val sent = session.stoppedWrites().isNotEmpty()
                val offers = session.snapshot().elements.any { it.role == "option" }
                if (box != null && !left && !sent && !offers) {
                    kindOf("${part.name} ${box.name}")?.let {
                        fields +=
                            Field(place, parts.size, part.name, labelOf(part.name), box.name, it)
                    }
                }
                if (left || sent || box != null) {
                    if (!work.open()) break
                    session.stoppedWrites()
                }
            }
        } finally {
            session.releaseWrites()
        }
        return fields
    }

    private suspend fun parts(): List<PageElement> =
        session.snapshot().elements.filter {
            it.role == "clickable" && it.enabled &&
                !it.inDialog
        }

    /**
     * Presses the [place]th part, called [label] now, and gives the box that comes up. Where a part only changes under the mouse, what it
     * says last is pressed then, which is where its value stands; never a link, which leads away.
     */
    private suspend fun opened(
        place: Int,
        label: String,
    ): PageElement? {
        val before = session.snapshot().elements
        val standing = before.filter(BuildWords::isText).map { it.name }
        val part = parts().getOrNull(place)?.takeIf { it.name == label } ?: return null
        trace.paced("press '${label.take(MAX_SAID)}'") { session.click(part.ref) }
        delay(LOOK_GAP)
        fresh(standing)?.let { return it }
        val now = parts().getOrNull(place)?.takeIf { it.name.startsWith(label) } ?: return null
        val value = "[data-petek-ref=\"${now.ref}\"] >> :text-matches(\"\\\\S\"):not(a):not(a *) >> nth=-1"
        if (!session.isSelectorVisible(value)) return null
        trace.paced("press the value of '${label.take(MAX_SAID)}'") { session.clickSelector(value) }
        delay(LOOK_GAP)
        return fresh(standing)
    }

    private suspend fun fresh(standing: List<String>): PageElement? =
        session.snapshot().elements.filter(BuildWords::isText).let { boxes ->
            val left = standing.toMutableList()
            boxes.firstOrNull { !left.remove(it.name) }
        }

    // --- what becomes of a value ----------------------------------------------------------------------------------------

    private suspend fun follow(field: Field) {
        val silent = field.kind == Kind.LINK && refusesSilently(field)
        val first = values(field).firstOrNull { enter(field, it) }
        if (first == null) {
            findings.untried += "'${field.label}' of ${work.kind} (it did not take what was typed)"
            return
        }
        if (silent) {
            findings.found(
                FailureReason.UNEXPECTED_RESULT,
                "'${field.label}' of ${work.kind} did not take '$NO_LINK' and no word on the page says why",
            )
        }
        if (keeps(field, first)) escaped(field, first)
    }

    /** Types [value] and presses Enter; true when the page took it: the box is gone and the value stands in its place. */
    private suspend fun enter(
        field: Field,
        value: Typed,
    ): Boolean {
        val box = open(field, null) ?: return false
        type(box, value)
        trace.paced("press Enter in '${box.name}'") { session.press(box.ref, "Enter") }
        delay(SAVES_WITHIN)
        return !isOpen(field) && shows(field, value)
    }

    private suspend fun keeps(
        field: Field,
        value: Typed,
    ): Boolean {
        findings.judged++
        repeat(2) {
            if (!work.open()) return false
            if (shows(field, value)) return true
        }
        findings.found(
            FailureReason.EDIT_LOST,
            "'${value.whole}' typed into '${field.label}' of ${work.kind} was shown there and is gone after its page was opened again",
        )
        return false
    }

    /**
     * Another value left with Escape is not to be kept. Where it is, one more is typed and the page left without Escape: a page
     * that keeps that one too saves whatever is typed, and Escape has nothing to take back there.
     */
    private suspend fun escaped(
        field: Field,
        current: Typed,
    ) {
        val value = value(field.kind, 1)
        val box = open(field, current) ?: return
        type(box, value)
        session.mutations(trace.now())
        val since = trace.now()
        trace.paced("press Escape in '${box.name}'") { session.press(box.ref, "Escape") }
        delay(SAVES_WITHIN)
        val answers = session.mutations(since).filter(BuildWords::mayWrite)
        findings.judged++
        repeat(2) { if (!work.open() || !shows(field, value)) return }
        val other = value(field.kind, 2)
        val again = open(field, value)
        if (again == null) {
            findings.untried += "Escape in '${field.label}' of ${work.kind} (it did not open again)"
            return
        }
        type(again, other)
        if (!work.open() || shows(field, other)) return
        findings.found(
            FailureReason.RECORD_WRONG,
            "'${value.whole}' typed into '${field.label}' of ${work.kind} and left with Escape was saved" +
                answers.firstOrNull()?.let { " (${it.describe()})" }.orEmpty(),
        )
    }

    private suspend fun type(
        box: PageElement,
        value: Typed,
    ) {
        trace.act("fill '${box.name}' '${value.whole}'") { session.fill(box.ref, value.whole) }
        delay(SAVES_WITHIN)
    }

    /** Whether the empty [field] neither takes what is no link at all nor says a word about it, twice. */
    private suspend fun refusesSilently(field: Field): Boolean {
        val box = open(field, null) ?: return false
        trace.act("fill '${box.name}' '$NO_LINK'") { session.fill(box.ref, NO_LINK) }
        val before = words()
        session.mutations(trace.now())
        val since = trace.now()
        repeat(2) {
            val now = session.snapshot().elements.firstOrNull { BuildWords.isText(it) && it.value == NO_LINK } ?: return false
            trace.paced("press Enter in '${now.name}'") { session.press(now.ref, "Enter") }
            delay(SAVES_WITHIN)
        }
        findings.judged++
        val stays = session.snapshot().elements.any { BuildWords.isText(it) && it.value == NO_LINK }
        return stays && session.mutations(since).none(BuildWords::mayWrite) && words() == before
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
        val boxes = session.snapshot().elements.filter(BuildWords::isText)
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
    private fun values(field: Field): List<Typed> {
        val any = value(field.kind, 0)
        if (field.kind != Kind.LINK || !SERVICE.matches(field.label) || LINKS.containsMatchIn(field.label)) return listOf(any)
        return listOf(any, Typed("https://www.${field.label.lowercase()}.com/${any.seen}", any.seen))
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

    private fun kindOf(words: String): Kind? =
        when {
            LEFT_ALONE.containsMatchIn(words) -> null
            LINKS.containsMatchIn(words) -> Kind.LINK
            NUMBER_WORDS.containsMatchIn(words) -> Kind.NUMBER
            else -> Kind.TEXT
        }

    /** A field with nothing in it often says its name twice, the second time where the value will stand. */
    private fun labelOf(words: String): String {
        val half = words.length / 2
        return if (words.length % 2 == 1 && words.take(half) == words.drop(half + 1)) words.take(half) else words
    }

    private companion object {
        const val MOST_FIELDS = 6
        const val LONGEST_NAME = 80
        const val MAX_SAID = 60
        const val SHOWN_LOOKS = 10
        const val NO_LINK = "pətək link deyil"
        val NUMBERS = listOf("417", "538", "649")
        val SERVICE = Regex("[A-Za-z]{3,20}")
        val SPACES = Regex("\\s+")
        val LOOK_GAP = 400.milliseconds
        val SAVES_WITHIN = 1.5.seconds

        fun word(words: String) = Regex("(?<!\\p{L})(?:$words)(?!\\p{L})", RegexOption.IGNORE_CASE)

        /** Whoever is named there may be written to, and a date or a time is not typed like a text. */
        val LEFT_ALONE =
            word(
                "e-?mails?|phones?|mobile|tel|owner|assignee|members?|users?|password|key|token|search|filter|date|time|due|birthday|" +
                    "e-?poçt|telefon\\p{L}*|sahib\\p{L}*|istifadəçi\\p{L}*|parol|axtar\\p{L}*|tarix\\p{L}*|vaxt\\p{L}*|" +
                    "почта|телефон|владелец|пользовател\\p{L}*|пароль|поиск|дата|время|срок|e-?posta|sahibi|kullanıcı|şifre|ara|tarih\\p{L}*|saat",
            )
        val LINKS = word("urls?|links?|domains?(?: names?)?|website|web|sayt|keçid|ссылка|сайт|домен|bağlantı|site|alan adı")
        val NUMBER_WORDS =
            word(
                "amount|revenue|price|cost|total|number|count|quantity|employees|budget|currency|məbləğ|qiymət|say|miqdar|büdcə|valyuta|" +
                    "сумма|цена|количество|число|бюджет|валюта|tutar|fiyat|sayı|adet|miktar|bütçe|para birimi",
            )
    }
}
