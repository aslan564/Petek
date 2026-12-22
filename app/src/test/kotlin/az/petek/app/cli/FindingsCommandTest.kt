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

import az.petek.app.testing.AgentAnswers
import az.petek.app.testing.AgentPrompt
import az.petek.app.testing.CliHarness
import az.petek.app.testing.CliHarness.Companion.tinyCampaign
import az.petek.app.testing.scriptedLlm
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** `petek findings`: a run by id or 'latest', one finding by id, and what it says when there is nothing to show. */
class FindingsCommandTest {
    @TempDir
    lateinit var dir: Path

    private val menuMissing =
        scriptedLlm { request ->
            if ("Look at the home page" in AgentPrompt.of(request).task) {
                AgentAnswers.problem("element_missing", "the home page has no menu")
            } else {
                AgentAnswers.done("company created")
            }
        }

    private fun json(stdout: String) = Json.parseToJsonElement(stdout.substring(stdout.indexOf('{'))).jsonObject

    @Test
    fun `with no run recorded, 'latest' is an error that names the store, not an empty list`() =
        runBlocking<Unit> {
            val result = CliHarness(dir).run("findings", "latest")

            result.statusCode shouldNotBe ExitCodes.OK
            result.stderr shouldContain "No run is recorded"
        }

    @Test
    fun `a run without findings says so, and its json has an empty list under the run's id`() =
        runBlocking<Unit> {
            val cli = CliHarness(dir)
            cli.write("tiny.yaml", tinyCampaign())
            cli.run("run", "tiny.yaml").statusCode shouldBe ExitCodes.OK
            val run =
                cli.evidence {
                    it.evidence
                        .latest()!!
                        .runId.value
                }

            cli.run("findings", run).let {
                it.statusCode shouldBe ExitCodes.OK
                it.stdout shouldContain "Run $run has no findings."
            }
            json(cli.run("--json", "findings", " $run ").stdout).let {
                it["runId"]!!.jsonPrimitive.content shouldBe run
                it["findings"]!!.jsonArray.size shouldBe 0
            }
        }

    @Test
    fun `--finding narrows the list to that finding, and an unknown id gives none`() =
        runBlocking<Unit> {
            val cli = CliHarness(dir, llm = menuMissing)
            cli.write("tiny.yaml", tinyCampaign())
            cli.run("run", "tiny.yaml")
            val all = json(cli.run("--json", "findings", "LATEST").stdout)["findings"]!!.jsonArray
            val first =
                all
                    .first()
                    .jsonObject["findingId"]!!
                    .jsonPrimitive.content

            val one = json(cli.run("--json", "findings", "latest", "--finding", first).stdout)["findings"]!!.jsonArray
            one.size shouldBe 1
            one
                .single()
                .jsonObject["findingId"]!!
                .jsonPrimitive.content shouldBe first
            cli.run("findings", "latest", "--finding", first).stdout shouldContain first
            cli.run("findings", "latest", "--finding", "fnd_nope").stdout shouldContain "has no findings."
        }
}
