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
import az.petek.verification.domain.SqlProbe
import az.petek.verification.domain.SqlQueryException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException

/**
 * One read-only query through JDBC. Only a SQLite file or a loopback/private host is opened. The URL is a [Secret]
 * and is not copied into the error. Drivers that are not on the classpath fail as a query error; no driver is added
 * for this.
 */
class JdbcSqlProbe(
    private val url: Secret,
    private val timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
) : SqlProbe {
    override suspend fun query(
        statement: String,
        parameters: List<String>,
    ): String =
        withContext(Dispatchers.IO) {
            val jdbc = url.reveal()
            locality(jdbc)?.let { throw SqlQueryException(it) }
            ReadOnlySql.problem(statement)?.let { throw SqlQueryException(it) }
            try {
                DriverManager.getConnection(jdbc).use { connection ->
                    val sqlite = jdbc.startsWith("jdbc:sqlite:")
                    if (sqlite) {
                        connection.createStatement().use { pragma -> pragma.execute("PRAGMA query_only = ON") }
                    } else {
                        readOnly(connection)
                    }
                    try {
                        connection.prepareStatement(statement).use { query ->
                            query.queryTimeout = timeoutSeconds
                            parameters.forEachIndexed { index, value -> query.setString(index + 1, value) }
                            query.executeQuery().use { rows ->
                                if (!rows.next()) "" else rows.getString(1).orEmpty()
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
        if (!trimmed.startsWith("jdbc:")) return "PETEK_SQL_URL must be a jdbc URL"
        if (trimmed.startsWith("jdbc:sqlite:")) return null
        val host =
            try {
                URI(trimmed.removePrefix("jdbc:")).host
            } catch (_: Exception) {
                null
            }
        if (host.isNullOrBlank()) return "PETEK_SQL_URL must name a host"
        if (!LocalHosts.isLocal(host)) return "PETEK_SQL_URL is not a loopback or private host"
        return null
    }

    private companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 5
        const val MAX_ERROR_CHARS = 300
    }
}
