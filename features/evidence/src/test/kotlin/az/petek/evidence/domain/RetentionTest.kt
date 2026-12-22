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

package az.petek.evidence.domain

import az.petek.core.ids.RunId
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class RetentionTest {
    private val now = Instant.parse("2026-12-21T12:00:00Z")

    private fun run(
        id: String,
        daysAgo: Long,
        result: RunResult? = RunResult.PASSED,
        campaign: String = "shop",
        mb: Long = 100,
        kept: Boolean = false,
    ) = RunFootprint(RunId(id), now.minus(Duration.ofDays(daysAgo)), result, campaign, mb * MB, kept)

    private fun deleted(
        runs: List<RunFootprint>,
        policy: RetentionPolicy,
    ) = Retention.plan(runs, policy, now).map { it.run.runId.value }

    @Test
    fun `no limit set deletes nothing`() {
        RetentionPolicy().isOff shouldBe true
        deleted(listOf(run("r1", 400), run("r2", 1)), RetentionPolicy()).shouldBeEmpty()
    }

    @Test
    fun `runs older than the days are deleted, but the newest finished run of each scenario stays as the baseline`() {
        val runs = listOf(run("old1", 30), run("old2", 20), run("new", 2), run("other_old", 40, campaign = "blog"))

        deleted(runs, RetentionPolicy(keepDays = 14)) shouldContainExactly listOf("old1", "old2")
    }

    @Test
    fun `a run that is still going, or that the owner kept, is never deleted`() {
        val runs = listOf(run("live", 30, result = RunResult.RUNNING), run("kept", 30, kept = true), run("old", 30), run("new", 1))

        deleted(runs, RetentionPolicy(keepDays = 7)) shouldContainExactly listOf("old")
    }

    @Test
    fun `failed runs can be kept longer than passing ones`() {
        val runs =
            listOf(
                run("passed", 20),
                run("failed", 20, result = RunResult.FAILED),
                run("very_old_failed", 60, result = RunResult.ABORTED),
                run("new", 1),
            )

        deleted(runs, RetentionPolicy(keepDays = 14, keepFailedDays = 30)) shouldContainExactly listOf("very_old_failed", "passed")
    }

    @Test
    fun `only the newest runs up to the count stay, oldest go first`() {
        val runs = (1..6).map { run("r$it", it.toLong()) }

        deleted(runs, RetentionPolicy(keepRuns = 4)) shouldContainExactly listOf("r6", "r5")
    }

    @Test
    fun `above the size limit the oldest runs go until the rest fits`() {
        val runs = listOf(run("a", 1, mb = 400), run("b", 2, mb = 400), run("c", 3, mb = 400), run("d", 4, mb = 400))

        val plan = Retention.plan(runs, RetentionPolicy(maxBytes = 1000 * MB), now)

        plan.map { it.run.runId.value } shouldContainExactly listOf("d", "c")
        plan.first().reason shouldBe "the evidence is above its size limit"
    }

    @Test
    fun `a folder without a run record is judged by its age alone`() {
        val orphan = RunFootprint(RunId("run_lost"), now.minus(Duration.ofDays(30)), null, null, MB, kept = false)

        deleted(listOf(orphan, run("new", 1)), RetentionPolicy(keepDays = 14)) shouldContainExactly listOf("run_lost")
    }

    private companion object {
        const val MB = 1024L * 1024
    }
}
