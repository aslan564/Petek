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

/** The things a request names in its query or its body, so that nobody has to be told the rest of it. */
internal object NamedIds {
    /** Beyond that a body is a file rather than an order. */
    private const val MOST = 65_536
    private const val MOST_LISTED = 2_000
    private val LONG = Regex("(?<![0-9a-fA-F-])[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}(?![0-9a-fA-F-])")

    /** `"id": 3`, `"boardIds": [4, 5]`, `project_id=4`, `ids%5B%5D=4`; "paid" and "width" end in no id. */
    private val GIVEN =
        Regex(
            "(?<![\\p{L}\\p{N}_])(?:(?i:ids?)|[\\p{L}\\p{N}_]{1,40}?(?:_(?i:ids?)|I[dD][sS]?))" +
                "(?:%5B%5D|\\[])?\\\\?[\"']?\\s{0,5}[:=]\\s{0,5}" +
                "(\\[[^\\]]{0,$MOST_LISTED}(?:]|$)|\\\\?[\"'][^\"']{0,100}|[\\w,-]{1,$MOST_LISTED})",
        )
    private val VALUE = Regex("[\\p{L}\\p{N}_=-]+")
    private val NOTHING = setOf("null", "true", "false", "undefined")

    /** Whether [text] is short enough to be read to its end. */
    fun readsWhole(text: String): Boolean = text.length <= MOST

    fun of(text: String): Set<String> {
        val read = text.take(MOST)
        return LONG.findAll(read).map { it.value.lowercase() }.toSet() +
            GIVEN.findAll(read).flatMap { given ->
                VALUE.findAll(given.groupValues[1]).map { it.value.lowercase() }.filter { it !in NOTHING }
            }
    }
}
