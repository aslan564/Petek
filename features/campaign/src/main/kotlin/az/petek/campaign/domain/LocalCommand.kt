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

package az.petek.campaign.domain

import java.nio.file.Path

/** One local program, already split into arguments. Nothing here is a shell. */
data class LocalCommand(
    val argv: List<String>,
)

/**
 * Scenarios run in the order written (`petek run suite.yaml`). [beforeRun] of a scenario runs before that scenario's
 * own `before_run`.
 */
data class Suite(
    val name: String,
    val scenarios: List<SuiteScenario>,
)

data class SuiteScenario(
    val file: Path,
    val name: String,
    val beforeRun: List<LocalCommand> = emptyList(),
)

/**
 * A select the harness may send. Anything else (a write, a second statement, a comment that could hide one) is refused
 * before a connection is opened. Quoted values (`'update'`, `'a; b'`) are data and are not read as SQL.
 */
object ReadOnlySql {
    private val QUOTED = Regex("'(?:[^']|'')*'")

    private val FORBIDDEN =
        Regex(
            "\\b(insert|update|delete|drop|alter|create|attach|detach|replace|pragma|vacuum|reindex|grant|revoke|truncate|into|copy|call|execute)\\b",
            RegexOption.IGNORE_CASE,
        )

    fun problem(query: String): String? {
        val text = query.trim().trimEnd(';').trim()
        if (text.isEmpty()) return "the query is empty"
        val body = QUOTED.replace(text, "''")
        if ('\'' in body.replace("''", "")) return "the query has a quote that is not closed"
        if (';' in body) return "the query must be one statement"
        if ("--" in body || "/*" in body) return "the query must not contain comments"
        val head =
            body
                .substringBefore(' ')
                .substringBefore('\n')
                .substringBefore('\t')
                .lowercase()
        if (head !in setOf("select", "with")) return "the query must be a select"
        if (FORBIDDEN.containsMatchIn(body)) return "the query is not read-only"
        return null
    }
}
