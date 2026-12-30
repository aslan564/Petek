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

/** What the example a field shows while it is empty (its placeholder) says about the value it takes. */
object FieldExample {
    private const val DIGITS = "1234567890"

    /** "e.g. 95", "Məsələn: 95". */
    private val SUCH_AS =
        Regex(
            "^(?:e\\.? ?g\\.?|eg|ex\\.?|example|for example|such as|məsələn|məs\\.|например|напр\\.|örneğin|örn\\.|mesela)[\\s:,]*",
            RegexOption.IGNORE_CASE,
        )

    /** `NNNN-NNNN-NNNN`, `XXX XXX`, `000000`: how the digits stand, not which. */
    private val OPEN = Regex("(?=(?:[^NXx#_]*[NXx#_]){3})[NXx#_\\d][NXx#_\\d .-]*|0{4,}(?:[ -]0{2,})*")
    private val OPEN_DIGIT = Regex("[NXx#_]")
    private val NUMBER = Regex("\\d(?:[\\d .,-]*\\d)?")

    /** "5 digits", "6-digit code", "6 rəqəmli kod", "16 haneli", "6-значный код". */
    private val HOW_MANY =
        Regex("(?<!\\d)(\\d{1,2})[ -]?(?:digits?(?!\\p{L})|rəqəm|hane|цифр|значн)", RegexOption.IGNORE_CASE)
    private val LENGTHS = 3..20

    /** "SAVE10", "INV-2026-001": letters and digits in one word of capitals. */
    private val CODE = Regex("(?=.*\\d)(?=.*[A-Z])[A-Z\\d]{2,}(?:[-_/][A-Z\\d]+)*")

    /** Digits as [example] wants them: the ones it shows, or made-up ones in its form; null when it asks for no digits. */
    fun digits(example: String): String? {
        val shown = example.trim().replace(SUCH_AS, "").trim()
        return when {
            OPEN.matches(shown) -> filled(shown)
            NUMBER.matches(shown) -> shown.takeIf { number -> number.any { it in '1'..'9' } }
            else -> digitsNamed(shown)
        }
    }

    /** Whether [example] shows a number or a code, so that no text of a tester's own belongs in the field. */
    fun isCode(example: String): Boolean {
        val shown = example.trim().replace(SUCH_AS, "").trim()
        return NUMBER.matches(shown) || CODE.matches(shown) || digits(example) != null
    }

    private fun digitsNamed(words: String): String? {
        val count =
            HOW_MANY
                .find(words)
                ?.groupValues
                ?.get(1)
                ?.toInt() ?: return null
        return DIGITS.repeat(count / DIGITS.length + 1).take(count).takeIf { count in LENGTHS }
    }

    private fun filled(form: String): String {
        val open = if (OPEN_DIGIT.containsMatchIn(form)) OPEN_DIGIT else Regex("0")
        var at = 0
        return form.replace(open) { DIGITS[at++ % DIGITS.length].toString() }
    }
}
