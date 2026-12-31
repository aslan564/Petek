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

import az.petek.browser.domain.ListWay
import kotlinx.coroutines.delay
import java.net.URI
import kotlin.time.Duration.Companion.milliseconds

/** How the pages that show a record of `record_checks` bear it: their layout on several screens, and a list's own order. */
internal class RecordPlaces(
    private val trace: RunTrace,
    private val pages: RecordPages,
) {
    private val session get() = trace.runtime.session

    /** The widths before the first record that was measured. */
    private var atFirst: Map<Int, Int>? = null

    /** How much wider than each screen the list is; [record] null: the list as it was before there was one. */
    suspend fun widths(record: MadeRecord?): Map<Int, Int> = measured(record).also { if (atFirst == null) atFirst = it }

    private suspend fun measured(record: MadeRecord?): Map<Int, Int> {
        if (!(record?.let { pages.openList(it) } ?: pages.openFirstList())) return emptyMap()
        return SCREENS.mapNotNull { (width, height) -> session.horizontalOverflow(width, height)?.let { width to it } }.toMap()
    }

    /**
     * On which screens [name] of [record] makes the list wider than the screen, which it was not [before]. A list that an
     * earlier name of this check widened already is told again only where this one widens it further.
     */
    suspend fun widened(
        record: MadeRecord,
        before: Map<Int, Int>,
        name: String,
    ): List<String> {
        if (before.isEmpty() || record.listed == null) return emptyList()
        return widths(record)
            .filter { (width, over) ->
                val was = before[width] ?: return@filter false
                val ours = (atFirst?.get(width) ?: was) <= TOLERANCE
                over > TOLERANCE && ours && (was <= TOLERANCE || over > was + TOLERANCE)
            }.map { (width, over) -> "$name makes the list $over px wider than a ${width}px screen" }
    }

    /** What the name of [record] breaks in the list and on its own page, each seen twice; [before] as [widths] told it. */
    suspend fun broken(
        record: MadeRecord,
        before: Map<Int, Int>,
    ): List<String> {
        val found = widened(record, before, "a name of one long word").toMutableList()
        val places =
            listOf<Pair<String, suspend () -> Boolean>>(
                "the list" to { pages.openList(record) },
                "its own page" to { pages.openOwn(record) },
            )
        for ((where, open) in places) {
            for ((width, height) in SCREENS) {
                val before = session.resizeViewport(width, height)
                try {
                    if (!open() || !pages.shows(record.name.code)) continue
                    val first = harmed(record.name.code)
                    if (first.isEmpty()) continue
                    delay(STAYS)
                    harmed(record.name.code).firstOrNull { it in first }?.let { found += "in $where $it on a ${width}px screen" }
                } finally {
                    before?.let { session.resizeViewport(it.width, it.height) }
                }
            }
        }
        return found
    }

    /** What is wrong on the page open now with the text that holds [code]: another over it, or its end cut off. */
    private suspend fun harmed(code: String): List<String> {
        val facts = session.pageFacts() ?: return emptyList()
        val beside =
            facts.textOverlaps.mapNotNull {
                when {
                    it.name.contains(code, ignoreCase = true) -> it.over
                    it.over.contains(code, ignoreCase = true) -> it.name
                    else -> null
                }
            }
        return beside.map { "a long name and '${it.take(MAX_SHOWN)}' lie over each other" } +
            facts.clippedTexts.filter { it.contains(code, ignoreCase = true) }.map { "a long name is cut off with no way to see the rest" }
    }

    /** Opens the list of [record] by a sorting its own menu offers; null when none stays in the address. */
    suspend fun openSorted(record: MadeRecord): ListWay? {
        // A list drawn by script says how it can be sorted only once it is there.
        if (!pages.openList(record) || record.codes.none { pages.shows(it) }) return null
        val address = session.currentUrl()
        val here = queryOf(address)
        val way =
            session
                .listFacts()
                ?.let { ListActs.without(it, address) }
                ?.ways
                .orEmpty()
                .lastOrNull { way -> sortingOf(way.address)?.let { it !in here } == true } ?: return null
        trace.openUrl(way.address)
        return way.takeUnless { forgot(it) }
    }

    /** Whether the page open now is still the list of [way], but without its sorting. */
    suspend fun forgot(way: ListWay): Boolean {
        delay(STAYS)
        val now = session.currentUrl()
        return ShownList.pathOf(now) == ShownList.pathOf(way.address) && sortingOf(way.address) !in queryOf(now)
    }

    private fun sortingOf(address: String): String? =
        queryOf(address).firstOrNull { SORTING.matches(it.substringBefore('=')) && it.substringAfter('=').any(Char::isLetter) }

    private fun queryOf(address: String): List<String> =
        runCatching { URI(address).rawQuery }
            .getOrNull()
            .orEmpty()
            .split('&')
            .filter { '=' in it }

    private companion object {
        val SCREENS = listOf(390 to 844, 768 to 1024, 1280 to 800)
        const val TOLERANCE = 2
        const val MAX_SHOWN = 60
        val STAYS = 500.milliseconds
        val SORTING = Regex("(?:sort|order|ordering)(?:[_-]?(?:by|key|field|column|type|order))?", RegexOption.IGNORE_CASE)
    }
}
