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
 * Reads one cell from the owner's database. The connection string never leaves the probe. Each `?` of [statement] is
 * bound to the value of [parameters] at its place, so a value read from the page is never part of the SQL text.
 */
fun interface SqlProbe {
    suspend fun query(
        statement: String,
        parameters: List<String>,
    ): String
}

/** No `PETEK_SQL_URL`: a `sql` check cannot be decided. */
object UnavailableSqlProbe : SqlProbe {
    override suspend fun query(
        statement: String,
        parameters: List<String>,
    ): String = throw SqlQueryException("PETEK_SQL_URL is not set")
}

/** The check could not be made: the URL is unsafe, the statement is not a select, or the database refused it. */
class SqlQueryException(
    message: String,
) : RuntimeException(message)
