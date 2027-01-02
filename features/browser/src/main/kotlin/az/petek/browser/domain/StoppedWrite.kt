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

/**
 * A request that [BrowserSession.holdWrites] stopped, or is asked about ([BrowserSession.letThrough]): [name]
 * (`POST https://site.example/save`), and the things its query and its body may name. Nothing else of the body is told.
 */
data class StoppedWrite(
    val name: String,
    /**
     * Whatever may be the id of a thing: what is given under a name that ends in `id` or `ids`, every whole number but 0, every long id,
     * and every single word with a figure in it. What was typed into a field may be among them.
     */
    val ids: Set<String> = emptySet(),
    /** Query and body were understood to their end; else they may name more than [ids]. */
    val known: Boolean,
    /** One address takes all orders there (GraphQL): what is changed is said in the body alone. */
    val byBody: Boolean = false,
    /** What such a body calls its order (`UpdateBoard`); empty when it does not say. */
    val order: String = "",
    /** Such a body makes, adds or sends something, whatever it names besides ([OrdersByBody.makes]). */
    val makes: Boolean = false,
    /** Which of the words given to [BrowserSession.letThrough] its query or body holds. */
    val says: Set<String> = emptySet(),
) {
    /** The same for every request that orders the same, whatever about: a page counts its visits by one like that. */
    val kind: String get() = "$name $order".trim()

    /** What would go through a WebSocket is seen by nobody. */
    val isSocket: Boolean get() = name.startsWith(SOCKET)

    companion object {
        const val SOCKET = "WEBSOCKET "
    }
}
