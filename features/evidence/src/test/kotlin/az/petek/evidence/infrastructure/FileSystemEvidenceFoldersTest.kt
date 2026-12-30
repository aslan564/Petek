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

import az.petek.core.ids.RunId
import az.petek.core.ids.StepId
import az.petek.evidence.domain.ArtifactType
import az.petek.evidence.domain.RunResult
import az.petek.evidence.infrastructure.EvidenceFixtures.run
import az.petek.evidence.infrastructure.EvidenceFixtures.withStore
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class FileSystemEvidenceFoldersTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `run folders are listed with their size and record, kept ones marked, and a deleted one goes with its name link`() =
        withStore(dir) { store, _ ->
            val root = dir.resolve("evidence")
            val artifacts = FileSystemArtifactStore(root)
            store.create(run(RunId("run_a")))
            artifacts.write(RunId("run_a"), StepId("stp_1"), "a01", ArtifactType.SCREENSHOT, ByteArray(1000))
            artifacts.label(RunId("run_a"), "Shop checkout")
            artifacts.write(RunId("run_b"), StepId("stp_1"), "a01", ArtifactType.SCREENSHOT, ByteArray(500))
            Files.createDirectories(root.resolve("logs"))
            Files.writeString(Files.createDirectories(root.resolve("joined/run_a")).resolve("index.html"), "both")
            Files.createDirectories(root.resolve("joined/run_b"))
            val folders = FileSystemEvidenceFolders(root, store)

            folders.keep(RunId("run_b"), kept = true)
            val listed = folders.footprints().associateBy { it.runId.value }

            listed.keys shouldBe setOf("run_a", "run_b")
            listed.getValue("run_a").bytes shouldBe 1000 + "Shop checkout".length
            listed.getValue("run_a").result shouldBe RunResult.RUNNING
            listed.getValue("run_a").campaignName shouldBe "Portal elan testi"
            listed.getValue("run_b").result shouldBe null
            listed.getValue("run_b").kept shouldBe true

            folders.delete(RunId("run_a"))

            Files.exists(root.resolve("run_a")) shouldBe false
            Files.list(root).use { entries -> entries.map { it.fileName.toString() }.sorted().toList() } shouldContainExactly
                listOf("joined", "logs", "run_b")
            Files.exists(root.resolve("joined/run_a")) shouldBe false
            Files.exists(root.resolve("joined/run_b")) shouldBe true
            store.find(RunId("run_a")) shouldBe run(RunId("run_a"))
        }

    @Test
    fun `a name link that points at its run folder relatively goes with it too`() =
        withStore(dir) { store, _ ->
            val root = dir.resolve("evidence")
            FileSystemArtifactStore(root).write(RunId("run_c"), StepId("stp_1"), "a01", ArtifactType.SCREENSHOT, ByteArray(10))
            Files.createSymbolicLink(root.resolve("run_c_checkout"), Path.of("run_c"))

            FileSystemEvidenceFolders(root, store).delete(RunId("run_c"))

            Files.list(root).use { entries -> entries.map { it.fileName.toString() }.toList() } shouldBe emptyList()
        }
}
