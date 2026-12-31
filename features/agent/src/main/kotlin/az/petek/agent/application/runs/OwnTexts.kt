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

/**
 * Tells what a run wrote from what was on the site before: everything Pətək types into a text begins with its name. That name
 * is also a word of its own (a honeycomb), so only a text that goes on as one of Pətək's does is ours.
 */
internal object OwnTexts {
    const val MARK = "Pətək"

    /** The mark where only one word of plain letters is taken (a tag, a branch); the code of a record follows it. */
    const val WORD_MARK = "petek-"

    /** `{pass}` of a run, `<tag>-<n>`, and the end of a trial touch's mark. */
    private const val COUNTED = "\\S+-\\d+"
    private val OURS =
        Regex(
            "$MARK\\s+(?:" +
                // `record_checks` (RecordText), the steps of a draft, the trial touch, `double_click`, `empty_form`, the company.
                "[bcdfghjklmnpqrstvwxz]{8}(?!\\p{L})|(?:yoxlaması|təkrar)\\s+(?:\\S+\\s+)?$COUNTED|sınaq\\s+$COUNTED|" +
                "iki klik\\s+\\S|&\\s+$COUNTED|Test MMC)|(?<!\\p{L})$WORD_MARK[bcdfghjklmnpqrstvwxz]{8}(?!\\p{L})",
        )

    /** Whether [field] belongs to a thing this run, or an earlier one, made: its row or form shows the mark or the tester. */
    fun isOwn(
        field: FormField,
        identity: Identity,
    ): Boolean =
        OURS.containsMatchIn(field.value) || OURS.containsMatchIn(field.beside) ||
            // The owner's own account is on many a page of theirs; a tester's address is on nothing but what the tester made.
            (!identity.ownAccount && field.beside.contains(identity.email, ignoreCase = true))
}
