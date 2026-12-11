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
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class SqlAssertionTest {
    private val clock = FakeHarnessClock()

    @Test
    fun `the first cell is compared with equals`() =
        runTest {
            val result = evaluate(SqlProbe { "1" }, AssertionSpec.Sql("select count(*) from orders", "1"))
            result.verdict shouldBe Verdict.PASSED
            result.observed shouldBe "1"
        }

    @Test
    fun `a different cell fails`() =
        runTest {
            val result = evaluate(SqlProbe { "0" }, AssertionSpec.Sql("select count(*) from orders", "1"))
            result.verdict shouldBe Verdict.FAILED
            result.observed shouldBe "0"
        }

    @Test
    fun `a missing connection cannot decide the check`() =
        runTest {
            val result = evaluate(UnavailableSqlProbe, AssertionSpec.Sql("select 1", "1"))
            result.verdict shouldBe Verdict.INCONCLUSIVE
            result.note shouldContain "PETEK_SQL_URL"
        }

    @Test
    fun `a write is refused before the database is asked`() =
        runTest {
            var asked = false
            val result =
                evaluate(
                    SqlProbe {
                        asked = true
                        "1"
                    },
                    AssertionSpec.Sql("delete from orders", "1"),
                )
            result.verdict shouldBe Verdict.FAILED
            asked shouldBe false
        }

    private suspend fun evaluate(
        probe: SqlProbe,
        spec: AssertionSpec.Sql,
    ) = DefaultAssertionEvaluator(
        FakeTargetOracle(),
        FakeTemplateRenderer(),
        SimpleJsonFieldSelector(),
        clock,
        probe,
    ).evaluate(listOf(spec), assertionInput(null)).single()
}
