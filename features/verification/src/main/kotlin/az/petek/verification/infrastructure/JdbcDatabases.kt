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

import az.petek.campaign.domain.AssertionSpec
import az.petek.core.security.Secret
import az.petek.verification.domain.DbProbe
import az.petek.verification.domain.DbRows
import az.petek.verification.domain.SqlQueryException

/**
 * The owner's databases by name: [default] is `PETEK_SQL_URL`, [named] holds `PETEK_SQL_URL_<NAME>` under `<name>`
 * (lower case). A name without a URL is an error that names the key to set.
 */
class JdbcDatabases(
    default: Secret?,
    named: Map<String, Secret>,
) : DbProbe {
    private val probes: Map<String?, JdbcSqlProbe> =
        buildMap {
            default?.let { put(null, JdbcSqlProbe(it, key = AssertionSpec.Db.urlKey(null))) }
            named.forEach { (name, url) -> put(name, JdbcSqlProbe(url, key = AssertionSpec.Db.urlKey(name))) }
        }

    override suspend fun rows(
        source: String?,
        statement: String,
        parameters: List<String>,
        maxRows: Int,
    ): DbRows {
        val probe = probes[source] ?: throw SqlQueryException("${AssertionSpec.Db.urlKey(source)} is not set")
        return probe.rows(statement, parameters, maxRows)
    }
}
