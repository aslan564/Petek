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
 * The same sentence written twice, one right under the other: a help text a page draws itself and its form draws again.
 * Short lines (names, buttons, values) repeat rightly, and so do the texts of [OwnTexts], which a run typed in many places.
 */
internal object RepeatedText {
    private const val LEAST = 40
    private const val LEAST_WORDS = 6
    private const val MAX_LINE = 80
    private val BLANKS = Regex("\\s+")

    /** What [visibleText] says twice; null when nothing. */
    fun problem(visibleText: String): String? {
        val lines = visibleText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val twice = lines.zipWithNext().firstOrNull { (one, next) -> one == next && isSentence(one) }?.first ?: return null
        // Three and more are a list whose things are alike.
        if (lines.count { it == twice } != 2) return null
        return "says the same twice, one under the other: \"${twice.take(MAX_LINE)}\""
    }

    private fun isSentence(line: String): Boolean =
        line.length >= LEAST && line.split(BLANKS).size >= LEAST_WORDS && OwnTexts.MARK !in line && OwnTexts.WORD_MARK !in line
}
