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

package az.petek.reporting.infrastructure

import az.petek.core.ids.AgentId
import az.petek.evidence.domain.FindingClass
import az.petek.evidence.domain.FindingRecord
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepStatus
import az.petek.evidence.testing.InMemoryArtifactStore
import az.petek.evidence.testing.InMemoryEvidence
import az.petek.reporting.ReportTestData
import az.petek.reporting.ReportTestData.step
import az.petek.reporting.application.BuildReportUseCase
import az.petek.reporting.domain.AgentDirectory
import az.petek.reporting.domain.Shelf
import az.petek.reporting.domain.StepRow
import az.petek.reporting.domain.causeTally
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import javax.xml.parsers.DocumentBuilderFactory

class CiReportWritersTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `JUnit XML has one case per step row, failures and skips, and is well-formed`() {
        val xml = JUnitReportWriter().render(SampleReport.model())

        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
        val suite = document.getElementsByTagName("testsuite").item(0)
        suite.attributes.getNamedItem("tests").nodeValue shouldBe "3"
        suite.attributes.getNamedItem("failures").nodeValue shouldBe "1"
        suite.attributes.getNamedItem("skipped").nodeValue shouldBe "1"
        document.getElementsByTagName("failure").item(0).textContent shouldBe "mail_timeout: no e-mail"
        xml shouldContain "name=\"join · Vəli Həsənov (a07)\""
        xml shouldContain "<property name=\"workspace_id\" value=\"local\"/>"
    }

    @Test
    fun `JUnit XML has one case per tester and step, however many actions the step took`() {
        val base = SampleReport.model()
        val model =
            base.copy(
                steps =
                    base.steps +
                        listOf(
                            // The agent's own actions inside the a07 `join` step: one passed, one failed with it.
                            StepRow("join", "a07", "Vəli Həsənov", "RUN", "PASSED", 2_000, "opened /join", null),
                            StepRow("join", "a07", "Vəli Həsənov", "RUN", "FAILED", 3_000, "mail_timeout: inbox empty", null),
                        ),
            )

        val xml = JUnitReportWriter().render(model)

        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
        val suite = document.getElementsByTagName("testsuite").item(0)
        suite.attributes.getNamedItem("tests").nodeValue shouldBe "3"
        suite.attributes.getNamedItem("failures").nodeValue shouldBe "1"
        val failure = document.getElementsByTagName("failure").item(0)
        // The step's own record (the longest) names the failure; the body keeps every failed action's detail.
        failure.attributes.getNamedItem("message").nodeValue shouldBe "mail_timeout: no e-mail"
        failure.textContent shouldBe "mail_timeout: no e-mail\nmail_timeout: inbox empty"
        xml.split("name=\"join · Vəli Həsənov (a07)\"").size shouldBe 2
        xml shouldContain "classname=\"${base.run.campaignName}.join\" name=\"join · Vəli Həsənov (a07)\" time=\"61.0\""
    }

    @Test
    fun `an action that passed is a passed case although a call inside it failed, and a failed one is one failure`() =
        runTest {
            val evidence = InMemoryEvidence()
            evidence.create(ReportTestData.run())
            val task = "do: Assign the ticket"
            listOf(
                step(
                    "assign",
                    "a02",
                    StepStatus.ERROR,
                    detail = "ERROR: option \"HR\" not found",
                    action = "select",
                    stepId = "s1",
                    correlation = "c2",
                ),
                step("assign", "a02", StepStatus.PASSED, detail = "assigned", action = task, stepId = "s2", correlation = "c2"),
                step("assign", "a03", StepStatus.ERROR, detail = "ERROR: gone", action = "click [3]", stepId = "s3", correlation = "c3"),
                step(
                    "assign",
                    "a03",
                    StepStatus.FAILED,
                    detail = "problem_reported: no button",
                    action = task,
                    stepId = "s4",
                    correlation = "c3",
                ),
            ).forEach { evidence.step(it) }
            val model =
                BuildReportUseCase(evidence, evidence, InMemoryArtifactStore(Path.of("/evidence")), AgentDirectory { emptyMap() })
                    .build(ReportTestData.RUN_ID)

            val xml = JUnitReportWriter().render(model)

            val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
            val suite = document.getElementsByTagName("testsuite").item(0)
            suite.attributes.getNamedItem("tests").nodeValue shouldBe "2"
            suite.attributes.getNamedItem("failures").nodeValue shouldBe "1"
            document.getElementsByTagName("system-out").item(0).textContent shouldBe
                "Went wrong inside, and the step went on: ERROR: option \"HR\" not found"
            val failure = document.getElementsByTagName("failure").item(0)
            failure.attributes.getNamedItem("message").nodeValue shouldBe "problem_reported: no button"
            failure.textContent shouldBe "problem_reported: no button\nERROR: gone"
            // One failed action is one failure, however many of its calls failed with it.
            causeTally(model.steps).line() shouldBe "sayt 0 · agent 1 · mühit 0"
        }

    @Test
    fun `an action that could not judge is a skipped case with its own words, whatever its calls did`() =
        runTest {
            val evidence = InMemoryEvidence()
            evidence.create(ReportTestData.run())
            val why = "could not judge the form: no list shows what was sent"
            listOf(
                step("trial", "a02", action = "form_trials: open /pay", kind = StepKind.RUN, stepId = "s1", correlation = "c2"),
                step(
                    "trial",
                    "a02",
                    StepStatus.SKIPPED,
                    kind = StepKind.RUN,
                    detail = why,
                    action = "run form_trials",
                    stepId = "s2",
                    correlation = "c2",
                ),
            ).forEach { evidence.step(it) }
            val model =
                BuildReportUseCase(evidence, evidence, InMemoryArtifactStore(Path.of("/evidence")), AgentDirectory { emptyMap() })
                    .build(ReportTestData.RUN_ID)

            val xml = JUnitReportWriter().render(model)

            val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
            val suite = document.getElementsByTagName("testsuite").item(0)
            suite.attributes.getNamedItem("skipped").nodeValue shouldBe "1"
            document
                .getElementsByTagName("skipped")
                .item(0)
                .attributes
                .getNamedItem("message")
                .nodeValue shouldBe why
        }

    @Test
    fun `each db check is its own JUnit case, failed with its difference`() {
        val base = SampleReport.model()
        val model =
            base.copy(
                steps =
                    base.steps +
                        listOf(
                            StepRow("db_check:all active", null, null, "SYSTEM", "PASSED", 40, "all active: PASSED", null),
                            StepRow(
                                "db_check:manager",
                                null,
                                null,
                                "SYSTEM",
                                "FAILED",
                                30,
                                "manager: FAILED (row 1: email is \"x\")",
                                null,
                            ),
                        ),
            )

        val xml = JUnitReportWriter().render(model)

        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
        val suite = document.getElementsByTagName("testsuite").item(0)
        suite.attributes.getNamedItem("tests").nodeValue shouldBe "5"
        suite.attributes.getNamedItem("failures").nodeValue shouldBe "2"
        xml shouldContain "classname=\"${base.run.campaignName}.db_check:all active\""
        xml shouldContain "<failure message=\"manager: FAILED (row 1: email is &quot;x&quot;)\""
    }

    @Test
    fun `SARIF has one result per finding with its class, tier, sources and a safe evidence location`() {
        val sarif = Json.parseToJsonElement(SarifReportWriter().render(SampleReport.model())).jsonObject

        sarif["version"]!!.jsonPrimitive.content shouldBe "2.1.0"
        val run = sarif["runs"]!!.jsonArray.single().jsonObject
        val results = run["results"] as JsonArray
        results.size shouldBe 2
        val first = results[0].jsonObject
        first["ruleId"]!!.jsonPrimitive.content shouldBe "DELIVERY_UI"
        first["level"]!!.jsonPrimitive.content shouldBe "error"
        first["properties"]!!.jsonObject["evidenceTier"]!!.jsonPrimitive.content shouldBe "UI_NETWORK"
        first["properties"]!!.jsonObject["b"]!!.jsonPrimitive.content shouldBe "Sabah 10:00 ümumi iclas -> (none)"
        val location = first["locations"]!!.jsonArray.single().jsonObject
        location["physicalLocation"]!!
            .jsonObject["artifactLocation"]!!
            .jsonObject["uri"]!!
            .jsonPrimitive.content shouldBe
            "../a01/0001-screenshot.png"
        SarifReportWriter().render(SampleReport.model()) shouldNotContain "javascript:"
    }

    @Test
    fun `two messages one tester met in a step are two SARIF results a tool can tell apart`() {
        val base = SampleReport.model()
        val messages =
            listOf("GET /api/news -> 500", "GET /api/me -> 403").mapIndexed { index, request ->
                ReportTestData.finding(
                    "fnd_m$index",
                    "pages",
                    "a01",
                    FindingClass.SITE_CHECK,
                    a = null,
                    b = "unhealthy_page: 1 problem(s): request failed on 2 pages (/a, /b): $request",
                    c = null,
                    note = "The site failed a check.",
                )
            }

        fun prints(findings: List<FindingRecord>): List<String> {
            val sarif = Json.parseToJsonElement(SarifReportWriter().render(base.copy(findings = findings))).jsonObject
            val results = sarif["runs"]!!.jsonArray.single().jsonObject["results"] as JsonArray
            return results.map {
                it.jsonObject["partialFingerprints"]!!
                    .jsonObject["petekFinding/v1"]!!
                    .jsonPrimitive.content
            }
        }

        val prints = prints(messages)
        prints.distinct().size shouldBe 2
        // The same ones in the next run, met in another order, on another page or alone.
        prints(messages.reversed()) shouldBe prints.reversed()
        prints(listOf(messages[1].copy(b = "unhealthy_page: 1 problem(s): /c (phone): request failed: GET /api/me -> 403"))) shouldBe
            listOf(prints[1])
        // Nor does it matter who met it first, and in which step.
        prints(listOf(messages[1].copy(agentId = AgentId("a07"), scenarioStep = "home"))) shouldBe listOf(prints[1])
    }

    @Test
    fun `checks that could not decide are a JUnit property, a SARIF note and a tool gap in every summary`() {
        val base = SampleReport.model()
        val undecided =
            ReportTestData.finding(
                "fnd_3",
                "race",
                null,
                FindingClass.INCONCLUSIVE,
                a = "exactly one of 2 actors succeeds -> a02 no matching request; a03 no matching request",
                b = null,
                c = null,
                note = "The check ran but its evidence could not decide it.",
            )
        val model =
            base.copy(summary = base.summary.copy(assertionsInconclusive = 2), findings = base.findings + undecided)

        JUnitReportWriter().render(model) shouldContain "<property name=\"inconclusive\" value=\"2\"/>"
        val results =
            Json
                .parseToJsonElement(
                    SarifReportWriter().render(model),
                ).jsonObject["runs"]!!
                .jsonArray
                .single()
                .jsonObject["results"] as JsonArray
        results
            .last()
            .jsonObject["ruleId"]!!
            .jsonPrimitive.content shouldBe "INCONCLUSIVE"
        results
            .last()
            .jsonObject["level"]!!
            .jsonPrimitive.content shouldBe "note"
        MarkdownReportWriter().render(model) shouldContain "2 sübutu yetərli olmayan"
        HtmlReportWriter().render(model) shouldContain "Sübut yetərli deyil"
        Shelf.of(undecided) shouldBe Shelf.TOOL_GAP
    }

    @Test
    fun `both files are written next to the other report formats`() {
        val directory = root.resolve("report")

        JUnitReportWriter().write(SampleReport.model(), directory) shouldBe directory.resolve("junit.xml")
        SarifReportWriter().write(SampleReport.model(), directory) shouldBe directory.resolve("findings.sarif")
    }

    @Test
    fun `the shareable page embeds the run's screenshots and names the AI and the evidence tiers`() {
        val directory = root.resolve("run_test").resolve("report")
        val screenshot = root.resolve("run_test/a01/0001-screenshot.png")
        java.nio.file.Files
            .createDirectories(screenshot.parent)
        java.nio.file.Files
            .write(screenshot, byteArrayOf(-119, 80, 78, 71))

        val html = ShareableHtmlReportWriter("codex-cli", "model-1").render(SampleReport.model(), directory)

        html shouldContain "src=\"data:image/png;base64,iVBORw==\""
        html shouldNotContain "src=\"../a01/0001-screenshot.png\""
        html shouldContain "<li>AI: codex-cli · model-1</li>"
        html shouldContain "Sübut səviyyələri: Ekran / şəbəkə sübutu: 2"
        // Sent around on its own: no PDF lies beside it.
        html shouldNotContain "report.pdf"
    }

    @Test
    fun `the shareable page embeds only the pictures of what went wrong, unless all are asked for`() {
        val directory = root.resolve("run_test").resolve("report")
        listOf("a01/0001-screenshot.png", "a02/0005-screenshot.jpg").forEach { name ->
            val file = root.resolve("run_test/$name")
            java.nio.file.Files
                .createDirectories(file.parent)
            java.nio.file.Files
                .write(file, byteArrayOf(-119, 80, 78, 71))
        }
        val base = SampleReport.model()
        val model =
            base.copy(
                steps = base.steps + StepRow("announce", "a02", null, "DO", "PASSED", 1_000, "ok", "art_9"),
                artifactLinks = base.artifactLinks + ("art_9" to "../a02/0005-screenshot.jpg"),
            )

        val html = ShareableHtmlReportWriter("codex-cli", "model-1").render(model, directory)
        val full = ShareableHtmlReportWriter("codex-cli", "model-1", allImages = true).render(model, directory)

        html shouldContain "src=\"data:image/png;base64,iVBORw==\""
        html shouldNotContain "data:image/jpeg"
        html shouldNotContain "src=\"../a02/0005-screenshot.jpg\""
        html shouldContain "0005-screenshot.jpg"
        full shouldContain "data:image/jpeg;base64,iVBORw=="
    }

    @Test
    fun `the customer page says in short sentences what was found, on the three shelves, in the owner's language`() {
        val az = CustomerSummaryWriter().render(SampleReport.model())
        val en = CustomerSummaryWriter(english = true).render(SampleReport.model())

        az shouldContain "Pətək https://staging.portal.test saytını 30 testerlə 4 dəq 05 san ərzində yoxladı."
        az shouldContain "2 problem tapıldı"
        az shouldContain "Saytda düzəldilməli (2)"
        az shouldContain "„read_announce“ addımında dəyişiklik saxlanıldı, amma istifadəçilər onu ekranda görmədi."
        az shouldContain "<a href=\"index.html\">"
        en shouldContain "To fix on the site (2)"
        en shouldContain "In step &quot;join&quot; the site did not store the change correctly"
        az shouldNotContain "<script"
    }

    @Test
    fun `a site check says what it saw, once, with how many testers saw it`() {
        val seen =
            listOf("a01", "a02", "a03").mapIndexed { i, agent ->
                ReportTestData.finding(
                    "fnd_m$i",
                    "mobile",
                    agent,
                    FindingClass.SITE_CHECK,
                    b = "unhealthy_page: 1 problem(s): / is 12 px wider than a 375px screen",
                    c = null,
                    note = "The site failed a check that code made on what the browser saw (unhealthy_page).",
                )
            }
        val model = SampleReport.model().copy(findings = seen)

        val az = CustomerSummaryWriter().render(model)
        val en = CustomerSummaryWriter(english = true).render(model)

        az shouldContain "1 problem tapıldı"
        az shouldContain "Saytda düzəldilməli (1)"
        az shouldContain "<li>/ səhifəsində: is 12 px wider than a 375px screen (3 tester gördü)</li>"
        en shouldContain "<li>On /: is 12 px wider than a 375px screen (seen by 3 testers)</li>"
    }
}
