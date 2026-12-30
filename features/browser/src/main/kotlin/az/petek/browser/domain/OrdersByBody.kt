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
    /** `mutation { createComment(…) }`; `createdAt` is a field. */
    private val MAKES = Regex("\\b(?i:create|add|send|invite|comment|notify|share|post|publish)[A-Z_]?\\w{0,80}\\s{0,5}\\(")

    private val NAMED = Regex("\"operationName\"\\s{0,5}:\\s{0,5}\"(\\w{1,100})\"")
    private val ORDERS = Regex("\\b(?:mutation|subscription)\\s{1,5}(\\w{1,100})")

    /** What [body] calls its order; empty when it does not say. */
    fun nameOf(body: String): String = (NAMED.find(body) ?: ORDERS.find(body))?.groupValues?.get(1).orEmpty()

    /** Whether [body] makes, adds or sends something. */
    fun makes(body: String): Boolean = MAKES.containsMatchIn(body)
}
