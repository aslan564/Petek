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

import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * The text rules of a `db` check: `:name` parameters and `{placeholder}` values become bound `?` parameters, in the
 * order they appear, so no value is ever part of the SQL. Quoted text (`'...'`, `"..."`) is left as it is, and a
 * Postgres cast (`id::text`) is not a parameter.
 */
object DbQuery {
    private val NAME = Regex("[a-z][a-z0-9_]*")
    private val PLACEHOLDER = Regex("""\{([a-z_][a-z0-9_.]*)\}""")

    sealed interface Binding {
        data class Bound(
            val statement: String,
            /** Each `?` of [statement] in order, with what it stands for (`:email`, `{last_id}`). */
            val values: List<Value>,
        ) : Binding

        data class Refused(
            val problem: String,
        ) : Binding
    }

    data class Value(
        val label: String,
        val value: String,
    )

    /** The `:name` parameters of [query], in order of first use. */
    fun parameterNames(query: String): List<String> =
        tokens(query)
            .filterIsInstance<Token.Param>()
            .map { it.name }
            .distinct()

    /**
     * Binds [query]: each `:name` to [params]`[name]` and each `{placeholder}` to itself, both passed through [render]
     * (which fills the templates). A name [params] lacks, or a placeholder inside quotes, is refused.
     */
    fun bind(
        query: String,
        params: Map<String, String>,
        render: (String) -> String,
    ): Binding {
        val statement = StringBuilder()
        val values = mutableListOf<Value>()
        for (token in tokens(query)) {
            when (token) {
                is Token.Text -> {
                    statement.append(token.text)
                }

                is Token.QuotedPlaceholder -> {
                    return Binding.Refused(
                        "a placeholder must stand alone, as '{name}' or {name}, not inside a longer quoted text; " +
                            "join text with || or use a :name parameter instead",
                    )
                }

                is Token.Param -> {
                    val template =
                        params[token.name]
                            ?: return Binding.Refused("the query uses :${token.name}, which params does not give")
                    values += Value(":${token.name}", render(template))
                    statement.append('?')
                }

                is Token.Placeholder -> {
                    values += Value(token.template, render(token.template))
                    statement.append('?')
                }
            }
        }
        return Binding.Bound(statement.toString(), values)
    }

    /** What is wrong with [spec] as written (before any template is filled). */
    fun problems(spec: AssertionSpec.Db): List<String> {
        val used = parameterNames(spec.query)
        val regexes =
            spec.matches.mapNotNull { (column, regex) ->
                try {
                    Pattern.compile(regex)
                    null
                } catch (e: PatternSyntaxException) {
                    "matches.$column is not a valid regular expression (${e.description})"
                }
            }
        return listOfNotNull(
            ReadOnlySql.problem(spec.query),
            spec.source?.takeUnless { AssertionSpec.Db.NAME_PATTERN.matches(it) }?.let {
                "source '$it' must be lower-case letters, digits and '_' (it names ${AssertionSpec.Db.urlKey("name")} in .env)"
            },
            spec.rows?.takeIf { it < 0 || it > AssertionSpec.Db.MAX_ROWS }?.let {
                "expect.rows must be 0 to ${AssertionSpec.Db.MAX_ROWS}, was $it"
            },
            "expect.rows: 0 cannot hold together with equals or matches, which need a row"
                .takeIf { spec.rows == 0 && (spec.equals.isNotEmpty() || spec.matches.isNotEmpty()) },
            spec.within.takeIf { it > AssertionSpec.Db.MAX_WITHIN }?.let {
                "within_s is at most ${AssertionSpec.Db.MAX_WITHIN.inWholeSeconds}, was ${it.inWholeSeconds}"
            },
            "the query has a placeholder inside quoted text; use a :name parameter instead"
                .takeIf { tokens(spec.query).any { it is Token.QuotedPlaceholder } },
        ) + regexes +
            spec.params.keys
                .filterNot { NAME.matches(it) }
                .map { "params name '$it' must be lower-case letters, digits and '_'" } +
            used.filterNot { it in spec.params }.map { "the query uses :$it, which params does not give" } +
            spec.params.keys
                .filter { NAME.matches(it) && it !in used }
                .map { "params.$it is not used by the query (write :$it)" }
    }

