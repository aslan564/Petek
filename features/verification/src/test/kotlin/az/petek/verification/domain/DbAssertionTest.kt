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
import az.petek.core.testing.FakeHarnessClock
import az.petek.evidence.domain.Verdict
import az.petek.oracle.testing.FakeTargetOracle
import az.petek.verification.testing.FakeTemplateRenderer
import az.petek.verification.testing.SimpleJsonFieldSelector
import az.petek.verification.testing.assertionInput
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

class DbAssertionTest {
    private val clock = FakeHarnessClock()

    private val employee =
        AssertionSpec.Db(
            source = "employee",
            query = "select status, hire_date, manager_id from employees where lower(email) = lower(:email)",
            params = mapOf("email" to "{self.email}"),
            rows = 1,
            equals = mapOf("status" to "ACTIVE"),
            matches = mapOf("hire_date" to "^\\d{4}-\\d{2}-\\d{2}$"),
        )

    private fun answer(vararg rows: List<String?>) = DbRows(listOf("status", "hire_date", "manager_id"), rows.toList())

    @Test
    fun `the tester's own row passes when every expectation holds, and the value is bound, not pasted`() =
        runTest {
            var sent = ""
            var values = emptyList<String>()
            var source: String? = "-"
            val probe =
                DbProbe { name, statement, parameters, _ ->
                    source = name
                    sent = statement
                    values = parameters
                    answer(listOf("ACTIVE", "2026-12-21", "7"))
                }

            val result = evaluate(probe, employee)

            result.verdict shouldBe Verdict.PASSED
            source shouldBe "employee"
            sent shouldBe "select status, hire_date, manager_id from employees where lower(email) = lower(?)"
            values shouldContainExactly listOf("a01.k7x2@test.portal.example")
            result.observed.orEmpty() shouldContain "1 row; first: status = \"ACTIVE\""
        }

    @Test
    fun `a wrong value, a wrong row count and a value that does not match are each named`() =
        runTest {
            val wrongValue = evaluate(DbProbe { _, _, _, _ -> answer(listOf("PENDING", "2026-12-21", "7")) }, employee)
            wrongValue.verdict shouldBe Verdict.FAILED
            wrongValue.note.orEmpty() shouldContain "row 1: status is \"PENDING\", expected \"ACTIVE\""

            val twoRows =
                evaluate(
                    DbProbe { _, _, _, _ -> answer(listOf("ACTIVE", "2026-12-21", "7"), listOf("ACTIVE", "2026-12-22", "7")) },
                    employee,
                )
            twoRows.verdict shouldBe Verdict.FAILED
            twoRows.note.orEmpty() shouldContain "expected 1 row, got 2"

            val badDate = evaluate(DbProbe { _, _, _, _ -> answer(listOf("ACTIVE", "21.12.2026", "7")) }, employee)
            badDate.verdict shouldBe Verdict.FAILED
            badDate.note.orEmpty() shouldContain "hire_date is \"21.12.2026\", which does not match"

            val none = evaluate(DbProbe { _, _, _, _ -> answer() }, employee)
            none.verdict shouldBe Verdict.FAILED
            none.note.orEmpty() shouldContain "no row came back"
        }

    @Test
    fun `a column the query does not return is a failure that lists the columns it does return`() =
        runTest {
            val result =
                evaluate(
                    DbProbe { _, _, _, _ -> answer(listOf("ACTIVE", "2026-12-21", "7")) },
                    employee.copy(
                        equals =
                            mapOf("role" to "HR"),
                    ),
                )

            result.verdict shouldBe Verdict.FAILED
            result.note.orEmpty() shouldContain "no column 'role' (columns: status, hire_date, manager_id)"
        }

    @Test
    fun `within_s asks again until a late write arrives`() =
        runTest {
            var asked = 0
            val probe =
                DbProbe { _, _, _, _ ->
                    asked++
                    if (asked < 3) answer() else answer(listOf("ACTIVE", "2026-12-21", "7"))
                }

            val result = evaluate(probe, employee.copy(within = 20.seconds))

            result.verdict shouldBe Verdict.PASSED
            asked shouldBe 3
        }

