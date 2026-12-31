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

import az.petek.browser.domain.OrdersByBody
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What a page sends to a GraphQL service, where questions and changes go the same way, as a POST. Whatever is not surely a
 * question counts as a change.
 */
internal object GraphQlBodies {
    // The repeats give nothing back, so a long text cannot run them out of stack. What a search field sends as its "query" is
    // a word, GraphQL's opens a brace or says what it is.
    private val BODY =
        Regex("\"operationName\"\\s*+:|\"query\"\\s*+:\\s*+\"(?:\\s|\\\\[nrt])*+(?:\\{|(?:query|fragment|mutation|subscription)\\b)")

    // As a change begins: a word of its own, and what is changed after it. A list of subscriptions is none.
    private val CHANGES = Regex("\\b(?:mutation|subscription)\\b[\\s,+]*+[\\w{(@#]")

    /** What a GraphQL client sends beside its question; a saved filter has a name or an owner there. */
    private val KEYS = setOf("query", "variables", "operationName", "extensions")
    private val NAMES_CHANGE = Regex("mutation|subscription", RegexOption.IGNORE_CASE)

    /** Whether [body], sent to [address], speaks GraphQL, or begins a change as GraphQL does. */
    fun speaks(
        address: String,
        body: String,
    ): Boolean = isSurely(address, body) || CHANGES.containsMatchIn(OrdersByBody.readable(body))

    /**
     * Whether [body], sent to [address], is GraphQL by its form. [speaks] also takes a text such as "your subscription starts today"
     * for a change, which is right to hold something back and wrong to let it out.
     */
    fun isSurely(
        address: String,
        body: String,
    ): Boolean = OrdersByBody.isGraphQl(address) || BODY.containsMatchIn(body)

    /** Whether every part of [body] asks a GraphQL service for data and could not change any. */
    fun onlyAsks(body: String): Boolean {
        // Whatever cannot be read, such as a body of a thousand lists in each other, is no question.
        return runCatching {
            val sent = Json.parseToJsonElement(body)
            if (sent is JsonArray) sent.isNotEmpty() && sent.all(::asks) else asks(sent)
        }.getOrDefault(false)
    }

    private fun asks(sent: JsonElement): Boolean {
        val query = (sent as? JsonObject)?.get("query") as? JsonPrimitive ?: return false
        val beside = sent.filterKeys { it !in KEYS }
        // A question may be stored together with a change, for later.
        if (NAMES_CHANGE.containsMatchIn(OrdersByBody.readable(JsonObject(beside).toString()))) return false
        return query.isString && GraphQlDocument(query.content).onlyAsks(named = beside.isNotEmpty())
    }
}
