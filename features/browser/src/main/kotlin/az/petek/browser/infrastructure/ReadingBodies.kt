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

import az.petek.browser.domain.UnsafeLinks
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLDecoder

/**
 * Whether a body asks an address for the same thing as one the page sent there by being opened. One address may read and
 * write (`/rpc`), so two bodies are alike only when they differ in nothing but the page, the order, the search or the filter.
 */
internal object ReadingBodies {
    private val READING =
        setOf("page", "pageindex", "pagenumber", "pagesize", "perpage", "limit", "offset", "skip", "take", "cursor", "after", "before") +
            setOf("start", "length", "draw", "size", "from", "to", "sort", "sorting", "sortby", "sortdir", "sortfield", "sortorder") +
            setOf("order", "orderby", "dir", "direction", "asc", "desc", "filter", "filters", "where", "facets") +
            setOf("q", "query", "search", "term", "keyword", "keywords", "status", "state", "category", "categories") +
            setOf("token", "csrf", "csrftoken", "csrfmiddlewaretoken", "authenticitytoken")

    /** Those that only a question has: `{"status":"online"}` tells something. */
    private val ASKING =
        setOf("page", "pageindex", "pagenumber", "pagesize", "perpage", "limit", "offset", "cursor", "sort", "sorting", "sortby") +
            setOf("sortdir", "sortfield", "sortorder", "orderby", "filter", "filters", "q", "query", "search", "keyword", "keywords")
    private val FILTERS = setOf("filter", "filters", "where")

    /** What stands under a sorting: which column, and which way round. */
    private val SORTINGS = setOf("sort", "sorting", "orderby")
    private val COLUMNS = setOf("id", "field", "column", "name", "by", "key")
    private val WAYS = setOf("asc", "desc", "ascending", "descending", "-1")
    private val TURNED = setOf("asc", "desc", "ascending", "descending", "reverse")
    private val BOOLEANS = setOf("true", "false")
    private val SOUGHT = setOf("value", "regex", "text")

    /** These are numbers in a question; `{"page":"/prices"}` tells what was looked at. */
    private val COUNTED = setOf("page", "pageindex", "pagenumber", "pagesize", "perpage", "limit", "offset")
    private val NUMBER = Regex("\"?\\d+\"?")
    private val KEYS = Regex("[.\\[\\]]+")
    private val FORM = Regex("[^=&\\s{\"]+=[^&\\s]*(?:&[^=&\\s]+=[^&\\s]*)*")

    /** Whether [body] is nothing but a question by itself, whatever was asked before: a page of a list, a search, a filter. */
    fun asks(body: String): Boolean {
        val said = leavesOf(body) ?: return false
        // Many things in a row and no way round: their new order, not a sorting.
        val sorted = said.filterKeys { it.isIn(SORTINGS) }
        if (sorted.size > 1 && sorted.none { (key, value) -> isWay(key, value) }) return false
        return said.all { (key, value) -> key.isAsked(value) } && said.keys.any { it.isIn(ASKING) } &&
            said.none { (key, value) ->
                UnsafeLinks.looksUnsafe(value) ||
                    (named(key.split(KEYS).last()) in COUNTED && !NUMBER.matches(value))
            }
    }

    /**
     * The word itself has to be one of a question. What stands under it is so for a filter whatever it is, for a sorting when it
     * names a column or a way, for a search when it is what is looked for: `order` may be goods, `{"sort":[{"id":5,"position":1}]}` moves one.
     */
    private fun String.isAsked(value: String): Boolean {
        val parts = split(KEYS).filter { it.isNotEmpty() }
        val last = parts.lastOrNull { part -> part.any { !it.isDigit() } } ?: return false
        val above = parts.map(::named)
        return when {
            named(last) in READING -> true
            above.any { it in FILTERS } -> true
            above.any { it in SORTINGS } -> isWay(this, value) || (named(last) in COLUMNS && !NUMBER.matches(value))
            else -> "search" in above && named(last) in SOUGHT
        }
    }

    fun alike(
        opening: String,
        body: String,
    ): Boolean {
        if (opening == body) return true
        val before = leavesOf(opening) ?: return false
        val now = leavesOf(body) ?: return false
        return (before.keys + now.keys).all { key ->
            before[key] == now[key] || (key.isIn(READING) && !UnsafeLinks.looksUnsafe(now[key].orEmpty()))
        }
    }

    private fun String.isIn(words: Set<String>) = split(KEYS).any { part -> named(part) in words }

    /** Which way round: `"desc"`, or `"desc":true`. */
    private fun isWay(
        key: String,
        value: String,
    ): Boolean = value.trim('"').lowercase() in WAYS || (value in BOOLEANS && named(key.split(KEYS).last()) in TURNED)

    private fun named(part: String) = part.lowercase().filter { it != '_' && it != '-' }

    /** Every value of [body] by where it stands (`filter.status`); null when it is neither JSON nor a form. */
    private fun leavesOf(body: String): Map<String, String>? =
        runCatching {
            if (FORM.matches(body)) {
                body.split('&').withIndex().associate { (at, pair) ->
                    val key = decoded(pair.substringBefore('='))
                    // A key that is sent twice is two values.
                    (if (body.split('&').count { decoded(it.substringBefore('=')) == key } > 1) "$key.$at" else key) to
                        decoded(pair.substringAfter('='))
                }
            } else {
                buildMap { collect("", Json.parseToJsonElement(body), this) }.takeIf { it.isNotEmpty() }
            }
        }.getOrNull()

    private fun decoded(text: String) = URLDecoder.decode(text, Charsets.UTF_8)

    private fun collect(
        at: String,
        element: JsonElement,
        into: MutableMap<String, String>,
    ) {
        when (element) {
            is JsonObject -> element.forEach { (key, value) -> collect("$at.$key", value, into) }
            is JsonArray -> element.forEachIndexed { index, value -> collect("$at.$index", value, into) }
            is JsonPrimitive -> into[at] = element.toString()
        }
    }
}
