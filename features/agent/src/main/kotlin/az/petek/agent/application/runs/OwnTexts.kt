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

import az.petek.browser.domain.FormField
import az.petek.identity.domain.Identity

/** Tells what a run wrote from what was on the site before: everything Pətək types into a text begins with its name. */
internal object OwnTexts {
    const val MARK = "Pətək"

    /** The mark where only one word of plain letters is taken (a tag, a branch); the code of a record follows it. */
    const val WORD_MARK = "petek-"
    private val WORD = Regex("\\b${WORD_MARK}[b-df-hj-np-tv-xz]{8}\\b")

    /** Whether [field] belongs to a thing this run, or an earlier one, made: its row or form shows the mark or the tester. */
    fun isOwn(
        field: FormField,
        identity: Identity,
    ): Boolean =
        marked(field.value) || marked(field.beside) ||
            // The owner's own account is on many a page of theirs; a tester's address is on nothing but what the tester made.
            (!identity.ownAccount && field.beside.contains(identity.email, ignoreCase = true))

    private fun marked(text: String): Boolean = MARK in text || WORD.containsMatchIn(text)
}
