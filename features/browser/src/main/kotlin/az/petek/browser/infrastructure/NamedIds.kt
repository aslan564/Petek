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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLDecoder

/** The things a request may name in its query or its body, so that nobody has to be told the rest of it. */
internal object NamedIds {
    /** Beyond that a body is a file rather than an order. */
    private const val MOST = 65_536
    private const val LONGEST = 64
    private const val LONG_ID = 20
    private val LONG = Regex("(?<![0-9a-fA-F-])[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}(?![0-9a-fA-F-])")

    /** `id`, `boardIds`, `project_id`, `ids[]`; "paid" and "width" end in no id. */
    private val ID_KEY = Regex("(?:.*[^\\p{L}\\p{N}])?(?i:ids?)[^\\p{L}\\p{N}]*|.*\\p{Ll}I[dD][sS]?[^\\p{L}\\p{N}]*")

    /** `record`, `rowKey`: what stands there names a record, by a figure or not. */
    private val RECORD_KEY =
        Regex(
            "(?i)(?:.*[^\\p{L}\\p{N}])?(?:record|row|item|entity|object|member|user|person|slug|key)(?:_?(?:key|slug|name))?[^\\p{L}\\p{N}]*",
        )

    /** `updateCard(id: 77)`; `$id: ID!` only says what kind of value comes. */
    private val INLINE = Regex("(?<![\\w$])\\w{0,40}?(?i:ids?)\\s{0,3}:\\s{0,3}\\[?\"?([\\w-]{1,64})")
    private val WORD = Regex("[\\p{L}\\p{N}_:=.@+-]+")
    private val PATH = Regex("(?:/[\\p{L}\\p{N}_~.@-]*){2,}")
    private val DAY = Regex("\\d{4}-\\d{2}-\\d{2}(?:T.*)?")
    private val NOTHING = setOf("", "0", "null", "true", "false", "undefined")

    /** What [text], a JSON body or a form, may name; null when it is neither, or too long to be read. */
    fun of(text: String): Set<String>? {
        if (text.isBlank()) return emptySet()
        if (text.length > MOST) return null
        // A body nested without end runs out of stack, which is no body to trust either.
        return runCatching {
            buildSet {
                read(text, this)
                LONG.findAll(text).forEach { add(it.value.lowercase()) }
            }
        }.getOrNull()
    }

    private fun read(
        text: String,
        into: MutableSet<String>,
    ) {
        if (text.trimStart().firstOrNull() in setOf('{', '[')) return collect("", Json.parseToJsonElement(text), into)
        for (pair in text.split('&')) {
            require('=' in pair && pair.none { it == '\n' || it == '"' }) { "no form" }
            val key = URLDecoder.decode(pair.substringBefore('='), Charsets.UTF_8)
            take(key, URLDecoder.decode(pair.substringAfter('='), Charsets.UTF_8), into)
            KEY_PARTS.split(key).forEach { take("", it, into) }
        }
    }

    private fun collect(
        key: String,
        element: JsonElement,
        into: MutableSet<String>,
    ) {
        when (element) {
            is JsonObject -> {
                element.forEach { (name, value) ->
                    // `{"77": {"title": …}}`; "address1" is only a name.
                    if (name.all(Char::isDigit) || name.length >= LONG_ID) take("", name, into)
                    collect(name, value, into)
                }
            }

            is JsonArray -> {
                element.forEach { collect(key, it, into) }
            }

            is JsonPrimitive -> {
                take(key, element.content, into)
            }
        }
    }

    private fun take(
        key: String,
        value: String,
        into: MutableSet<String>,
    ) {
        val said = value.trim()
        when {
            said in NOTHING || DAY.matches(said) -> Unit

            said.first() in setOf('{', '[') -> within(key, said, into)

            '(' in said && '{' in said -> INLINE.findAll(said).forEach { into += it.groupValues[1].lowercase() }

            // `{"op": "replace", "path": "/rows/77/title"}`
            PATH.matches(said) -> said.split('/').forEach { take("", it, into) }

            ID_KEY.matches(key) -> said.split(',').forEach { into += it.trim().lowercase() }

            RECORD_KEY.matches(key) && WORD.matches(said) -> into += said.lowercase()

            said.length <= LONGEST && said.any(Char::isDigit) && WORD.matches(said) -> into += said.lowercase()
        }
    }

    /** JSON written into a value, or a GraphQL query, which begins with a brace as well. */
    private fun within(
        key: String,
        said: String,
        into: MutableSet<String>,
    ) {
        val inner = runCatching { Json.parseToJsonElement(said) }.getOrNull()
        if (inner != null) return collect(key, inner, into)
        require('(' in said) { "neither JSON nor a query" }
        INLINE.findAll(said).forEach { into += it.groupValues[1].lowercase() }
    }

    private val KEY_PARTS = Regex("[\\[\\].]+")
}