    @Test
    fun `within_s gives up after its time and keeps the last answer as evidence`() =
        runTest {
            var asked = 0
            val probe =
                DbProbe { _, _, _, _ ->
                    asked++
                    answer(listOf("PENDING", "2026-12-21", "7"))
                }

            val result = evaluate(probe, employee.copy(within = 3.seconds))

            result.verdict shouldBe Verdict.FAILED
            asked shouldBe 4
            result.note.orEmpty() shouldContain "after 4 queries"
            val evidence = Json.parseToJsonElement(result.rawEvidence.orEmpty()).jsonObject
            evidence["attempts"]!!.jsonPrimitive.content shouldBe "4"
            evidence["verdict"]!!.jsonPrimitive.content shouldBe "FAILED"
        }

    @Test
    fun `without any expectation at least one row must come back`() =
        runTest {
            val spec = AssertionSpec.Db(null, "select id from registrations where email = :email", mapOf("email" to "{self.email}"))
            evaluate(DbProbe { _, _, _, _ -> DbRows(listOf("id"), emptyList()) }, spec).verdict shouldBe Verdict.FAILED
            evaluate(DbProbe { _, _, _, _ -> DbRows(listOf("id"), listOf(listOf("9"))) }, spec).verdict shouldBe Verdict.PASSED
        }

    @Test
    fun `a database that is not configured cannot decide the check and names the key to set`() =
        runTest {
            val result = evaluate(UnavailableDbProbe, employee)

            result.verdict shouldBe Verdict.INCONCLUSIVE
            result.note.orEmpty() shouldContain "PETEK_SQL_URL_EMPLOYEE is not set"
        }

    @Test
    fun `a write is refused before the database is asked`() =
        runTest {
            var asked = false
            val probe =
                DbProbe { _, _, _, _ ->
                    asked = true
                    answer()
                }

            val result = evaluate(probe, AssertionSpec.Db(null, "update employees set status = 'ACTIVE'"))

            result.verdict shouldBe Verdict.FAILED
            asked shouldBe false
        }

    @Test
    fun `secret-looking columns are hidden in the evidence, the observation and the note`() =
        runTest {
            val probe =
                DbProbe { _, _, _, _ ->
                    DbRows(listOf("email", "password_hash", "reset_token"), listOf(listOf("a01@test.example", "\$2a\$10\$abc", "tok-123")))
                }
            val spec =
                AssertionSpec.Db(
                    null,
                    "select email, password_hash, reset_token from users where email = :email",
                    mapOf("email" to "{self.email}"),
                    equals = mapOf("reset_token" to "other"),
                )

            val result = evaluate(probe, spec)

            result.verdict shouldBe Verdict.FAILED
            val evidence = result.rawEvidence.orEmpty()
            evidence shouldNotContain "\$2a\$10\$abc"
            evidence shouldNotContain "tok-123"
            result.observed.orEmpty() shouldNotContain "tok-123"
            result.note.orEmpty() shouldNotContain "tok-123"
            val row =
                Json
                    .parseToJsonElement(evidence)
                    .jsonObject["rows"]!!
                    .jsonArray
                    .single()
                    .jsonObject
            row["email"]!!.jsonPrimitive.content shouldBe "a01@test.example"
            row["password_hash"]!!.jsonPrimitive.content shouldBe DbMask.HIDDEN
            row["reset_token"]!!.jsonPrimitive.content shouldBe DbMask.HIDDEN
        }

    private suspend fun evaluate(
        probe: DbProbe,
        spec: AssertionSpec.Db,
    ) = DefaultAssertionEvaluator(
        FakeTargetOracle(),
        FakeTemplateRenderer(),
        SimpleJsonFieldSelector(),
        clock,
        dbProbe = probe,
    ).evaluate(listOf(spec), assertionInput(null)).single()
}
