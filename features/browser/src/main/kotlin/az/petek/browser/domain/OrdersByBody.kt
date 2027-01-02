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

package az.petek.browser.domain

/** What an order says where one address takes them all (GraphQL). */
object OrdersByBody {
    private const val VERBS = "create|insert|add|send|invite|comment|notify|share|post|publish"

    /** `createComment(…)`, `cardAddMember(…)`; `createdAt(…)`, `comments(…)` and `addresses(…)` only ask for what is there. */
    private val MAKES =
        Regex(
            "\\b(?:(?:create(?!d|s)|insert(?!ed|s)|add(?!ress|ed|ing|itional)|invite(?!d|s|e)|send(?!er|s)|" +
                "comment(?!s|ed|er)|share(?!d|s)|notify)" +
                "[a-z]{0,80}|\\w{1,80}_(?i:$VERBS)|(?i:$VERBS)|" +
                "\\w{1,80}(?:Create|Insert|Add|Send|Invite|Comment|Notify|Share|Post|Publish))(?:[A-Z_]\\w{0,80})?\\s{0,5}\\(",
        )
    private val GRAPHQL = Regex("/[^/]*(?:graphql|gql)[^/]*(?:/|$)", RegexOption.IGNORE_CASE)
    private val CALLS = Regex("/(?:rpc|trpc)(?:/|$)", RegexOption.IGNORE_CASE)

    private val NAMED = Regex("\"operationName\"\\s{0,5}:\\s{0,5}\"(\\w{1,100})\"")
    private val ORDERS = Regex("\\b(?:mutation|subscription)\\s{1,5}(\\w{1,100})")

    /** Whether [address], without its query, is one GraphQL is spoken at. */
    fun isGraphQl(address: String): Boolean = GRAPHQL.containsMatchIn(address)

    /** Whether [address], without its query, takes all orders, whatever they are. */
    fun takesAll(address: String): Boolean = isGraphQl(address) || CALLS.containsMatchIn(address)

    /** What [body] calls its order; empty when it does not say. */
    fun nameOf(body: String): String = (NAMED.find(body) ?: ORDERS.find(readable(body)))?.groupValues?.get(1).orEmpty()

    /**
     * [body] with its signs as they are meant: JSON writes a new line as `\n`, whose letter would stand before the word that follows it,
     * and a form writes a bracket as `%28`.
     */
    fun readable(body: String): String =
        ESCAPED.replace(body) { found ->
            val code = found.groupValues[1] + found.groupValues[2]
            if (code.isEmpty()) " " else code.toInt(HEXADECIMAL).toChar().toString()
        }

    private val ESCAPED = Regex("\\\\(?:u([0-9a-fA-F]{4})|[bfnrt])|%([0-9a-fA-F]{2})|\\+")
    private const val HEXADECIMAL = 16

    /** Whether [body] makes, adds or sends something. */
    fun makes(body: String): Boolean = MAKES.containsMatchIn(readable(body))
}
