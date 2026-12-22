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

import az.petek.app.cli.ComparisonTestData.comparison
import az.petek.app.cli.ComparisonTestData.result
import az.petek.reporting.domain.visual.VisualGate
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.Test
import java.nio.file.Path

/** What `petek compare` prints and its `--json` document, for a comparison with every part filled in. */
class CompareOutputTest {
    private val report = Path.of("/evidence/run_now/report")
    private val evidenceRoot = Path.of("/evidence")

    private fun JsonObject.text(key: String) = this[key]!!.jsonPrimitive.content

    private fun JsonObject.items(key: String) = this[key]!!.jsonArray.map { it.jsonObject }

    @Test
    fun `the text names both releases, every kind of step change, what got slower, the looks and the files`() {
        val lines = CompareOutput.text(result(report))

        lines.first() shouldBe "Comparing run_now (release v1.4.2) with run_base (release v1.4.1), scenario 'portal-core'."
        lines shouldContainAll
            listOf(
                "The scenario file changed between them: steps are matched by their ids.",
                "Worse: yes",
                "New failures (1): pay",
                "Fixed (1): menu",
                "Still failing (1): invite",
                "Not comparable (1): report",
                "Visual gate: report",
                "Written: ${report.resolve("compare-run_base.html")}",
                "Written: ${report.resolve("compare-run_base.md")}",
                "Pictures: ${report.resolve("visual")}",
            )
        val slower = lines.single { it.startsWith("Slower (3)") }
        slower shouldContain "signup"
        slower shouldContain "message.sent p95"
        slower shouldContain "/prices"
        lines.single { it.startsWith("Looks changed (1)") } shouldContain "/prices (phone, public-look)"
        lines.single { it.startsWith("Looks not comparable (1)") } shouldContain "/login (desktop, public-look)"
    }

    @Test
    fun `a comparison with nothing to report says so in every line, and no look lines without looks`() {
        val quiet =
            comparison(looks = emptyList()).copy(
                scenarioChanged = false,
                steps = emptyList(),
                deliveries = emptyList(),
                pages = emptyList(),
                current = ComparisonTestData.run(ComparisonTestData.NOW, release = null),
            )

        val lines = CompareOutput.text(result(report, quiet).copy(files = emptyList(), visualDirectory = null))

        lines shouldBe
            listOf(
                "Comparing run_now with run_base (release v1.4.1), scenario 'portal-core'.",
                "Worse: no",
                "New failures (0)",
                "Fixed (0)",
                "Still failing (0)",
                "Slower (0)",
                "Not comparable (0)",
            )
    }

    @Test
    fun `the json document carries steps, deliveries, pages and thresholds with their numbers`() {
        val document = CompareOutput.document(result(report), evidenceRoot)

        document.text("runId") shouldBe "run_now"
        document.text("release") shouldBe "v1.4.2"
        document.text("baseline") shouldBe "run_base"
        document.text("baselineRelease") shouldBe "v1.4.1"
        document.text("scenario") shouldBe "portal-core"
        document["scenarioChanged"]!!.jsonPrimitive.boolean shouldBe true
        document["regressed"]!!.jsonPrimitive.boolean shouldBe true
        document.items("steps").map { it.text("step") to it.text("change") } shouldContain ("pay" to "NEW_FAILURE")
        document.items("steps").single { it.text("step") == "signup" }.let {
            it["beforeMs"]!!.jsonPrimitive.long shouldBe 900
            it["afterMs"]!!.jsonPrimitive.long shouldBe 2_400
            it.text("speed") shouldBe "SLOWER"
        }
        document.items("steps").single { it.text("step") == "pay" }["speed"] shouldBe JsonNull
        document.items("deliveries").single().let {
            it.text("event") shouldBe "message.sent"
            it["beforeP95Ms"]!!.jsonPrimitive.long shouldBe 300
            it["afterP95Ms"]!!.jsonPrimitive.long shouldBe 1_500
        }
        document.items("pages").single().let {
            it.text("page") shouldBe "/prices"
            it.text("device") shouldBe "phone"
            it["afterLargestPaintMs"]!!.jsonPrimitive.long shouldBe 1_800
            it["afterLayoutShift"]!!.jsonPrimitive.double shouldBe 0.2
            it["layoutShiftGrew"]!!.jsonPrimitive.boolean shouldBe true
        }
        document["thresholds"]!!.jsonObject.let {
            it["ratio"]!!.jsonPrimitive.double shouldBe 0.25
            it["atLeastMs"]!!.jsonPrimitive.long shouldBe 300
            it["visual"]!!.jsonObject["cell"]!!.jsonPrimitive.int shouldBe 8
        }
        document["files"]!!.jsonArray.map { it.jsonPrimitive.content } shouldBe
            listOf(report.resolve("compare-run_base.html").toString(), report.resolve("compare-run_base.md").toString())
        document.text("visualDirectory") shouldBe report.resolve("visual").toString()
    }

    @Test
    fun `a changed look gives its frames, overlay and crops by absolute path, so a coding AI can open them`() {
        val look = CompareOutput.document(result(report), evidenceRoot).items("looks").first()

        look.text("change") shouldBe "CHANGED"
        look.text("page") shouldBe "/prices"
        look["reason"] shouldBe JsonNull
        look["changedPixels"]!!.jsonPrimitive.long shouldBe 14_000
        look["ignored"]!!.jsonObject["run_text"]!!.jsonPrimitive.long shouldBe 12_000
        look["before"]!!.jsonObject.let {
            it.text("path") shouldBe "/evidence/run_base/a01/0003-visual.png"
            it["verified"]!!.jsonPrimitive.boolean shouldBe true
            it["samples"]!!.jsonPrimitive.int shouldBe 2
        }
        look["after"]!!.jsonObject.text("path") shouldBe "/evidence/run_now/a01/0004-visual.png"
        look.text("overlay") shouldBe "/evidence/run_now/report/visual/run_base/001-public-look-prices-phone.png"
        look.items("crops").single().text("diff") shouldStartWith "/evidence/run_now/report/visual/"
        look
            .items("regions")
            .single()["height"]!!
            .jsonPrimitive.int shouldBe 120
        look.items("bands").single().let {
            it.text("kind") shouldBe "INSERTED"
            it["counted"]!!.jsonPrimitive.boolean shouldBe true
        }
        look.items("facts").single().text("kind") shouldBe "HEIGHT"
        look["suggestions"]!!
            .jsonArray
            .single()
            .jsonPrimitive.content shouldContain "data-testid"
    }

    @Test
    fun `a look that could not be compared has its reason and no frames, overlay or crops`() {
        val look = CompareOutput.document(result(report), evidenceRoot).items("looks").last()

        look.text("change") shouldBe "NOT_COMPARABLE"
        look.text("reason") shouldBe "OTHER_BROWSER"
        look.keys shouldNotContain "before"
        look.keys shouldNotContain "after"
        look["overlay"] shouldBe JsonNull
        look.items("crops") shouldBe emptyList()
    }

    @Test
    fun `under the fail gate the document says so, and without looks it has no visual thresholds`() {
        CompareOutput
            .document(result(report, comparison(gate = VisualGate.FAIL)), evidenceRoot)
            .text("visualGate") shouldBe "fail"

        val plain = CompareOutput.document(result(report, comparison(looks = emptyList())), evidenceRoot)
        plain.text("visualGate") shouldBe "report"
        plain["thresholds"]!!.jsonObject.keys shouldNotContain "visual"
        plain.items("looks") shouldBe emptyList()
    }
}
