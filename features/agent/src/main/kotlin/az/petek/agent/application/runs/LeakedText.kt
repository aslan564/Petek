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

/**
 * Words of a program where a value belongs: `Date: undefined`, `NaN AZN`, `[object Object]`, `{{user.name}}`. A page that
 * itself speaks of programming (documentation, a code editor) is not judged, and `undefined` inside a sentence is a word
 * like any other: a wrong alarm about a text is worse than none.
 */
internal object LeakedText {
    private const val MAX_SHOWN = 3
    private const val MAX_LINE = 80

    /** Nothing, a new cell, a number, a sign or a unit after it; never the next word of a sentence. */
    private val VALUE = Regex("(?<![\\p{L}\\p{N}_.'\"`])(undefined|NaN)(?![\\p{L}\\p{N}_('\"`])(?!\\s+\\p{Ll})")
    private val MARKUP = Regex("\\[object [A-Z]\\w*]|\\{\\{\\s*[A-Za-z_][\\w.]*\\s*}}")

    /** A sign written twice for the page: `Tea &amp; sugar` where a visitor should read `Tea & sugar`. */
    private val ESCAPED = Regex("&(?:amp|lt|gt|quot|apos|nbsp|#\\d{2,5});")
    private val PROGRAMMING =
        Regex(
            "javascript|typescript|\\bfunction\\b|\\btypeof\\b|\\bvariable|\\bnull\\b|\\bconst\\b|\\bAPI\\b|\\bJSON\\b|" +
                "TypeError|ReferenceError|\\btemplates?\\b|proqramlaşdırma|программир",
            RegexOption.IGNORE_CASE,
        )

    /** The lines of [visibleText] that show a program's word instead of a value; null when none does. */
    fun problem(visibleText: String): String? {
        val lines = visibleText.lines().map { it.trim() }
        val words = lines.filter { VALUE.containsMatchIn(it) || MARKUP.containsMatchIn(it) }
        val signs = lines.filter(ESCAPED::containsMatchIn)
        if ((words.isEmpty() && signs.isEmpty()) || aboutPrograms(visibleText)) return null
        return listOfNotNull(
            "shows a program's word instead of a value: ${shown(words)}".takeIf { words.isNotEmpty() },
            "shows the code of a sign instead of the sign: ${shown(signs)}".takeIf { signs.isNotEmpty() },
        ).joinToString("; ")
    }

    /** Whether the page itself speaks of programming. */
    fun aboutPrograms(visibleText: String): Boolean = PROGRAMMING.containsMatchIn(visibleText)

    private fun shown(lines: List<String>): String = lines.distinct().take(MAX_SHOWN).joinToString("; ") { "\"${it.take(MAX_LINE)}\"" }
}
