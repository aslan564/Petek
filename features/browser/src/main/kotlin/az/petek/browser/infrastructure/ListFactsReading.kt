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

package az.petek.browser.infrastructure

import az.petek.browser.domain.ListCell
import az.petek.browser.domain.ListColumn
import az.petek.browser.domain.ListControl
import az.petek.browser.domain.ListFacts
import az.petek.browser.domain.ListLink
import az.petek.browser.domain.ListOption
import az.petek.browser.domain.ListPaging
import az.petek.browser.domain.ListRow
import az.petek.browser.domain.ListSearch
import az.petek.browser.domain.ListWay

/** Reads what `list-facts.js` returned into [ListFacts]; texts pass through [redact], anything malformed is left out. */
internal class ListFactsReading(
    private val redact: (String) -> String,
) {
    fun of(raw: Map<*, *>): ListFacts =
        ListFacts(
            mark = raw["mark"] as? String ?: "",
            rows = raw.maps("rows").map(::row),
            columns =
                raw.maps("columns").map {
                    ListColumn(it.text("text"), it["press"] as? String, it.text("sorted"), it.text("look"), it["wide"] == true)
                },
            controls = raw.maps("controls").mapNotNull(::control),
            ways = raw.maps("ways").map(::way),
            chips = raw.maps("chips").map(::way),
            search =
                (raw["search"] as? Map<*, *>)?.let {
                    ListSearch(it.text("selector"), it.text("says"), it["submit"] as? String, opensThisPage = it["own"] == true)
                },
            lines = raw.texts("lines"),
            paging =
                ListPaging(
                    raw["next"] as? String,
                    raw["previous"] as? String,
                    raw["last"] as? String,
                    (raw["lastPage"] as? Number)?.toInt() ?: 0,
                    (raw["page"] as? Number)?.toInt() ?: 0,
                ),
            lost = raw["lost"] == true,
            saysNone = raw["says"] == true,
            grouped = raw["grouped"] == true,
            partial = raw["partial"] == true,
            busy = raw["busy"] == true,
            language = raw.text("language"),
        )

    private fun way(raw: Map<*, *>) = ListWay(raw.text("label"), raw["address"] as? String ?: "", raw.text("group"))

    private fun row(raw: Map<*, *>) =
        ListRow(
            key = raw.text("key"),
            text = raw.text("text"),
            title = raw.text("title"),
            cells = raw.maps("cells").map { ListCell(it.text("text"), it.text("exact")) },
            leaves = raw.texts("leaves"),
            times = raw.texts("times"),
            timeWords = raw.texts("timeWords"),
            links =
                raw.maps("links").mapNotNull {
                    ListLink(it["selector"] as? String ?: return@mapNotNull null, it.text("text"), it["address"] as? String ?: "")
                },
            pinned = raw["pinned"] == true,
            nested = raw["nested"] == true,
        )

    private fun control(raw: Map<*, *>): ListControl? {
        val type = ListControl.Type.entries.firstOrNull { it.name.equals(raw["type"] as? String, ignoreCase = true) } ?: return null
        return ListControl(
            type = type,
            group = raw["group"] as? String ?: "",
            name = raw.text("name"),
            label = raw.text("label"),
            selector = raw["selector"] as? String ?: return null,
            chosen = raw["chosen"] == true,
            options = raw.maps("options").map { ListOption(it["value"] as? String ?: "", it.text("label")) },
            value = raw["value"] as? String ?: "",
            submit = raw["submit"] as? String,
            nested = raw["nested"] == true,
        )
    }

    private fun Map<*, *>.text(key: String): String = redact(this[key] as? String ?: "")

    private fun Map<*, *>.texts(key: String): List<String> = (this[key] as? List<*>).orEmpty().filterIsInstance<String>().map(redact)

    private fun Map<*, *>.maps(key: String): List<Map<*, *>> = (this[key] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
}
