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

import az.petek.core.security.Secret
import az.petek.verification.domain.SqlQueryException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import kotlin.random.Random

/**
 * `db` checks against a real PostgreSQL server: set `PETEK_TEST_POSTGRES_URL` to a JDBC URL of a throwaway local
 * database (for example `jdbc:postgresql://127.0.0.1:5432/app?user=postgres`); without it these tests are skipped. The
 * URL's user may write, on purpose: the checks must stay read-only because Pətək opens a read-only transaction, not
 * because the user lacks the rights.
 */
class JdbcPostgresProbeTest {
    private val url: String? = System.getenv("PETEK_TEST_POSTGRES_URL")?.takeIf { it.isNotBlank() }
    private val suffix = Random.nextInt(1_000_000).toString()
    private val table = "petek_people_$suffix"
    private val sequence = "petek_seq_$suffix"

    @BeforeEach
    fun createTable() {
        assumeTrue(url != null, "PETEK_TEST_POSTGRES_URL is not set")
        admin(
            "create table $table (id serial primary key, email text, status text, hire_date date, password_hash text)",
            "insert into $table (email, status, hire_date, password_hash) values " +
                "('a01@test.example', 'ACTIVE', '2026-12-21', 'h1'), ('a02@test.example', 'PENDING', null, 'h2'), " +
                "('a03@test.example', 'ACTIVE', '2026-12-20', 'h3')",
            "create sequence $sequence",
        )
    }

    @AfterEach
    fun dropTable() {
        if (url != null) admin("drop table if exists $table", "drop sequence if exists $sequence")
    }

    @Test
    fun `rows come back by column, with NULL as null and a bound value`() =
        runTest {
            val rows =
                probe().rows(
                    "select status, hire_date from $table where lower(email) = lower(?) or email = ? order by id",
                    listOf("A01@test.example", "a02@test.example"),
                    100,
                )

            rows.columns shouldContainExactly listOf("status", "hire_date")
            rows.rows shouldContainExactly listOf(listOf("ACTIVE", "2026-12-21"), listOf("PENDING", null))
            rows.truncated shouldBe false
        }

    @Test
    fun `an answer longer than the row limit is cut and says so`() =
        runTest {
            val rows = probe().rows("select id from $table order by id", emptyList(), 2)

            rows.rows.size shouldBe 2
            rows.truncated shouldBe true
        }

    @Test
    fun `a select that would write is refused by the database, because the transaction is read-only`() =
        runTest {
            shouldThrow<SqlQueryException> {
                probe().rows("select nextval('$sequence')", emptyList(), 1)
            }.message.orEmpty() shouldContain "read-only"
        }

    @Test
    fun `a slow query is stopped at the time limit`() =
        runTest {
            shouldThrow<SqlQueryException> {
                JdbcSqlProbe(Secret(url!!), timeoutSeconds = 1).rows("select pg_sleep(5)", emptyList(), 1)
            }.message.orEmpty() shouldContain "cancel"
        }

    @Test
    fun `a named source reads its own URL and an error never shows it`() =
        runTest {
            val databases = JdbcDatabases(null, mapOf("employee" to Secret(url!!)))

            databases.rows("employee", "select count(*) as n from $table", emptyList(), 1).rows shouldBe listOf(listOf("3"))
            val missing = shouldThrow<SqlQueryException> { databases.rows("auth", "select 1", emptyList(), 1) }
            missing.message shouldBe "PETEK_SQL_URL_AUTH is not set"
            val failed =
                shouldThrow<SqlQueryException> { databases.rows("employee", "select * from no_such_table_$suffix", emptyList(), 1) }
            failed.message.orEmpty() shouldNotContain url
        }

    private fun probe() = JdbcSqlProbe(Secret(url!!))

    private fun admin(vararg statements: String) {
        DriverManager.getConnection(url).use { connection ->
            connection.createStatement().use { statement -> statements.forEach(statement::execute) }
        }
    }
}
