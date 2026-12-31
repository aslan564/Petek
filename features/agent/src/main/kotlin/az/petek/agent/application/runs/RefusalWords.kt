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

/** A refusal is for the person at the form: it names the field as the page does, and says nothing of the program behind it. */
internal object RefusalWords {
    private const val MAX_SHOWN = 100
    private val CODE_WORD =
        Regex("\\b(\\p{Lu}\\p{Ll}+(\\p{Lu}\\p{Ll}+)+|\\p{Ll}+(\\p{Lu}\\p{Ll}+)+|\\p{L}+(_\\p{L}+)+)\\b")
    private val NAMES = Regex("[\\s,;]+")

    /** What a database, a parser or a runtime says when nobody caught it. */
    private val RAW =
        Regex(
            "\\b\\w+(\\.\\w+)*(Exception|SyntaxError|TypeError|ReferenceError)\\b|\\bSyntaxError\\b|Unexpected token|SQLSTATE|" +
                "\\b(insert into|select) .{1,200}\\b(values|from)\\b.{0,200}\\[|duplicate key value|violates .{0,40}constraint|" +
                "constraint .{0,40}(failed|violat)|too long for (column|type)|Traceback \\(most|\\bat [\\w.$]+\\([\\w.]+:[\\d#]+\\)",
            RegexOption.IGNORE_CASE,
        )

    /** What is wrong with the words [result] turned the form of [fields] down with; null when nothing is. */
    fun problem(
        result: FormResult,
        fields: List<FormField>,
    ): String? {
        val refusals = result.lines.filter { it.refuses }.map { it.text }
        for (line in refusals) {
            val (word, field) = codeName(line, fields) ?: continue
            return "a refusal calls the field '${field.label}' by its name in the code, '$word': '${line.take(MAX_SHOWN)}'"
        }
        val raw = refusals.firstOrNull(RAW::containsMatchIn) ?: return null
        return "a refusal shows an error of the program instead of a reason: '${raw.take(MAX_SHOWN)}'"
    }

    /** A word of [line] that no person writes (`TagName`, `tag_name`) and that is the name of one of [fields] in the code. */
    private fun codeName(
        line: String,
        fields: List<FormField>,
    ): Pair<String, FormField>? =
        CODE_WORD
            .findAll(line)
            .map { it.value }
            .firstNotNullOfOrNull { word ->
                fields
                    .firstOrNull { field -> plain(word) in field.names.split(NAMES).map(::plain) && !field.label.contains(word) }
                    ?.let { word to it }
            }

    private fun plain(name: String): String = name.filter { it.isLetterOrDigit() }.lowercase()
}
