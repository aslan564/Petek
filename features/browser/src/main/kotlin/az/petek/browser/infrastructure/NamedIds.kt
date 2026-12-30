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
    private val LONG = Regex("(?<![0-9a-fA-F-])[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}(?![0-9a-fA-F-])")

    /** `"id": 3`, `"ids": [4, 5]`, `ids=4,5`, `id%5B%5D=4`. */
    private val GIVEN =
        Regex(
            "(?<![\\p{L}\\p{N}_])ids?(?:%5B%5D|\\[\\])?\\\\?[\"']?\\s{0,5}[:=]\\s{0,5}([\\[\\d,\\s\"'\\\\]{1,2000})",
            RegexOption.IGNORE_CASE,
        )
    private val NUMBER = Regex("\\d+")

    fun of(text: String): Set<String> {
        val read = text.take(MOST)
        return LONG.findAll(read).map { it.value.lowercase() }.toSet() +
            GIVEN.findAll(read).flatMap { given -> NUMBER.findAll(given.groupValues[1]).map { it.value } }
    }
}
