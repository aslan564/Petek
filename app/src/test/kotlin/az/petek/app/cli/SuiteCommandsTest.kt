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

import az.petek.app.diagnostics.TargetAnswer
import az.petek.app.diagnostics.TargetReachability
import az.petek.app.testing.AgentAnswers
import az.petek.app.testing.AgentPrompt
import az.petek.app.testing.CliHarness
import az.petek.app.testing.CliHarness.Companion.done
import az.petek.app.testing.CliHarness.Companion.tinyCampaign
import az.petek.app.testing.scriptedLlm
import az.petek.capacity.domain.HostResourceProbe
import az.petek.capacity.domain.HostResources
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** `petek run` and `petek plan` with a suite file: checked whole first, nothing lost when it stops, and resumable. */
class SuiteCommandsTest {
    @TempDir
    lateinit var dir: Path

    private fun suite(cli: CliHarness) {
        listOf("one", "two", "three").forEach { cli.write("$it.yaml", tinyCampaign()) }
        cli.write("suite.yaml", "suite:\n  name: pass\nscenarios:\n  - one.yaml\n  - two.yaml\n  - three.yaml\n")
    }

    private fun runs(): Int =
        if (!Files.isDirectory(dir.resolve("evidence"))) {
            0
        } else {
            Files.list(dir.resolve("evidence")).use { all ->
                all.filter { Files.isDirectory(it.resolve("report")) && !Files.isSymbolicLink(it) }.count().toInt()
            }
        }

    private val report: String get() = Files.readString(dir.resolve("evidence/suites/pass/index.html"))

    @Test
    fun `a mistake in any file stops the suite before its first run, with every file's problems`() =
        runBlocking<Unit> {
            val cli = CliHarness(dir)
            suite(cli)
            cli.write("two.yaml", tinyCampaign().replace("budget:", "budgt:"))
            cli.write("three.yaml", tinyCampaign().replace("actor: admin", "actor: boss"))

            val result = cli.run("run", "suite.yaml")

            result.statusCode shouldBe ExitCodes.CONFIG_OR_ABORTED
            result.stderr shouldContain "two.yaml: "
            result.stderr shouldContain "three.yaml: "
            runs() shouldBe 0
        }

    @Test
    fun `a failure of an earlier scenario is not hidden by one this machine cannot carry`() =
        runBlocking<Unit> {
            val cli = CliHarness(dir).apply { hostResources = HostResourceProbe { HostResources(2L shl 30, 256L shl 20, 1) } }
            cli.write("one.yaml", tinyCampaign(testers = 1).replace("actor: employee[*]", "actor: admin"))
            cli.write("two.yaml", tinyCampaign(testers = 200))
            cli.write("suite.yaml", "suite:\n  name: pass\nscenarios:\n  - one.yaml\n  - two.yaml\n")
            cli.llm =
                scriptedLlm { request ->
                    if ("Look at" in AgentPrompt.of(request).task) {
                        AgentAnswers.problem("element_missing", "the page has no menu")
                    } else {
                        done()
                    }
                }

            val result = cli.run("--json", "run", "suite.yaml")

            result.stdout shouldContain "\"outcome\":\"FAILED\""
            result.stdout shouldContain "\"outcome\":\"ABORTED\""
            result.statusCode shouldBe ExitCodes.FAILURE
        }

    @Test
    fun `a scenario that cannot start keeps the earlier results and says where to go on`() =
        runBlocking<Unit> {
            val cli = CliHarness(dir)
            // The site goes down once the first scenario has run.
            cli.reachability =
                TargetReachability { target ->
                    if (runs() == 0) TargetReachability.ALWAYS.check(target) else TargetAnswer.Unreachable("ConnectException: refused")
                }
            suite(cli)

            val result = cli.run("--json", "run", "suite.yaml")

            result.statusCode shouldBe ExitCodes.CONFIG_OR_ABORTED
            val answer = Json.parseToJsonElement(result.stdout.trim()).jsonObject
            answer.getValue("runs").jsonArray.map {
                it.jsonObject
                    .getValue("outcome")
                    .jsonPrimitive.content
            } shouldContainExactly
                listOf("PASSED")
            answer.getValue("stoppedAt").jsonPrimitive.content shouldBe "two.yaml"
            answer.getValue("error").jsonPrimitive.content shouldContain "does not answer"
            result.stderr shouldContain "petek run suite.yaml --from two.yaml"
            report shouldContain "PASSED"
            report shouldContain "NOT RUN: the suite stopped before it"
        }

    @Test
    fun `--from goes on at the named scenario, and an unknown name lists the suite's`() =
        runBlocking<Unit> {
            val cli = CliHarness(dir)
            suite(cli)

            val resumed = cli.run("run", "suite.yaml", "--from", "three")

            resumed.statusCode shouldBe 0
            resumed.stdout shouldContain "1 scenarios, in order, from three.yaml"
            runs() shouldBe 1
            report shouldContain "NOT RUN: left out by --from"

            cli.run("run", "suite.yaml", "--from", "four.yaml").stderr shouldContain "(one.yaml, two.yaml, three.yaml)"
            cli.run("run", "one.yaml", "--from", "one.yaml").stderr shouldContain "--from is for a suite file"
            runs() shouldBe 1
        }

    @Test
    fun `plan checks and shows every scenario of a suite`() =
        runBlocking<Unit> {
            val cli = CliHarness(dir)
            suite(cli)

            val text = cli.run("plan", "suite.yaml")
            text.statusCode shouldBe 0
            text.stdout shouldContain "Suite 'pass': 3 scenarios"
            text.stdout shouldContain "three.yaml"

            val json = cli.run("--json", "plan", "suite.yaml")
            Json
                .parseToJsonElement(json.stdout.trim())
                .jsonObject
                .getValue("scenarios")
                .jsonArray
                .map {
                    it.jsonObject
                        .getValue("file")
                        .jsonPrimitive.content
                } shouldContainExactly
                listOf("one.yaml", "two.yaml", "three.yaml")
        }

    @Test
    fun `a misspelt setting of the env file is said, the right one is not`() =
        runBlocking<Unit> {
            val cli = CliHarness(dir)
            cli.write("one.yaml", tinyCampaign())
            Files.writeString(dir.resolve(".env"), "PETEK_SCREENSHOTTS=step_end\nPETEK_SCREENSHOTS=step_end\n")

            val result = cli.run("--json", "plan", "one.yaml")

            result.statusCode shouldBe 0
            result.stderr shouldContain "PETEK_SCREENSHOTTS in the configuration file is not a setting"
            result.stderr shouldContain "did you mean PETEK_SCREENSHOTS?"
            result.stderr shouldNotContain "PETEK_SCREENSHOTS in the"
        }
}
