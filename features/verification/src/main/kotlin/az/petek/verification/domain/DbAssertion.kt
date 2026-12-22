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

import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.DbQuery
import az.petek.campaign.domain.ReadOnlySql
import az.petek.core.time.HarnessClock
import az.petek.evidence.domain.Verdict
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Decides a `db` check: binds the query, asks [probe] (again once a second while [AssertionSpec.Db.within] allows)
 * and compares the rows with the expectation. The evidence is one JSON document (`NNNN-db.json`): the statement with
 * `?` for every value, the values by name, the rows with secret-looking columns shown as `***`, and what differed.
 */
internal class DbAssertion(
    private val probe: DbProbe,
    private val clock: HarnessClock,
    private val interval: Duration = POLL_INTERVAL,
) {
    /** What the check found; [rawEvidence] is the JSON document, null when the query was never sent. */
    data class Outcome(
        val verdict: Verdict,
        val expected: String,
        val observed: String?,
        val note: String?,
        val rawEvidence: String?,
    )

    suspend fun check(
        spec: AssertionSpec.Db,
        render: (String) -> String,
    ): Outcome {
        val rendered = spec.copy(equals = spec.equals.mapValues { render(it.value) }, matches = spec.matches.mapValues { render(it.value) })
        val expected = DbQuery.describe(rendered)
        val bound =
            when (val binding = DbQuery.bind(spec.query, spec.params, render)) {
                is DbQuery.Binding.Refused -> return Outcome(Verdict.FAILED, expected, null, binding.problem, null)
                is DbQuery.Binding.Bound -> binding
            }
        ReadOnlySql.problem(bound.statement)?.let { return Outcome(Verdict.FAILED, expected, null, it, null) }
        val patterns =
            try {
                rendered.matches.mapValues { Regex(it.value) }
            } catch (e: IllegalArgumentException) {
                return Outcome(Verdict.FAILED, expected, null, "matches is not a valid regular expression: ${e.message}", null)
            }
        val started = clock.now()
        val attempts = 1 + ceil(spec.within / interval).toInt().coerceAtLeast(0)
        var attempt = 0
        var answer: DbRows
        var differences: List<String>
        while (true) {
            attempt++
            answer =
                try {
                    probe.rows(spec.source, bound.statement, bound.values.map { it.value }, AssertionSpec.Db.MAX_ROWS)
                } catch (e: SqlQueryException) {
                    val evidence = document(spec, bound, attempt, null, listOf(e.message.orEmpty()), Verdict.INCONCLUSIVE)
                    return Outcome(Verdict.INCONCLUSIVE, expected, null, e.message, evidence)
                }
            differences = differences(rendered, patterns, answer)
            val waited = started.elapsedUntil(clock.now())
            if (differences.isEmpty() || attempt >= attempts || waited >= spec.within) break
            delay(interval)
        }
        val verdict = if (differences.isEmpty()) Verdict.PASSED else Verdict.FAILED
        val waitedNote = if (spec.within.isPositive()) " after $attempt ${if (attempt == 1) "query" else "queries"}" else ""
        return Outcome(
            verdict = verdict,
            expected = expected,
            observed = AssertionText.clip(observed(answer)),
            note = differences.takeIf { it.isNotEmpty() }?.let { it.take(MAX_NOTED).joinToString("; ") + waitedNote },
            rawEvidence = document(spec, bound, attempt, answer, differences, verdict),
        )
    }

    private fun differences(
        spec: AssertionSpec.Db,
        patterns: Map<String, Regex>,
        answer: DbRows,
    ): List<String> {
        val found = answer.rows.size
        val rowCount =
            spec.rows?.takeIf { it != found }?.let {
                "expected $it ${rows(it)}, got $found${if (answer.truncated) "+" else ""}"
            }
        val named = (spec.equals.keys + spec.matches.keys).distinct()
        val missingColumns =
            named.filter { it.lowercase() !in answer.columns }.map {
                "the query returns no column '$it' (columns: ${answer.columns.joinToString()})"
            }
        if (missingColumns.isNotEmpty()) return listOfNotNull(rowCount) + missingColumns
        val noRow = "no row came back".takeIf { found == 0 && named.isNotEmpty() }
        val none = "no row came back".takeIf { found == 0 && spec.rows == null && named.isEmpty() }
        val cells =
            answer.rows.flatMapIndexed { index, row ->
                val value = { column: String -> row[answer.columns.indexOf(column.lowercase())] }
                spec.equals.mapNotNull { (column, wanted) ->
                    val actual = value(column)
                    if (actual == wanted) null else "row ${index + 1}: $column is ${shown(column, actual)}, expected \"$wanted\""
                } +
                    patterns.mapNotNull { (column, regex) ->
                        val actual = value(column)
                        if (actual != null && regex.matches(actual)) {
                            null
                        } else {
                            "row ${index + 1}: $column is ${shown(column, actual)}, which does not match /${regex.pattern}/"
                        }
                    }
            }
        return listOfNotNull(rowCount, noRow, none) + cells
    }

    private fun observed(answer: DbRows): String {
        val count = "${answer.rows.size}${if (answer.truncated) "+" else ""} ${rows(answer.rows.size)}"
        val first = answer.rows.firstOrNull() ?: return count
        val cells = answer.columns.zip(first).joinToString(", ") { (column, value) -> "$column = ${shown(column, value)}" }
        return "$count; first: $cells"
    }

    private fun document(
        spec: AssertionSpec.Db,
        bound: DbQuery.Binding.Bound,
        attempts: Int,
        answer: DbRows?,
        differences: List<String>,
        verdict: Verdict,
    ): String {
        val json =
            buildJsonObject {
                put("source", spec.source ?: "default")
                put("query", bound.statement)
                putJsonArray("parameters") {
                    bound.values.forEach { value ->
                        add(
                            buildJsonObject {
                                put("name", value.label)
                                put("value", if (DbMask.hides(value.label)) DbMask.HIDDEN else value.value)
                            },
                        )
                    }
                }
                putJsonObject("expect") {
                    spec.rows?.let { put("rows", it) }
                    if (spec.equals.isNotEmpty()) putJsonObject("equals") { spec.equals.forEach { (k, v) -> put(k, v) } }
                    if (spec.matches.isNotEmpty()) putJsonObject("matches") { spec.matches.forEach { (k, v) -> put(k, v) } }
                    if (spec.within.isPositive()) put("within_s", spec.within.inWholeMilliseconds / MILLIS)
                }
                put("attempts", attempts)
                if (answer != null) {
                    put("columns", JsonArray(answer.columns.map(::JsonPrimitive)))
                    put(
                        "rows",
                        buildJsonArray {
                            answer.rows.forEach { row ->
                                add(
                                    buildJsonObject {
                                        answer.columns.zip(row).forEach { (column, value) ->
                                            put(column, if (value == null) JsonNull else JsonPrimitive(DbMask.cell(column, value)))
                                        }
                                    },
                                )
                            }
                        },
                    )
                    put("truncated", answer.truncated)
                }
                put("verdict", verdict.name)
                put("differences", JsonArray(differences.map(::JsonPrimitive)))
            }
        return PRETTY.encodeToString(
            kotlinx.serialization.json.JsonObject
                .serializer(),
            json,
        )
    }

    private fun shown(
        column: String,
        value: String?,
    ): String = if (value == null) "NULL" else "\"${DbMask.cell(column, value)}\""

    private fun rows(count: Int) = if (count == 1) "row" else "rows"

    private companion object {
        val POLL_INTERVAL = 1.seconds
        const val MAX_NOTED = 5
        const val MILLIS = 1000.0
        val PRETTY = Json { prettyPrint = true }
    }
}

/** Columns and parameters whose values look secret: shown as `***` in evidence, notes and reports. */
object DbMask {
    const val HIDDEN = "***"
    private val SECRET = Regex("password|passwd|pwd|secret|token|hash|api_?key|otp|salt|credential", RegexOption.IGNORE_CASE)

    fun hides(name: String): Boolean = SECRET.containsMatchIn(name)

    fun cell(
        column: String,
        value: String,
    ): String = if (hides(column)) HIDDEN else value
}
