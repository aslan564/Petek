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

import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.ClosedPageException
import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.StoppedWrite
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * A thing the run built for itself through the site's own buttons (a dashboard, a saved question, a view, a record) and
 * found again: the one way for a check to ask for something it may change. [address] opens it, [name] is what it is
 * called now and holds a code nothing else on the site has, and [open] opens it anew and says whether it is there.
 * Made by [OwnWorkMaker] only, which sees to it that [address] is the thing's own page and not that of what holds it.
 */
internal class OwnWork(
    private val trace: RunTrace,
    name: RecordText,
    /** What was made, by what was pressed to make it: "Dashboard", "Company". */
    val kind: String,
    /** The full address of its own page. */
    val address: String,
    /** The form for a new one held its button back while it had no name. */
    val needsName: Boolean,
    /** What the site's requests call such a thing, by the one that made it: `/questions/3` may be `/api/card/3` there. */
    private val called: String? = null,
) {
    private val session get() = trace.runtime.session

    var name: RecordText = name
        private set

    fun renamed(to: RecordText) {
        name = to
    }

    /** Opens [address] anew; true once the page shows [code], in a text or in a field. */
    suspend fun open(
        code: String = name.code,
        wait: Duration = SHOWN_WAIT,
    ): Boolean =
        try {
            trace.openUrl(address)
            passGreeting()
            shows(code, wait)
        } catch (_: ClosedPageException) {
            false
        }

    /** A window that comes up over a thing on its first visits, to explain it, is closed as a person closes it. */
    private suspend fun passGreeting() {
        if (session.snapshot().elements.any { it.inDialog }) trace.paced("press Escape") { session.pressSelector("body", "Escape") }
    }

    suspend fun shows(
        code: String = name.code,
        wait: Duration = SHOWN_WAIT,
    ): Boolean = session.showsWithin(code, wait)

    /** Whether the page open now is still that of this thing: a site may lead away from what is gone. */
    suspend fun isHere(): Boolean = idIn(session.currentUrl()) == idIn(address)

    /** [Companion.changes] of this thing. */
    fun changes(write: StoppedWrite): Boolean = changes(address, write, called)

    /** [Companion.takesAwayAlone] of this thing. */
    fun takesAwayAlone(write: StoppedWrite): Boolean = takesAwayAlone(address, write, called)

    /** Whether [answer] is to a request about this thing alone. */
    fun isAbout(answer: ObservedMutation): Boolean =
        isAbout(address, "${answer.method} ${answer.origin ?: originOf(address)}${answer.path}", called)

    /** Whether [answer] says that the site took a change of this thing now; 202 means later, or never. */
    fun tookNow(answer: ObservedMutation): Boolean = answer.status < REFUSED_FROM && answer.status != LATER && isAbout(answer)

    internal companion object {
        private const val LATER = 202

        val SHOWN_WAIT = 5.seconds

        /** From here on an id is one of its own on the whole site, not a number each kind of thing counts by itself. */
        private const val LONG_ID = 20
        private val TAKES_AWAY = setOf("trash", "delete", "remove", "archive")

        /** What may follow the id in the address of a thing's own page; any other word there names a part of it, or something it holds. */
        private val VIEWS = setOf("edit", "show", "view", "details", "detail", "overview")

        /** `co.uk` belongs to nobody. */
        private val SHARED_ENDS = setOf("co", "com", "net", "org", "gov", "edu", "ac")
        private val NUMBERED = Regex("(\\d+)(?:-.*)?")
        private val LONG = Regex("(?=.*\\d)(?:[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}|[0-9a-zA-Z]{$LONG_ID,})")

        /**
         * Whether [write] (`PUT https://site.example/api/dashboard/3`) is about the thing of [address] alone: it goes to the same site, and
         * its address ends in the same number after the same word (or after [called], when it is known what the site's requests call it), or in the same long id; a word for taking it away may follow
         * (`/api/dashboard/3/trash`). `/api/dashboard/3/cards` and `/api/card/3` are not.
         */
        fun isAbout(
            address: String,
            write: String,
            called: String? = null,
        ): Boolean {
            val own = idIn(address) ?: return false
            if (!sameSite(address, write.substringAfter(' '))) return false
            val parts = segments(write.substringAfter(' ')).let { if (it.lastOrNull()?.lowercase() in TAKES_AWAY) it.dropLast(1) else it }
            if (parts.lastOrNull()?.equals(own, ignoreCase = true) != true) return false
            if (own.length >= LONG_ID) return true
            val kindOf = segments(address).let { at -> at.getOrNull(at.indexOfLast { numberOf(it) == own } - 1) } ?: return false
            return parts.size > 1 && singular(parts[parts.lastIndex - 1]) == singular(called ?: kindOf)
        }

        /**
         * Whether [write] changes the thing of [address] alone. Where one address takes all orders, the body has to name it by its long id
         * and nothing else.
         */
        fun changes(
            address: String,
            write: StoppedWrite,
            called: String? = null,
        ): Boolean =
            if (write.byBody) {
                idIn(address)?.takeIf { it.length >= LONG_ID }?.let { write.known && !write.makes && write.ids == setOf(it.lowercase()) } ==
                    true
            } else {
                isAbout(address, write.name, called)
            }

        /** Whether [write] can take away nothing but the thing of [address]: its own address says so, and neither query nor body names another. */
        fun takesAwayAlone(
            address: String,
            write: StoppedWrite,
            called: String? = null,
        ): Boolean =
            write.known && !write.byBody && isAbout(address, write.name, called) &&
                write.ids.all { it.equals(idIn(address), ignoreCase = true) }

        /** The id of the one thing the page [address] is about; null when its last part names none. */
        fun idIn(address: String): String? =
            segments(address)
                .let { if (it.size > 1 && it.last().lowercase() in VIEWS) it.dropLast(1) else it }
                .lastOrNull()
                ?.let(::numberOf)

        /** Every thing [address] names, as `board 3` or by its long id; [within]: only those the page is not about itself. */
        fun thingsIn(
            address: String,
            within: Boolean = false,
        ): Set<String> {
            val parts = segments(address)
            val own = parts.indexOfLast { numberOf(it) != null }.takeIf { within && idIn(address) != null }
            return parts.indices
                .filter { it != own }
                .mapNotNull { at ->
                    val id = numberOf(parts[at]) ?: return@mapNotNull null
                    if (id.length >= LONG_ID) id.lowercase() else "${singular(parts.getOrElse(at - 1) { "" })} $id"
                }.toSet()
        }

        /** What a request that made a thing (`POST /api/card`) calls such things; null when it says none. */
        fun calledIn(path: String): String? =
            segments("site://any$path").lastOrNull()?.takeIf {
                segments("site://any$path").size > 1 &&
                    it.all { sign -> sign.isLetter() || sign in "-_" }
            }

        fun originOf(url: String): String = url.split('/').take(3).joinToString("/")

        private fun numberOf(part: String): String? = NUMBERED.matchEntire(part)?.groupValues?.get(1) ?: part.takeIf(LONG::matches)

        /** `https://api.site.example` serves `https://app.site.example`. */
        private fun sameSite(
            one: String,
            other: String,
        ): Boolean {
            fun hostOf(url: String) = originOf(url).substringAfter("://").substringBefore(':').lowercase()
            val (a, b) = hostOf(one) to hostOf(other)

            fun parentOf(host: String) =
                host.substringAfter('.', "").takeIf { it.any(Char::isLetter) && '.' in it && it.substringBefore('.') !in SHARED_ENDS }
            return a == b || parentOf(a) == b || parentOf(b) == a || (parentOf(a) != null && parentOf(a) == parentOf(b))
        }

        private fun segments(address: String): List<String> =
            address
                .substringAfter("://")
                .substringAfter('/', "")
                .substringBefore('#')
                .substringBefore('?')
                .split('/')
                .filter { it.isNotEmpty() }

        private fun singular(word: String): String =
            word.lowercase().let { if (it.endsWith("ies")) it.dropLast(3) + "y" else it.removeSuffix("s") }
    }
}

/** Whether the page shows [code] within [wait], as a text or as what a field holds: many pages keep a name in a field. */
internal suspend fun BrowserSession.showsWithin(
    code: String,
    wait: Duration = OwnWork.SHOWN_WAIT,
): Boolean {
    val until = TimeSource.Monotonic.markNow() + wait
    while (true) {
        if (snapshot().elements.any { it.value.orEmpty().contains(code, ignoreCase = true) }) return true
        if (waitForText(code, LOOK).found) return true
        if (until.hasPassedNow()) return false
    }
}

private val LOOK = 500.milliseconds
