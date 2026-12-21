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
import az.petek.app.testing.FakeBrowserEngine
import az.petek.app.testing.scriptedLlm
import az.petek.browser.domain.PageSnapshot
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.walk

/**
 * The canary of AGENTS.md rule 10: a run whose page links carry made-up secrets (a `?token=` value, a long random
 * path segment, a JSON Web Token) is run, reported, printed and exported in every format Pətək writes, and then
 * every file in the working directory, the evidence database included, is searched for those secrets. One hit in
 * any file fails the test, so a new output format that skips the masking is caught without a test of its own.
 *
 * Pictures are left out of the search: they are kept byte for byte, and the fake browser's "screenshot" is the
 * page's address as plain bytes, which a real PNG never is.
 */
class SecretCanaryTest {
    @TempDir
    lateinit var dir: Path

    // Joined at run time so that secret scanners do not take the made-up values for real ones.
    private val queryCanary = listOf("cnry", "Q7x2", "Lm9P", "w4Zt").joinToString("")
    private val pathCanary = listOf("cnry", "8d1f0c2b", "7a6e4d3c", "9b8a7f6e", "5d4c3b2a").joinToString("")
    private val jwtCanary =
        listOf("eyJhbGciOiJub25lIn0", "eyJzdWIiOiJjYW5hcnkifQ", "Y2FuYXJ5c2lnbmF0dXJl").joinToString(".")
    private val canaries get() = listOf(queryCanary, pathCanary, jwtCanary)

    private val secretLink get() = "${CliHarness.UNUSED_TARGET}/verify?token=$queryCanary&code=$queryCanary&lang=az"
    private val inviteLink get() = "${CliHarness.UNUSED_TARGET}/invite/$pathCanary"

    private val browser =
        FakeBrowserEngine { session, _ ->
            session.snapshotProvider = {
                PageSnapshot(
                    url = session.url,
                    title = "Confirm your account",
                    elements = emptyList(),
                    visibleText = "Open $inviteLink to join. Session: $jwtCanary",
                )
            }
        }

    /** The setup step passes; the tester step opens the secret link and reports a problem that quotes both links. */
    private val llm =
        scriptedLlm { request ->
            val prompt = AgentPrompt.of(request)
            when {
                "Look at the home page" !in prompt.task -> {
                    AgentAnswers.done("company created")
                }

                prompt.history.isEmpty() -> {
                    AgentAnswers.navigate(secretLink, "opening the confirmation link")
                }

                else -> {
                    AgentAnswers.problem(
                        "element_missing",
                        "After $secretLink the page offered $inviteLink with $jwtCanary but no Confirm button",
                    )
                }
            }
        }

    @Test
    fun `no secret of a page link reaches any file, the database or the output of a command`() =
        runBlocking<Unit> {
            val summary = dir.resolve("step-summary.md")
            val cli = CliHarness(dir, environment = mapOf("GITHUB_STEP_SUMMARY" to summary.toString()), llm = llm, browser = browser)
            cli.write("tiny.yaml", tinyCampaign())

            val outputs =
                listOf(
                    cli.run("run", "tiny.yaml", "--ci"),
                    cli.run("report", "latest", "--pdf"),
                    cli.run("findings", "latest"),
                    cli.run("--json", "findings", "latest"),
                    cli.run("--json", "report", "latest"),
                ).flatMap { listOf(it.stdout, it.stderr) }

            // The run did reach the secret page and failed there, so the canary had every chance to leak.
            browser.sessions
                .flatMap { it.actions }
                .filter { "navigate" in it && queryCanary in it }
                .shouldNotBeEmpty()
            cli.evidence { it.evidence.findings(it.evidence.latest()!!.runId) }.shouldNotBeEmpty()

            val files = dir.walk().filter { it.isRegularFile() && it.extension.lowercase() !in PICTURES }.toList()
            (files.size > 10) shouldBe true
            val leaks =
                leaksIn(outputs.joinToString("\n")).map { "$it in the output of a command" } +
                    files.flatMap { file ->
                        leaksIn(Files.readAllBytes(file).toString(Charsets.ISO_8859_1)).map { "$it in ${dir.relativize(file)}" }
                    }
            leaks.shouldBeEmpty()
        }

    private fun leaksIn(text: String): List<String> = canaries.filter { it in text }

    private companion object {
        val PICTURES = setOf("png", "jpg", "jpeg", "webp")
    }
}
