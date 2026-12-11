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

package az.petek.evidence.infrastructure

import az.petek.core.ids.StepId
import az.petek.core.sqlite.SqliteDatabase
import az.petek.evidence.domain.StepStatus
import az.petek.evidence.infrastructure.EvidenceFixtures.RUN
import az.petek.evidence.infrastructure.EvidenceFixtures.artifact
import az.petek.evidence.infrastructure.EvidenceFixtures.step
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * One real SQLite step, measured. The announced status and the snapshot hash share one row. A shadow reads that
 * row beside the write. A mismatch is logged and the next step is still written. Config 2's stop is recorded and
 * not carried out. The nine critic breaks are a checklist of what this run actually showed.
 */
class StepTruthMeasurementTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `one step record is written, a shadow logs the mismatch, and the step continues`() =
        runTest {
            SqliteDatabase.open(dir.resolve("petek.db")).use { db ->
                val store = SqliteEvidenceStore(db)
                val columns = stepColumns(db)
                val order = mutableListOf<String>()

                val announced = step("stp_gap", status = StepStatus.PASSED).copy(detail = "ok")
                store.step(announced)
                order += "step-visible"
                val duringGap = store.artifacts(RUN).filter { it.stepId == announced.stepId }
                val passedWithoutSnapshot = store.steps(RUN).single().status == StepStatus.PASSED && duringGap.isEmpty()

                store.artifact(artifact("art_gap").copy(stepId = announced.stepId))
                order += "artifact-visible"
                val afterSnapshot = store.artifacts(RUN).filter { it.stepId == announced.stepId }

                val writtenHash = "snapshot-aaa"
                val version = 1
                val atomic =
                    step("stp_atomic", status = StepStatus.PASSED).copy(
                        detail = "status=PASSED|snapshot=$writtenHash|version=$version",
                        snapshotHash = writtenHash,
                        snapshotVersion = version,
                    )
                store.step(atomic)
                val shadow = async { store.steps(RUN).single { it.stepId == StepId("stp_atomic") } }
                val liveHash = "snapshot-bbb"
                val read = shadow.await()
                val wouldStop = !read.detail.orEmpty().contains("snapshot=$liveHash")
                val shadowLog =
                    if (wouldStop) {
                        "mismatch step=${read.stepId.value} announced=$writtenHash live=$liveHash stop-signal=recorded reaction=log-and-continue"
                    } else {
                        "match"
                    }
                val continued = step("stp_next", status = StepStatus.PASSED).copy(detail = shadowLog)
                store.step(continued)

                duringGap.shouldBeEmpty()
                afterSnapshot.size shouldBe 1
                order shouldBe listOf("step-visible", "artifact-visible")
                read.detail shouldBe atomic.detail
                read.snapshotHash shouldBe writtenHash
                read.snapshotVersion shouldBe version
                columns shouldContain "snapshot_hash"
                columns shouldContain "snapshot_version"
                wouldStop shouldBe true
                store.steps(RUN).map { it.stepId.value } shouldContain "stp_next"
                store.steps(RUN).single { it.stepId == announced.stepId }.status shouldBe StepStatus.PASSED

                val fired =
                    listOf(
                        watch(
                            1,
                            "schema",
                            columns.contains("snapshot_hash").not() || columns.contains("snapshot_version").not(),
                            "step columns: $columns",
                        ),
                        watch(2, "projection-lag", passedWithoutSnapshot, "status PASSED while artifacts for stp_gap were empty"),
                        watch(
                            5,
                            "checklist",
                            announced.detail == "ok" && passedWithoutSnapshot,
                            "PASSED detail is 'ok' and holds no snapshot hash",
                        ),
                        watch(
                            8,
                            "late-signal",
                            order == listOf("step-visible", "artifact-visible"),
                            "artifact row appears only after the step write returns",
                        ),
                    ).filter { it.fired }

                fired.map { it.number } shouldBe listOf(2, 5, 8)
                fired.size shouldBe 3
                listOf(3, 4, 6, 7, 9).forEach { quiet -> fired.map { it.number } shouldNotContain quiet }
            }
        }

    private suspend fun stepColumns(db: SqliteDatabase): List<String> =
        db.read {
            val names = mutableListOf<String>()
            exec("PRAGMA table_info(\"step\")") { rows ->
                while (rows.next()) names += rows.getString("name")
            }
            names
        }

    private fun watch(
        number: Int,
        name: String,
        fired: Boolean,
        evidence: String,
    ) = BreakWatch(number, name, fired, evidence)

    private data class BreakWatch(
        val number: Int,
        val name: String,
        val fired: Boolean,
        val evidence: String,
    )
}
