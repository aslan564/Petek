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
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.sql.DriverManager

class JdbcSqlProbeTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `a select on a local sqlite file returns the first cell`() =
        runTest {
            val file = dir.resolve("orders.db")
            DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("create table orders(n integer)")
                    statement.execute("insert into orders(n) values (1)")
                }
            }
            JdbcSqlProbe(Secret("jdbc:sqlite:$file")).query("select count(*) from orders", emptyList()) shouldBe "1"
        }

    @Test
    fun `a value is bound as a parameter, so quotes in it stay part of the value`() =
        runTest {
            val file = dir.resolve("orders.db")
            DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("create table orders(id text, status text)")
                    statement.execute("insert into orders values ('1', 'open')")
                }
            }
            val probe = JdbcSqlProbe(Secret("jdbc:sqlite:$file"))

            probe.query("select status from orders where id = ?", listOf("1")) shouldBe "open"
            probe.query("select status from orders where id = ?", listOf("1' or '1'='1")) shouldBe ""
        }

    @Test
    fun `a write and a public host are refused`() =
        runTest {
            val file = dir.resolve("orders.db")
            shouldThrow<SqlQueryException> {
                JdbcSqlProbe(Secret("jdbc:sqlite:$file")).query("delete from orders", emptyList())
            }.message shouldContain "select"
            shouldThrow<SqlQueryException> {
                JdbcSqlProbe(Secret("jdbc:postgresql://db.example.com/app")).query("select 1", emptyList())
            }.message shouldContain "private"
        }
}