    /** One line for plans, logs and reports: `db employee `select ...` rows = 1, status = "ACTIVE" within 20 s`. */
    fun describe(spec: AssertionSpec.Db): String =
        buildString {
            append("db ")
            spec.source?.let { append(it).append(' ') }
            append('`').append(spec.query.trim().replace(Regex("\\s+"), " ")).append('`')
            val expectations =
                listOfNotNull(spec.rows?.let { "rows = $it" }) +
                    spec.equals.map { (column, value) -> "$column = \"$value\"" } +
                    spec.matches.map { (column, regex) -> "$column ~ /$regex/" }
            append(' ').append(expectations.ifEmpty { listOf("at least one row") }.joinToString(", "))
            if (spec.within.isPositive()) append(" within ${spec.within.inWholeSeconds} s")
        }

    /** Every template of [spec] that the harness fills: the parameter values and the bare placeholders of the query. */
    fun templates(spec: AssertionSpec.Db): List<String> =
        spec.params.values.toList() + spec.equals.values + spec.matches.values +
            tokens(spec.query).filterIsInstance<Token.Placeholder>().map { it.template }

    private sealed interface Token {
        data class Text(
            val text: String,
        ) : Token

        data class Param(
            val name: String,
        ) : Token

        /** A bare `{x}` or a whole quoted `'{x}'`. */
        data class Placeholder(
            val template: String,
        ) : Token

        /** `'... {x} ...'`: cannot be bound. */
        data object QuotedPlaceholder : Token
    }

    private fun tokens(query: String): List<Token> {
        val tokens = mutableListOf<Token>()
        val text = StringBuilder()
        var i = 0

        fun flush() {
            if (text.isNotEmpty()) tokens += Token.Text(text.toString())
            text.clear()
        }
        while (i < query.length) {
            val c = query[i]
            when {
                c == '\'' || c == '"' -> {
                    val end = quoteEnd(query, i)
                    val quoted = query.substring(i, end)
                    val inner = quoted.drop(1).dropLast(1)
                    val whole = if (c == '\'') PLACEHOLDER.matchEntire(inner) else null
                    when {
                        whole != null -> {
                            flush()
                            tokens += Token.Placeholder(inner)
                        }

                        c == '\'' && PLACEHOLDER.containsMatchIn(inner) -> {
                            flush()
                            tokens += Token.QuotedPlaceholder
                        }

                        else -> {
                            text.append(quoted)
                        }
                    }
                    i = end
                }

                c == ':' && query.getOrNull(i + 1) == ':' -> {
                    text.append("::")
                    i += 2
                }

                c == ':' && query.getOrNull(i - 1) != ':' -> {
                    val name = NAME.matchAt(query, i + 1)
                    if (name == null) {
                        text.append(c)
                        i++
                    } else {
                        flush()
                        tokens += Token.Param(name.value)
                        i = name.range.last + 1
                    }
                }

                c == '{' -> {
                    val placeholder = PLACEHOLDER.matchAt(query, i)
                    if (placeholder == null) {
                        text.append(c)
                        i++
                    } else {
                        flush()
                        tokens += Token.Placeholder(placeholder.value)
                        i = placeholder.range.last + 1
                    }
                }

                else -> {
                    text.append(c)
                    i++
                }
            }
        }
        flush()
        return tokens
    }

    /** The index after the quote that closes the one at [start]; a doubled quote (`''`) is part of the text. */
    private fun quoteEnd(
        query: String,
        start: Int,
    ): Int {
        val quote = query[start]
        var i = start + 1
        while (i < query.length) {
            if (query[i] == quote) {
                if (query.getOrNull(i + 1) == quote) {
                    i += 2
                    continue
                }
                return i + 1
            }
            i++
        }
        return query.length
    }
}
