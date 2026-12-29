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

import az.petek.reporting.domain.FailedAgentRow
import az.petek.reporting.domain.NotReachedRow
import az.petek.reporting.domain.PageSpeedRow
import az.petek.reporting.domain.RollCall
import az.petek.reporting.domain.ScreenChangeRow
import az.petek.reporting.domain.StepRow
import az.petek.reporting.domain.UncoveredRow
import io.kotest.matchers.paths.shouldExist
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class HtmlReportWriterTest {
    @TempDir
    lateinit var root: Path

    private val writer = HtmlReportWriter()

    /** The page's text with tags removed and whitespace collapsed, as a reader would see it. */
    private fun visibleText(html: String): String =
        html
            .substringAfter("<body>")
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ")

    @Test
    fun `writes index html into the report directory and creates it when missing`() {
        val directory = root.resolve("run_test").resolve("report")

        val file = writer.write(SampleReport.model(), directory)

        file shouldBe directory.resolve("index.html")
        file.shouldExist()
        Files.readString(file) shouldBe writer.render(SampleReport.model())
    }

    @Test
    fun `the page is a self-contained Azerbaijani document with light and dark themes`() {
        val html = writer.render(SampleReport.model())

        html shouldStartWith "<!DOCTYPE html>\n<html lang=\"az\">"
        html shouldContain "<meta charset=\"utf-8\">"
        html shouldContain "<title>Pətək hesabatı: portal-core</title>"
        html shouldContain "@media (prefers-color-scheme: dark)"
        html shouldContain "color-scheme: light dark"
        html shouldNotContain "<script"
        html shouldNotContain "<link"
        html shouldNotContain "src=\"http"
    }

    @Test
    fun `the header offers the report as a PDF beside it, and the page prints on light paper without it`() {
        val html = writer.render(SampleReport.model())

        html shouldContain "<p class=\"actions no-print\"><a href=\"report.pdf\" download=\"petek-run_test.pdf\">PDF yüklə</a></p>"
        html shouldContain "@media print"
        html shouldContain ".no-print { display: none; }"
        writer.render(SampleReport.model(), pdfLink = false) shouldNotContain "report.pdf"
    }

    @Test
    fun `the pages' own timing gets its section only when the run timed pages`() {
        val timed =
            SampleReport.model().copy(
                pageSpeed = listOf(PageSpeedRow("/elanlar", "phone", 3, 90, 300, 1_100, 1_400, 0.02)),
            )

        writer.render(timed).let {
            it shouldContain "<h2>Səhifə sürəti</h2>"
            it shouldContain "/elanlar (phone)"
            it shouldContain "1400 ms"
        }
        writer.render(SampleReport.model()) shouldNotContain "Səhifə sürəti"
    }

    @Test
    fun `screen changes are shown under the page speed, named as an estimate`() {
        val changed = SampleReport.model().copy(screenChanges = listOf(ScreenChangeRow("/orders", 2, 3, 600)))

        listOf(writer.render(changed), MarkdownReportWriter().render(changed)).forEach {
            it shouldContain "Səhifə sürəti"
            it shouldContain "Ekran keçidləri"
            it shouldContain "/orders"
            it shouldContain "600 ms"
        }
    }

    @Test
    fun `campaign-end db checks get their own section only when the run had them`() {
        val model = SampleReport.model()
        val failed = StepRow("db_check:five people", null, null, "SYSTEM", "FAILED", 40, "row 1: n is 2, expected 5", null)

        val text = visibleText(writer.render(model.copy(steps = model.steps + failed)))

        text shouldContain "Baza yoxlamaları (1)"
        text shouldContain "five people"
        text shouldContain "row 1: n is 2, expected 5"
        writer.render(model) shouldNotContain "Baza yoxlamaları"
    }

    @Test
    fun `every section has its Azerbaijani title`() {
        val headings = Regex("<h2>(.*?)</h2>").findAll(writer.render(SampleReport.model())).map { it.groupValues[1] }.toList()

        headings shouldBe
            listOf(
                "Xülasə",
                "Tapıntılar (2)",
                "Addımlar (3)",
                "Real-time gecikmə",
                "Stabillik",
                "Testerlərin yoxlaması",
                "Uğursuz agentlər (1)",
                "İstifadə: token və xərc",
            )
    }

    @Test
    fun `summary tiles carry the key numbers`() {
        val text = visibleText(writer.render(SampleReport.model()))

        text shouldContain "Keçən addımlar 57"
        text shouldContain "Keçməyən addımlar 3"
        text shouldContain "Assertlər 88 / 4 / 2 keçdi / keçmədi / ötürüldü"
        text shouldContain "Tapıntılar 2"
        text shouldContain "Testerlər 30"
        text shouldContain "Müddət 4 dəq 05 san"
        text shouldContain "Tokenlər 1 325 179 giriş 1 234 567 · keşdən 1 600 · çıxış 89 012"
        text shouldContain "Xərc $0.0420"
        text shouldContain "Real-time SSE, POLLING"
        text shouldContain "Nəticə: keçmədi"
        text shouldContain "Təkrar qrupu: grp_1 (#2)"
    }

    @Test
    fun `findings show A B C side by side with screenshot thumbnails`() {
        val html = writer.render(SampleReport.model())
        val text = visibleText(html)

        text shouldContain "Çatdırılma / UI xətası 1. read_announce · a17"
        text shouldContain "A · göndərən — B · alan Sabah 10:00 ümumi iclas -&gt; (none) C · oracle published -&gt; published"
        text shouldContain "Backend xətası 2. join · Vəli Həsənov (a07)"
        text shouldContain "C · oracle no e-mail sent"
        html shouldContain
            "<a href=\"../a01/0001-screenshot.png\"><img alt=\"screenshot 0001-screenshot.png\" src=\"../a01/0001-screenshot.png\""
        html shouldContain "<a href=\"../a17/0002-oracle.json\"><span class=\"file\">0002-oracle.json</span></a>"
    }

    @Test
    fun `the step latency stability failed agent and usage tables carry their numbers`() {
        val text = visibleText(writer.render(SampleReport.model()))

        text shouldContain "announce Əli Məmmədov (a01) do keçdi 4,2 san —"
        text shouldContain "join Vəli Həsənov (a07) run keçmədi 1 dəq 01 san mail_timeout: no e-mail —"
        text shouldContain "announcement_created #42 29 28 812 ms 1450 ms 2210 ms a17"
        text shouldContain "a02 640 ms a17 çatmadı"
        text shouldContain "announce 3 3 100% sabit"
        text shouldContain "read_announce 3 2 67% flaky"
        text shouldContain "a07 Vəli Həsənov join mail_timeout"
        text shouldContain "a01 1 000 000 80 000 1 500 12 $0.0400"
        text shouldContain "Cəmi 1 234 567 89 012 1 600 16 $0.0420"
    }

    @Test
    fun `what the explorer noticed stands apart from the findings, and the findings say whose they are`() {
        val model = SampleReport.model().copy(explorerNotes = listOf("Səhifə (/<a>): 404"))

        val text = visibleText(writer.render(model))
        val markdown = MarkdownReportWriter().render(model)

        text shouldContain "Kəşfiyyatçının gördükləri (1)"
        text shouldContain "Səhifə (/&lt;a&gt;): 404"
        markdown shouldContain "## Kəşfiyyatçının gördükləri (1)"
        visibleText(writer.render(SampleReport.model())) shouldNotContain "Kəşfiyyatçının"
        ReportFormat.findingsByShelf(emptyList()) shouldBe null
        val shelves = ReportFormat.findingsByShelf(model.findings)
        if (shelves != null) text shouldContain shelves
    }

    @Test
    fun `the summary names what the scenario left unchecked, and says nothing of it when nothing was left out`() {
        val model =
            SampleReport.model().copy(
                coverage = listOf("The explorer never saw the site as manager: <its pages> were not explored."),
            )

        val text = visibleText(writer.render(model))

        text shouldContain "Bu ssenarinin yoxlamadıqları (1):"
        // Escaped as any text of the page: a line is data, never markup.
        text shouldContain "The explorer never saw the site as manager: &lt;its pages&gt; were not explored."
        visibleText(writer.render(SampleReport.model())) shouldNotContain "yoxlamadıqları"
        MarkdownReportWriter().render(model) shouldContain "- The explorer never saw the site as manager"
        CustomerSummaryWriter().render(model) shouldContain "Bu test hər şeyi əhatə etmir: ssenari 1 şeyi yoxlamadı"
        CustomerSummaryWriter(english = true).render(model) shouldContain "its scenario left 1 things unchecked"
    }

    @Test
    fun `the stability section is left out for a single run`() {
        writer.render(SampleReport.model(stability = null)) shouldNotContain "Stabillik"
    }

    @Test
    fun `links with a scheme are never written`() {
        writer.render(SampleReport.model()) shouldNotContain "javascript"
    }

    @Test
    fun `absolute network and backslash links are never written`() {
        val model = SampleReport.model()
        val odd =
            model.copy(
                artifactLinks =
                    model.artifactLinks +
                        mapOf("art_1" to "\\\\attacker\\share\\x.png", "art_2" to "//attacker/x.json", "art_evil" to "/etc/passwd"),
            )

        val html = writer.render(odd)

        html shouldNotContain "attacker"
        html shouldNotContain "/etc/passwd"
    }

    @Test
    fun `a refusal the forbidden step expected is shown as refused not as stuck`() {
        val model = SampleReport.model()
        val refused = StepRow("forbidden", "a12", null, "DO", "BLOCKED", 3_000, "permission_denied: no approve button", null)

        val html = writer.render(model.copy(steps = model.steps + refused))

        html shouldContain "<span class=\"pill muted\">icazə verilmədi</span>"
        html shouldContain "<span class=\"pill bad\">ilişdi</span>"
    }

    @Test
    fun `an actor that lost a race gets a muted pill of its own`() {
        val model = SampleReport.model()
        val lost = StepRow("race", "a03", null, "DO", "FAILED", 1_000, "problem_reported: already decided", null, lostRace = true)

        val html = writer.render(model.copy(steps = listOf(lost)))

        html shouldContain "<td><span class=\"pill muted\">yarışı uduzdu</span></td>"
    }

    @Test
    fun `rewriting the page replaces it and leaves no temporary file behind`() {
        val directory = root.resolve("report")
        writer.write(SampleReport.model(campaignName = "first"), directory)

        writer.write(SampleReport.model(campaignName = "second"), directory)

        Files.readString(directory.resolve("index.html")) shouldContain "Pətək hesabatı: second"
        Files.list(directory).use { files -> files.map { it.fileName.toString() }.toList() } shouldBe listOf("index.html")
    }

    @Test
    fun `script tags in any data are escaped`() {
        val script = SampleReport.SCRIPT
        val html =
            writer.render(
                SampleReport.model(
                    stepDetail = script,
                    note = "note $script",
                    agentName = script,
                    campaignName = script,
                ),
            )

        html shouldNotContain "<script"
        html shouldContain "&lt;script&gt;alert('x')&lt;/script&gt;"
        // Step detail, finding note, agent name, and the campaign name in <title> and <h1>.
        Regex("&lt;script&gt;").findAll(html).count() shouldBe 5
    }

    @Test
    fun `attribute values are escaped too`() {
        val model = SampleReport.model()
        val quoted = model.copy(artifactLinks = model.artifactLinks + ("art_1" to "../a01/x\" onerror=\"alert(1).png"))

        val html = writer.render(quoted)

        html shouldNotContain "\" onerror=\""
        html shouldContain "x&quot; onerror=&quot;alert(1).png"
    }

    @Test
    fun `the roll call names every tester left out and why, and never claims everyone finished`() {
        val model =
            SampleReport.model().copy(
                failedAgents = emptyList(),
                rollCall =
                    RollCall(
                        planned = listOf("a01", "a02", "a03", "a04"),
                        acted = listOf("a01", "a02"),
                        notReached =
                            listOf(
                                NotReachedRow("a02", "Vəli Həsənov", "read", "run_aborted", "time budget of 2m used up"),
                                NotReachedRow("a03", "Sahil Quliyev", "read", "run_aborted", "time budget of 2m used up"),
                            ),
                        uncovered = listOf(UncoveredRow("second_manager", "no tester matched 'manager[n=2]' in the run")),
                        abortReason = "time budget of 2m used up",
                        overCapacity = "over_capacity: 4 testers at once (4 in the run); this machine is advised for up to 2 at once",
                        otherOrigins = listOf("https://api.example.test"),
                        recorded = true,
                    ),
            )

        val text = visibleText(writer.render(model))

        text shouldContain "Testerlərin yoxlaması"
        text shouldContain "Planlanan: 4 tester · İşləyən: 2 · Bütün addımlarını bitirən: 1"
        text shouldContain "a02, a03"
        text shouldContain "run dayandırıldı: time budget of 2m used up"
        text shouldContain "second_manager"
        text shouldContain "Run vaxtından əvvəl dayandı: time budget of 2m used up"
        text shouldContain "Eyni anda 4 tester işlədi (run-da 4), bu maşın isə ən çox 2 üçün tövsiyə olunur"
        text shouldContain "a04"
        text shouldContain "başqa ünvanlara da sorğu göndərir: https://api.example.test."
        text shouldNotContain "Bütün agentlər addımlarını tamamladı."
        text shouldContain "Uğursuz agent yoxdur."
    }

    @Test
    fun `a roll call that was never closed says nobody knows who is missing, never that everyone finished`() {
        val model =
            SampleReport.model().copy(
                failedAgents = emptyList(),
                rollCall = RollCall(planned = listOf("a01", "a02"), acted = listOf("a01", "a02")),
            )

        val text = visibleText(writer.render(model))

        text shouldContain "kimin hansı addıma çatmadığı bilinmir"
        text shouldNotContain "Bütün addımlarını bitirən"
        text shouldNotContain "Hər planlanan tester ona verilən bütün addımlara çatdı."
        text shouldNotContain "Bütün agentlər addımlarını tamamladı."
    }

    @Test
    fun `empty sections say so instead of printing empty tables`() {
        val empty =
            SampleReport.model().copy(
                rollCall = RollCall(planned = listOf("a01"), acted = listOf("a01"), recorded = true),
                steps = emptyList(),
                latency = emptyList(),
                findings = emptyList(),
                failedAgents = emptyList(),
                stability = emptyList(),
            )

        val text = visibleText(writer.render(empty))

        listOf(
            "Tapıntı yoxdur: bütün mənbələr uyğun gəlir.",
            "Addım qeydə alınmayıb.",
            "Real-time hadisəsi olmayıb.",
            "Təkrar qrupunda addım yoxdur.",
            "Bütün agentlər addımlarını tamamladı.",
        ).forEach { text shouldContain it }
    }

    @Test
    fun `a site's failed check is listed apart from the failed agents`() {
        val site = FailedAgentRow("a03", "Sahil Quliyev", "admin-pages", "unhealthy_page, /company is too wide", site = true)

        val only = visibleText(writer.render(SampleReport.model().copy(failedAgents = listOf(site))))
        val none = visibleText(writer.render(SampleReport.model()))

        only shouldContain "Uğursuz agentlər (0)"
        only shouldContain "Saytın keçməyən yoxlamaları (1)"
        only shouldContain "Sahil Quliyev (a03)"
        none shouldContain "Uğursuz agentlər (1)"
        none shouldNotContain "Saytın keçməyən yoxlamaları"
    }
}
