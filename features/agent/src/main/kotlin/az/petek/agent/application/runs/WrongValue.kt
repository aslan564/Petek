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

import az.petek.agent.domain.FailureReason
import az.petek.browser.domain.FormField

/** What no site should take in [field]; [said] is what it is, in the words of the outcome. */
internal data class WrongValue(
    val field: FormField,
    val value: String,
    val said: String,
    val reason: FailureReason,
) {
    companion object {
        private const val SPACES = "   "
        private const val LETTERS = "abcdefg"
        private const val HALF = "1.5"
        private const val CUT_ADDRESS = "petek@"

        /**
         * The wrong values to try in [fields] one after the other, beside an empty field, a text that is no address at all
         * and a number below zero, which `empty_form` tries first. Only values that are wrong on any site: a telephone number
         * or a post code of letters alone, a part of a thing or of a year, a required text of spaces, an address cut off
         * at its `@`. What a field takes is told by the words on it: its example alone forbids nothing.
         */
        fun of(fields: List<FormField>): List<WrongValue> {
            val asked = fields.filter { !it.optional }
            val typed = asked.filter { it.type == "text" || it.type == "tel" || it.type == "email" }

            fun first(kind: String) = typed.firstOrNull { FormValues.saidKindOf(it) == kind }
            return listOfNotNull(
                first("email")?.let { WrongValue(it, CUT_ADDRESS, "an address cut off at its '@'", FailureReason.WRONG_EMAIL_ACCEPTED) },
                asked
                    .firstOrNull { it.required && it.type == "text" && FormValues.kindOf(it) == "text" }
                    ?.let { WrongValue(it, SPACES, "nothing but spaces", FailureReason.EMPTY_FORM_ACCEPTED) },
                first("tel")?.let { WrongValue(it, LETTERS, "letters for a telephone number", FailureReason.WRONG_NUMBER_ACCEPTED) },
                first("post code")?.let { WrongValue(it, LETTERS, "letters for a post code", FailureReason.WRONG_NUMBER_ACCEPTED) },
                FormValues.whole(asked)?.let { WrongValue(it, HALF, "a half", FailureReason.WRONG_NUMBER_ACCEPTED) },
            )
        }
    }
}
