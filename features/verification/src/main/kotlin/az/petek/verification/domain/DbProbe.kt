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

/**
 * Reads rows from one of the owner's databases for a `db` check: [source] null is `PETEK_SQL_URL`, a name is
 * `PETEK_SQL_URL_<NAME>`. Each `?` of [statement] is bound to [parameters] at its place. At most [maxRows] rows are
 * returned; [DbRows.truncated] says more were there. Connection strings never leave the probe.
 */
fun interface DbProbe {
    suspend fun rows(
        source: String?,
        statement: String,
        parameters: List<String>,
        maxRows: Int,
    ): DbRows
}

/** The answer of a query: column labels (lower case) and the rows' values as text (null for SQL NULL). */
data class DbRows(
    val columns: List<String>,
    val rows: List<List<String?>>,
    val truncated: Boolean = false,
)

/** No database is configured: every `db` check is inconclusive and names the `.env` key it needs. */
object UnavailableDbProbe : DbProbe {
    override suspend fun rows(
        source: String?,
        statement: String,
        parameters: List<String>,
        maxRows: Int,
    ): DbRows = throw SqlQueryException("${AssertionSpec.Db.urlKey(source)} is not set")
}
