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
import az.petek.app.testing.CliHarness.Companion.tinyCampaign
import az.petek.core.ids.RunId
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.io.path.name

class ReportCommandTest {
    @TempDir
    lateinit var dir: Path

    private suspend fun finishedRun(cli: CliHarness): String {
        cli.write("tiny.yaml", tinyCampaign())
        cli.run("run", "tiny.yaml").statusCode shouldBe 0
        return cli.evidence {
            it.evidence
                .latest()!!
                .runId.value
        }
    }

    @Test
    fun `the report of a run is rewritten from its evidence`() =
        runBlocking<Unit> {
            val cli = CliHarness(dir)
            val runId = finishedRun(cli)
            val report = cli.evidenceDir.resolve(runId).resolve("report")
            Files.delete(report.resolve("index.html"))
            val findings = cli.evidence { it.evidence.findings(RunId(runId)) }

            val result = cli.run("report", runId)

            result.statusCode shouldBe 0
            result.stdout shouldContain "Report of $runId: ${report.resolve("index.html")}"
            result.stdout shouldContain "Markdown: ${report.resolve("report.md")}"
            Files.isRegularFile(report.resolve("index.html")) shouldBe true
            cli.evidence { it.evidence.findings(RunId(runId)) } shouldBe findings
        }

    @Test
    fun `with --pdf the report is also printed as a PDF beside it, from the single-file page`() =
        runBlocking<Unit> {
            val cli = CliHarness(dir)
            val runId = finishedRun(cli)
            val pdf =
                cli.evidenceDir
                    .resolve(runId)
                    .resolve("report")
                    .resolve("report.pdf")

            val result = cli.run("report", runId, "--pdf")

            result.statusCode shouldBe 0
            result.stdout shouldContain "PDF: $pdf"
            Files.readString(pdf) shouldBe "%PDF-fake share.html"
            cli.run("--json", "report", runId, "--pdf").stdout shouldContain "\"pdf\":\"${pdf.toAbsolutePath()}\""
        }

    @Test
    fun `with --with the runs of two evidence folders are one report, and the other folder is left as it was`() =
        runBlocking<Unit> {
            val cli = CliHarness(Files.createDirectories(dir.resolve("one")))
            val other = CliHarness(Files.createDirectories(dir.resolve("two")))
            val first = finishedRun(cli)
            val second = finishedRun(other)
            // As an older Pətək left it: without a column and in another journal mode.
            DriverManager.getConnection("jdbc:sqlite:${other.dbPath}").use { connection ->
                connection.createStatement().use {
                    it.execute("ALTER TABLE run DROP COLUMN open_testing")
                    it.execute("PRAGMA journal_mode = DELETE")
                }
            }
            val untouched = Files.readAllBytes(other.dbPath)
            val page =
                cli.evidenceDir
                    .resolve("joined")
                    .resolve(first)
                    .resolve("index.html")

            val result = cli.run("report", first, "--with", other.evidenceDir.toString())

            result.statusCode shouldBe 0
            result.stdout shouldContain "Report of all 2 runs: $page"
            val html = Files.readString(page)
            html shouldContain "../../$first/report/index.html"
            html shouldContain "../../../../two/evidence/$second/report/index.html"
            Files.readString(page.resolveSibling("report.md")) shouldContain second
            Files.readAllBytes(other.dbPath) contentEquals untouched shouldBe true
            Files.list(other.dbPath.parent).use { files -> files.filter { it.name.startsWith("petek.db") }.count() } shouldBe 1
            cli.run("--json", "report", "latest", "--with", "${other.dbPath}@$second").stdout shouldContain
                "\"joined\":\"${page.toAbsolutePath()}\""
        }

    @Test
    fun `a folder without evidence, a run that is not there and the same run twice are refused, and nothing is created`() =
        runBlocking<Unit> {
            val cli = CliHarness(Files.createDirectories(dir.resolve("one")))
            val run = finishedRun(cli)
            val empty = Files.createDirectories(dir.resolve("empty"))
            val refusals =
                mapOf(
                    empty.toString() to "No Pətək evidence in $empty",
                    "${cli.evidenceDir}@run_unknown" to "Run 'run_unknown' is not in ${cli.evidenceDir}",
                    cli.evidenceDir.toString() to "Run $run is named twice",
                )
            refusals.forEach { (with, message) ->
                val result = cli.run("report", run, "--with", with)
                result.statusCode shouldBe 1
                result.stderr shouldContain message
            }
            Files.list(empty).use { it.count() } shouldBe 0
            val strange = dir.resolve("strange.db")
            DriverManager.getConnection("jdbc:sqlite:$strange").use { connection ->
                connection.createStatement().use { it.execute("CREATE TABLE run (distance INTEGER)") }
            }
            cli.run("report", run, "--with", strange.toString()).let {
                it.statusCode shouldBe 1
                it.stderr shouldContain "cannot be read"
            }
            Files.exists(cli.evidenceDir.resolve("joined")) shouldBe false
        }

    @Test
    fun `latest picks the most recent run`() =
        runBlocking<Unit> {
            val cli = CliHarness(dir)
            val runId = finishedRun(cli)

            val result = cli.run("report", "latest")

            result.statusCode shouldBe 0
            result.stdout shouldContain "Report of $runId"
        }

    @Test
    fun `an unknown run exits with 1 and says so`() =
        runBlocking<Unit> {
            val result = CliHarness(dir).run("report", "run_does_not_exist")

            result.statusCode shouldBe 1
            result.stderr shouldContain "Run 'run_does_not_exist' not found"
        }

    @Test
    fun `latest without any run exits with 1`() =
        runBlocking<Unit> {
            val result = CliHarness(dir).run("report", "latest")

            result.statusCode shouldBe 1
            result.stderr shouldContain "No run is recorded"
        }
}
