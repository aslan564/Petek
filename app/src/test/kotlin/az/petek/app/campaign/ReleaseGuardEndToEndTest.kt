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

package az.petek.app.campaign

import az.petek.app.cli.CliRuntime
import az.petek.app.cli.PetekCommand
import az.petek.app.config.IdentitySecretSource
import az.petek.app.di.AppContainer
import az.petek.app.di.AppOverrides
import az.petek.app.testing.BoardBug
import az.petek.app.testing.DraftSiteDriver
import az.petek.app.testing.SharedBoardSite
import az.petek.capacity.domain.HostResourceProbe
import az.petek.capacity.domain.HostResources
import az.petek.core.ids.RunId
import az.petek.core.sqlite.SqliteDatabase
import az.petek.evidence.domain.StepStatus
import az.petek.evidence.domain.Verdict
import az.petek.evidence.infrastructure.SqliteEvidenceStore
import az.petek.orchestration.infrastructure.NoOpMonitorView
import com.github.ajalt.clikt.command.test
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration

/**
 * What a new version must not make worse, on every `e2eTest` and so before every push (docs/CODE_REVIEW.md): `petek
 * test` without a scenario on [SharedBoardSite], in real Chromium, with only the AI replaced.
 *
 * - **Damage:** what others wrote on the site before the run is there unchanged after it.
 * - **Score:** of the planted defects exactly [FOUND] are found, and on the site without defects exactly [FALSE_ALARMS]
 *   are raised. A version that does better fails here too: its author moves the line, and no later one falls behind it.
 */
@Tag("e2e")
class ReleaseGuardEndToEndTest {
    @TempDir
    lateinit var dir: Path

    private val driver = DraftSiteDriver()

    @Test
    fun `a site without defects keeps what others wrote and gets no new false alarm`() =
        runBlocking<Unit> {
            SharedBoardSite().use { site ->
                val before = site.others()

                val problems = problemsOn(site)

                site.others() shouldBe before
                withClue(problems.joinToString("\n")) {
                    problems.map { it.substringBefore(": ") }.toSet() shouldBe FALSE_ALARMS
                }
            }
        }

    @Test
    fun `the planted defects found are the ones found before, and nothing of others is changed on the way`() =
        runBlocking<Unit> {
            SharedBoardSite(BoardBug.entries.toSet()).use { site ->
                val before = site.others()

                val problems = problemsOn(site)

                site.others() shouldBe before
                withClue(problems.joinToString("\n")) {
                    BoardBug.entries.filter { bug -> problems.any { bug.reason in it && bug.names in it } }.toSet() shouldBe FOUND
                }
            }
        }

    /** `step reason: detail` of everything a run without a scenario on [site] calls a failure. */
    private suspend fun problemsOn(site: SharedBoardSite): Set<String> {
        Files.writeString(
            dir.resolve(".env"),
            """
            PETEK_TARGET=${site.baseUrl}
            PETEK_PRODUCTION_HOSTS=
            PETEK_MAILPIT_URL=http://127.0.0.1:9
            PETEK_IDENTITY_SECRET=release-guard-e2e-secret
            PETEK_LLM_PROVIDER=codex-cli
            PETEK_LLM_CONCURRENCY=6
            PETEK_BROWSER_HEADLESS=true
            PETEK_EVIDENCE_DIR=evidence
            """.trimIndent() + "\n",
        )
        val result =
            PetekCommand(runtime()).test(
                listOf("--json", "test", "--allow-writes", "--testers", "3", "--max-pages", "15", "--max-minutes", "5"),
                width = WIDE,
            )
        val out = Json.parseToJsonElement(result.stdout.substring(result.stdout.indexOf('{'))).jsonObject
        withClue("$out ${result.stderr}") { out.getValue("stage").jsonPrimitive.content shouldBe "FINISHED" }
        val runId = RunId(out.getValue("runId").jsonPrimitive.content)
        return evidence { store ->
            // Proof that the run wrote to the site and got to its last step: a run that did nothing harms nothing.
            withClue("$out") { site.written().any { "Pətək yoxlaması" in it.title } shouldBe true }
            store.steps(runId).map { it.scenarioStep } shouldContain LAST_STEP
            val steps =
                store
                    .steps(
                        runId,
                    ).filter { it.status == StepStatus.FAILED && it.detail != null }
                    .map { "${it.scenarioStep} ${it.detail}" }
            val checks = store.assertions(runId).filter { it.verdict == Verdict.FAILED }.map { "${it.scenarioStep} ${it.type}: ${it.note}" }
            // A step's own trace repeats its failure without the reason in front.
            (steps.filter { REASON.containsMatchIn(it) } + checks).toSet()
        }
    }

    private suspend fun <T> evidence(block: suspend (SqliteEvidenceStore) -> T): T =
        SqliteDatabase.open(dir.resolve("evidence/petek.db")).use { db -> block(SqliteEvidenceStore(db)) }

    /** The machine the run's capacity is measured on: the same for the CLI and the run, whatever runs the test. */
    private val machine = HostResourceProbe { HostResources(64L shl 30, 32L shl 30, 32) }

    private fun runtime(): CliRuntime =
        CliRuntime(
            environment = { emptyMap() },
            workingDirectory = dir,
            identitySecrets = IdentitySecretSource { error("the configuration names its secret") },
            containers = { config ->
                AppContainer(config, AppOverrides(llm = driver.client, monitor = NoOpMonitorView, hostResources = machine))
            },
            configureLogging = {},
            observationWindow = Duration.ZERO,
            panelContainers = { config, overrides -> AppContainer(config, overrides.copy(llm = driver.client)) },
            openInBrowser = { false },
            home = dir.resolve("petek-home"),
            hostResources = machine,
        )

    private companion object {
        const val WIDE = 250
        const val LAST_STEP = "login-submit-wrong-login"
        val REASON = Regex("""^\S+ [a-z_]+: """)

        /** Of [BoardBug]; not found yet: a lost change of an own record (no draft changes one) and a search without effect. */
        val FOUND = setOf(BoardBug.SAVED_TWICE, BoardBug.EMPTY_ACCEPTED, BoardBug.ANY_PASSWORD, BoardBug.DEAD_LINK)

        /** A record everybody may open is called a hole in the site's permissions. */
        val FALSE_ALARMS = setOf("item-submit-direct-url access_not_refused")
    }
}
