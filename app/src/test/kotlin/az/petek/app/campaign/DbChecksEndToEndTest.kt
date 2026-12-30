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

import az.petek.app.config.ConfigLoader
import az.petek.app.config.IdentitySecretSource
import az.petek.app.di.AppContainer
import az.petek.app.di.AppOverrides
import az.petek.app.testing.CliHarness.Companion.done
import az.petek.app.testing.Machines
import az.petek.app.testing.scriptedLlm
import az.petek.evidence.domain.ArtifactType
import az.petek.evidence.domain.StepStatus
import az.petek.evidence.domain.Verdict
import az.petek.faketarget.notes.FakeNotesServer
import az.petek.orchestration.domain.RunOptions
import az.petek.orchestration.domain.RunOutcome
import az.petek.orchestration.infrastructure.NoOpMonitorView
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.io.path.readText

/**
 * `db` checks in a real run: real Chromium on the notes fake site, the production object graph, and the owner's
 * "database" as a SQLite file named by `PETEK_SQL_URL_PEOPLE`. Each tester's own check binds that tester's e-mail; the
 * run's `db_checks` are made once at the end; the evidence is `NNNN-db.json` and the JUnit file has a case per check.
 */
@Tag("e2e")
class DbChecksEndToEndTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `a tester's db check, the run's db_checks, their evidence files and JUnit cases`() =
        runBlocking<Unit> {
            FakeNotesServer(emptySet()).start().use { site ->
                val database = dir.resolve("people.db")
                DriverManager.getConnection("jdbc:sqlite:$database").use { connection ->
                    connection.createStatement().use {
                        it.execute("create table people (email text, status text, password_hash text)")
                        it.execute(
                            "insert into people values ('x@test.example', 'ACTIVE', 'hash-x'), ('y@test.example', 'ACTIVE', 'hash-y')",
                        )
                    }
                }
                val env =
                    dir.resolve("notes.env").also {
                        Files.writeString(
                            it,
                            """
                            PETEK_TARGET=${site.baseUrl}
                            PETEK_ORACLE=none
                            PETEK_MAILPIT_URL=http://127.0.0.1:9
                            PETEK_IDENTITY_SECRET=db-checks-e2e-secret
                            PETEK_BROWSER_HEADLESS=true
                            PETEK_EVIDENCE_DIR=evidence
                            PETEK_SQL_URL_PEOPLE=jdbc:sqlite:$database
                            """.trimIndent() + "\n",
                        )
                    }
                val config = ConfigLoader(emptyMap(), dir, IdentitySecretSource { error("the test names its secret") }).load(env)
                val campaignFile = dir.resolve("notes.yaml").also { Files.writeString(it, CAMPAIGN) }

                AppContainer(
                    config,
                    AppOverrides(
                        llm =
                            scriptedLlm {
                                done()
                            },
                        monitor = NoOpMonitorView,
                        hostResources = Machines.ROOMY,
                    ),
                ).use { container ->
                    val campaign = container.campaigns.execute(campaignFile, container.knownRunFunctions)
                    val summary = container.campaignRunner(headless = true).run(campaign, RunOptions())

                    summary.outcome shouldBe RunOutcome.FAILED
                    val assertions = container.evidenceQuery.assertions(summary.runId).filter { it.type == "db" }
                    val perTester = assertions.filter { it.agentId != null }
                    perTester.map { it.verdict } shouldBe List(2) { Verdict.PASSED }
                    val steps = container.evidenceQuery.steps(summary.runId)
                    steps.filter { it.scenarioStep.startsWith("db_check:") }.map { it.scenarioStep to it.status } shouldContainExactly
                        listOf("db_check:two people" to StepStatus.PASSED, "db_check:five people" to StepStatus.FAILED)
                    val failed = assertions.single { it.scenarioStep == "db_check:five people" }
                    failed.note.orEmpty() shouldContain "row 1: n is \"2\", expected \"5\""

                    val files = container.evidenceQuery.artifacts(summary.runId).filter { it.type == ArtifactType.DB }
                    files.size shouldBe 4
                    files.forEach { it.relativePath shouldContain "-db.json" }
                    val evidenceRoot = dir.resolve("evidence")
                    val ownCheck =
                        files.map { evidenceRoot.resolve(it.relativePath).readText() }.first {
                            "\"PASSED\"" in it &&
                                ":email" in it
                        }
                    ownCheck shouldNotContain "hash-x"
                    val document = Json.parseToJsonElement(ownCheck).jsonObject
                    document["source"]!!.jsonPrimitive.content shouldBe "people"
                    document["query"]!!.jsonPrimitive.content shouldContain "where email = ?"
                    document["rows"]!!
                        .jsonArray
                        .single()
                        .jsonObject["password_hash"]!!
                        .jsonPrimitive.content shouldBe "***"

                    val junit = Path.of(summary.reportDirectory!!).resolve("junit.xml").readText()
                    junit shouldContain "notes-db.db_check:two people"
                    junit shouldContain "notes-db.db_check:five people"
                    junit shouldContain "row 1: n is &quot;2&quot;, expected &quot;5&quot;"
                }
            }
        }

    private companion object {
        val CAMPAIGN =
            """
            campaign:
              name: notes-db
              target: http://127.0.0.1:8080
              tenant: none
              testers: 2
              seed: 21
              roles: {writer: 2}
              registration: {self: 2}
              budget: {max_steps_per_agent: 5, max_minutes: 3}
            setup:
              - id: gates
                actor: writer[*]
                run: register_and_login
            steps:
              - id: saved
                actor: writer[*]
                assert:
                  - db:
                      source: people
                      query: "select :email as email, status, password_hash from people where email = :owner or email = :email limit 1"
                      params: {email: "{self.email}", owner: "x@test.example"}
                      expect: {rows: 1, equals: {status: ACTIVE}}
            db_checks:
              - name: two people
                source: people
                query: "select count(*) as n from people where status = 'ACTIVE'"
                expect: {equals: {n: 2}}
              - name: five people
                source: people
                query: "select count(*) as n from people"
                expect: {equals: {n: 5}}
            """.trimIndent() + "\n"
    }
}
