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

import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/**
 * What `list_checks` tries once it changed a list: taken back in the ways a visitor has (Back, an emptied search, a reload) the
 * list shows what it showed before. Nothing is compared before the page stands still, and what differs is looked at once more a
 * while later: a page that draws slowly differs for a moment only.
 */
internal class ListReturnTrials(
    private val driver: ListDriver,
    private val base: ListView,
    private val journal: ListJournal,
) {
    /** A change of the list: its words, and how it is made from the list as it opens; null when it cannot be made now. */
    class Change(
        val said: String,
        val make: suspend (ListView) -> ListView?,
    )

    /** [changes] are the choices the list offers; the search and the next page are added here. */
    fun all(
        checks: Set<String>,
        changes: List<Change>,
    ): List<ListTrial> {
        if (ListChecksRunFunction.STATE !in checks || base.facts.partial) return emptyList()
        val word = if (base.facts.search == null) null else words().firstOrNull()
        return buildList {
            if (word != null) add(ListTrial("the list after its search is emptied") { emptied(word) })
            val search = word?.let { Change("a search") { start -> driver.search(it, start) } }
            val next =
                Change("page 2") { start ->
                    start.facts.paging.next
                        ?.let { driver.press(it, start) }
                }
            for (change in changes.take(MAX_CHOICES) + listOfNotNull(search, next.takeIf { base.facts.paging.next != null })) {
                add(ListTrial("going back from ${change.said}") { goneBack(change) })
            }
        }
    }

    private suspend fun goneBack(change: Change): List<ListFinding> {
        val start = driver.start()
        val view = change.make(start)?.takeIf { !it.facts.lost && isHere(it) } ?: return emptyList()
        // Without an address of its own the change is no step to go back from.
        if (view.address == start.address || view.ids == start.ids) return emptyList()
        val back = back()?.takeIf { it.address == start.address } ?: return emptyList()
        journal.judged += "going back from ${change.said}"
        if (back.ids == start.ids) return emptyList()
        val still = later()?.takeIf { it.address == start.address } ?: return emptyList()
        if (still.ids == start.ids) return emptyList()
        // The same address opened anew has to show the first list still, else the list itself changed.
        if (driver.reload()?.ids != start.ids) return emptyList()
        val shows =
            when {
                still.ids == view.ids -> "still shows the rows of ${change.said}"
                still.ids.isEmpty() -> "shows no rows"
                else -> "shows other rows than before"
            }
        return listOf(
            ListFinding(
                "going back from ${change.said}",
                "going back from ${change.said} leads to the first address again, but $shows until the page is reloaded",
                ruled = false,
            ),
        )
    }

    /** A change that only rewrites the address is no step of its own: Back leaves the list then, or finds no page at all. */
    private suspend fun back(): ListView? =
        try {
            driver.back()
        } catch (_: RunFailure) {
            null
        }

    private suspend fun emptied(word: String): List<ListFinding> {
        val start = driver.start()
        val found = driver.search(word, start)?.takeIf { isHere(it) && it.ids != start.ids } ?: return emptyList()
        if (found.facts.search == null) return emptyList()
        val again = driver.search("", found)?.takeIf(::isHere) ?: return emptyList()
        // Some searches want a word, or a few letters of one: nothing was asked then.
        if (again.ids == found.ids) return emptyList()
        journal.judged += "emptying the search"
        if (gone(start, again) == null) return emptyList()
        val gone = later()?.takeIf(::isHere)?.let { gone(start, it) } ?: return emptyList()
        return listOf(
            ListFinding(
                "emptied search",
                "after the search is emptied $gone of the ${start.ids.size} rows it began with are missing",
                ruled = false,
            ),
        )
    }

    /**
     * How many rows of [start] are not in [again], where that is known: an emptied search may show more than the list began with,
     * in another order, and the missing rows stand on its next page then.
     */
    private fun gone(
        start: ListView,
        again: ListView,
    ): Int? {
        val fewer =
            start.stated?.total?.let { before -> again.stated?.total?.let { it < before } }
                ?: (again.isWhole(driver.most) || again.facts.saysNone)
        return start.ids.count { it !in again.ids }.takeIf { fewer && it > 0 }
    }

    /** The list a while later, once it stands still again. */
    private suspend fun later(): ListView? {
        delay(LATER)
        return driver.settled(null)
    }

    private fun words(): List<String> = base.rows.mapNotNull { ListWords.of(it, null) }.distinct()

    private fun isHere(view: ListView) =
        ShownList.pathOf(view.address) == ShownList.pathOf(base.address) && NewAddress.sameSite(view.address, base.address)

    private companion object {
        val LATER = 3.seconds
        const val MAX_CHOICES = 2
    }
}
