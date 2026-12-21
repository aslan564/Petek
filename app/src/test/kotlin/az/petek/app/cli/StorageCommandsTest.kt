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

package az.petek.app.cli

import az.petek.app.testing.CliHarness
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** `petek storage`, `petek clean` and `petek keep`, and the limits checked after a run. */
class StorageCommandsTest {
    @TempDir
    lateinit var dir: Path

    private fun runFolders(cli: CliHarness): List<String> =
        Files.list(cli.evidenceDir).use { entries ->
            entries
                .filter { Files.isDirectory(it) && !Files.isSymbolicLink(it) && it.fileName.toString().startsWith("run_") }
                .map { it.fileName.toString() }
                .sorted()
                .toList()
        }

    @Test
    fun `storage shows the runs and clean shows what it would delete, deleting only with --yes, never a kept run`() =
        runBlocking<Unit> {
            val cli = CliHarness(dir)
            cli.write("tiny.yaml", CliHarness.tinyCampaign())
            cli.run("run", "tiny.yaml").statusCode shouldBe 0
            cli.run("run", "tiny.yaml").statusCode shouldBe 0
            val (older, newer) = runFolders(cli)

            val storage = cli.run("storage")
            storage.statusCode shouldBe 0
            storage.stdout shouldContain "Runs: 2"
            storage.stdout shouldContain older

            val dry = cli.run("clean", "--keep-runs", "1")
            dry.statusCode shouldBe 0
            dry.stdout shouldContain "Would delete 1 run folder"
            dry.stdout shouldContain older
            runFolders(cli) shouldBe listOf(older, newer)

            cli.run("keep", older).statusCode shouldBe 0
            cli.run("clean", "--keep-runs", "1", "--yes").stdout shouldContain "Nothing to delete"
            cli.run("keep", older, "--undo").statusCode shouldBe 0

            val done = cli.run("clean", "--keep-runs", "1", "--yes")
            done.stdout shouldContain "Deleted 1 run folder"
            runFolders(cli) shouldBe listOf(newer)
            // The newest finished run of a scenario is its baseline and stays whatever the limit.
            cli.run("clean", "--older-than", "0", "--yes").stdout shouldContain "Nothing to delete"
        }

    @Test
    fun `limits set in the env file are applied after a run`() =
        runBlocking<Unit> {
            val cli = CliHarness(dir)
            cli.env["PETEK_KEEP_RUNS"] = "1"
            cli.write("tiny.yaml", CliHarness.tinyCampaign())
            cli.run("run", "tiny.yaml").statusCode shouldBe 0

            val second = cli.run("run", "tiny.yaml")

            second.statusCode shouldBe 0
            second.stdout shouldContain "Evidence limits: deleted 1 run folder"
            runFolders(cli).size shouldBe 1
        }
}
