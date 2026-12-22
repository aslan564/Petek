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

package az.petek.verification.infrastructure

import az.petek.campaign.domain.ReadOnlySql
import az.petek.core.security.LocalHosts
import az.petek.core.security.Secret
import az.petek.verification.domain.DbRows
import az.petek.verification.domain.SqlProbe
import az.petek.verification.domain.SqlQueryException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.util.Properties

/**
 * Read-only queries through JDBC. Only a SQLite file or a loopback/private host is opened. The URL is a [Secret]
 * and is not copied into the error. SQLite and PostgreSQL drivers ship with Pətək; another driver that is not on the
 * classpath fails as a query error.
 *
 * A server database is asked inside a transaction the driver opens as read-only (PostgreSQL: `BEGIN READ ONLY`, so
 * even a select calling a function that writes is refused by the database) and rolls back afterwards.
 */
class JdbcSqlProbe(
    private val url: Secret,
    private val timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
    /** The `.env` key the URL came from, for messages. */
    private val key: String = "PETEK_SQL_URL",
) : SqlProbe {
    override suspend fun query(
        statement: String,
        parameters: List<String>,
    ): String {
        val answer = rows(statement, parameters, maxRows = 1)
        return answer.rows
            .firstOrNull()
            ?.firstOrNull()
            .orEmpty()
    }

    /** At most [maxRows] rows of [statement]; one more is read to tell whether the answer was cut. */
    suspend fun rows(
        statement: String,
        parameters: List<String>,
        maxRows: Int,
    ): DbRows =
        withContext(Dispatchers.IO) {
            val jdbc = url.reveal()
            locality(jdbc)?.let { throw SqlQueryException(it) }
            ReadOnlySql.problem(statement)?.let { throw SqlQueryException(it) }
            try {
                DriverManager.getConnection(jdbc, properties(jdbc)).use { connection ->
                    val sqlite = jdbc.startsWith("jdbc:sqlite:")
                    if (sqlite) {
                        connection.createStatement().use { pragma -> pragma.execute("PRAGMA query_only = ON") }
                    } else {
                        readOnly(connection)
                    }
                    try {
                        connection.prepareStatement(statement).use { query ->
                            query.queryTimeout = timeoutSeconds
                            query.maxRows = maxRows + 1
                            parameters.forEachIndexed { index, value -> query.setString(index + 1, value) }
                            query.executeQuery().use { result ->
                                val meta = result.metaData
                                val columns = (1..meta.columnCount).map { meta.getColumnLabel(it).lowercase() }
                                val rows = mutableListOf<List<String?>>()
                                var truncated = false
                                while (result.next()) {
                                    if (rows.size == maxRows) {
                                        truncated = true
                                        break
                                    }
                                    rows += columns.indices.map { result.getString(it + 1) }
                                }
                                DbRows(columns, rows, truncated)
                            }
                        }
                    } finally {
                        if (!sqlite) runCatching { connection.rollback() }
                    }
                }
            } catch (e: SQLException) {
                val shown =
                    e.message
                        .orEmpty()
                        .replace(jdbc, "jdbc:***")
                        .take(MAX_ERROR_CHARS)
                throw SqlQueryException("the query failed: $shown")
            }
        }

    /** A server is given as long to answer the connection as a query has: a database that is down fails fast. */
    private fun properties(jdbc: String): Properties =
        Properties().apply {
            if (jdbc.startsWith("jdbc:postgresql:")) {
                setProperty("connectTimeout", timeoutSeconds.toString())
                setProperty("socketTimeout", (timeoutSeconds * 2).toString())
                setProperty("ApplicationName", "petek")
            }
        }

    /**
     * A server database is asked inside a read-only transaction that is rolled back. A driver that cannot promise
     * read-only is not asked at all.
     */
    private fun readOnly(connection: Connection) {
        try {
            connection.autoCommit = false
            connection.isReadOnly = true
        } catch (_: SQLException) {
            throw SqlQueryException("the database cannot open a read-only connection, so the query was not sent")
        }
        if (!connection.isReadOnly) {
            throw SqlQueryException("the database cannot open a read-only connection, so the query was not sent")
        }
    }

    private fun locality(jdbc: String): String? {
        val trimmed = jdbc.trim()
        if (!trimmed.startsWith("jdbc:")) return "$key must be a jdbc URL"
        if (trimmed.startsWith("jdbc:sqlite:")) return null
        val host =
            try {
                URI(trimmed.removePrefix("jdbc:")).host
            } catch (_: Exception) {
                null
            }
        if (host.isNullOrBlank()) return "$key must name a host"
        if (!LocalHosts.isLocal(host)) return "$key is not a loopback or private host"
        return null
    }

    private companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 5
        const val MAX_ERROR_CHARS = 300
    }
}
