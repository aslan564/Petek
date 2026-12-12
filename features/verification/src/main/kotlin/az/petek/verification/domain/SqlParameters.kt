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

package az.petek.verification.domain

/**
 * Turns the placeholders of a `sql` check into bound parameters. `'{last_id}'` and `{last_id}` both become `?`, and
 * the placeholder's value travels beside the statement, so a value with a quote in it (`1' or '1'='1`) stays a value.
 * A placeholder inside a longer quoted text (`'%{last_id}%'`) cannot be bound and is refused; the owner can join the
 * text in SQL instead (`'%' || {last_id} || '%'`).
 */
internal object SqlParameters {
    private val PLACEHOLDER = Regex("""'\{([a-z_][a-z0-9_.]*)\}'|\{([a-z_][a-z0-9_.]*)\}""")

    sealed interface Binding {
        data class Bound(
            val statement: String,
            val values: List<String>,
        ) : Binding

        data class Refused(
            val problem: String,
        ) : Binding
    }

    fun bind(
        query: String,
        value: (placeholder: String) -> String,
    ): Binding {
        val values = mutableListOf<String>()
        val statement = StringBuilder()
        var from = 0
        for (match in PLACEHOLDER.findAll(query)) {
            val before = query.substring(from, match.range.first)
            statement.append(before)
            if (insideQuotes(statement)) {
                return Binding.Refused(
                    "a placeholder must stand alone, as '{name}' or {name}, not inside a longer quoted text; " +
                        "join text with || instead",
                )
            }
            val name = match.groupValues[1].ifEmpty { match.groupValues[2] }
            values += value("{$name}")
            statement.append('?')
            from = match.range.last + 1
        }
        statement.append(query.substring(from))
        return Binding.Bound(statement.toString(), values)
    }

    /** Whether the end of [text] is inside a quoted literal: an odd number of quotes (`''` counts as two). */
    private fun insideQuotes(text: CharSequence): Boolean = text.count { it == '\'' } % 2 == 1
}
