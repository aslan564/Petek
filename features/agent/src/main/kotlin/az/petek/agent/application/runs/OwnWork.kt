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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * A thing the run built for itself through the site's own buttons (a dashboard, a saved question, a view, a record) and
 * found again: the one way for a check to ask for something it may change. [address] opens it, [name] is what it is
 * called now and holds a code nothing else on the site has, and [open] opens it anew and says whether it is there.
 * Made by [OwnWorkMaker] only.
 */
internal class OwnWork(
    private val trace: RunTrace,
    name: RecordText,
    /** What was made, by what was pressed to make it: "Dashboard", "Company". */
    val kind: String,
    /** The full address of its own page; a page that shows other things as well is never taken for it. */
    val address: String,
    /** The form for a new one held its button back while it had no name. */
    val needsName: Boolean,
) {
    private val session get() = trace.runtime.session

    var name: RecordText = name
        private set

    /** The part of [address] that is this thing's alone, as a request that changes it names it; null when there is none. */
    val id: String? = idIn(address)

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
            shows(code, wait)
        } catch (_: ClosedPageException) {
            false
        }

    suspend fun shows(
        code: String = name.code,
        wait: Duration = SHOWN_WAIT,
    ): Boolean = session.showsWithin(code, wait)

    /** Whether [write] changes this thing alone; ask it before anything is pressed that deletes. */
    fun isAbout(write: String): Boolean = isAbout(address, write)

    internal companion object {
        val SHOWN_WAIT = 5.seconds

        /** From here on an id is one of its own on the whole site, not a number each kind of thing counts by itself. */
        private const val LONG_ID = 20
        private val TAKES_AWAY = setOf("trash", "delete", "remove", "archive")
        private val NUMBERED = Regex("(\\d+)(?:-.*)?")
        private val LONG = Regex("(?=.*\\d)[\\p{Alnum}-]{$LONG_ID,}")

        /**
         * Whether [write] (`PUT https://site.example/api/dashboard/3`) is about the thing of [address] alone: its address ends in the same
         * number after the same word, or in the same long id; a word for taking it away may follow (`/api/dashboard/3/trash`).
         * `/api/dashboard/3/cards` and `/api/card/3` are not.
         */
        fun isAbout(
            address: String,
            write: String,
        ): Boolean {
            val own = idIn(address) ?: return false
            val parts = segments(write.substringAfter(' ')).let { if (it.lastOrNull()?.lowercase() in TAKES_AWAY) it.dropLast(1) else it }
            if (parts.lastOrNull()?.equals(own, ignoreCase = true) != true) return false
            if (own.length >= LONG_ID) return true
            val kindOf = segments(address).let { at -> at.getOrNull(at.indexOfLast { numberOf(it) == own } - 1) } ?: return false
            return parts.size > 1 && sameWord(parts[parts.lastIndex - 1], kindOf)
        }

        /** Whether [address] has a part that names one thing. */
        fun idIn(address: String): String? = segments(address).asReversed().firstNotNullOfOrNull(::numberOf)

        private fun numberOf(part: String): String? =
            NUMBERED.matchEntire(part)?.groupValues?.get(1) ?: part.takeIf { LONG.matches(it) && UUID.matches(it) }

        private val UUID = Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}|[0-9a-zA-Z]{$LONG_ID,}")

        private fun segments(address: String): List<String> =
            address
                .substringAfter("://")
                .substringAfter('/', "")
                .substringBefore('#')
                .substringBefore('?')
                .split('/')
                .filter { it.isNotEmpty() }

        private fun sameWord(
            one: String,
            other: String,
        ): Boolean = one.lowercase().removeSuffix("s") == other.lowercase().removeSuffix("s")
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
