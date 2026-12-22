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

import az.petek.evidence.domain.EvidenceTier
import az.petek.reporting.domain.ReportModel
import az.petek.reporting.domain.ReportWriter
import java.nio.file.Path

/**
 * The HTML report as one file to send around (`report/share.html`, Faza 12): the page of [HtmlReportWriter] with the
 * screenshots of what went wrong (steps that did not pass, the findings' evidence) embedded as `data:` images, so it
 * opens anywhere without the evidence directory, and a header line naming the AI that drove the testers ([aiProvider],
 * [aiModel]) and how the findings' proof splits by evidence tier. The screenshots of passing steps are only named (a
 * large pass would otherwise copy every picture of the run into this one file); [allImages] embeds them too
 * (`petek report --share-full`). Images outside the run's directory, or larger than [maxImageBytes], stay links.
 */
class ShareableHtmlReportWriter(
    private val aiProvider: String?,
    private val aiModel: String?,
    private val maxImageBytes: Long = 2L * 1024 * 1024,
    private val allImages: Boolean = false,
) : ReportWriter {
    override val fileName: String = "share.html"

    private val base = HtmlReportWriter()

    override fun write(
        model: ReportModel,
        directory: Path,
    ): Path = ReportFormat.writeFile(directory, fileName, render(model, directory))

    fun render(
        model: ReportModel,
        directory: Path,
    ): String {
        // Sent around on its own, so it offers no PDF beside it.
        val page = base.render(model, pdfLink = false)
        val wanted = if (allImages) null else wantedImages(model)
        val withImages = ReportImages.embed(page, directory, maxImageBytes) { link -> wanted == null || link in wanted }
        return withImages.replaceFirst("<ul class=\"meta\">", "<ul class=\"meta\">" + header(model))
    }

    /** The links of the pictures worth carrying: of steps that did not pass and of every finding's evidence. */
    private fun wantedImages(model: ReportModel): Set<String> {
        val ids =
            model.steps.filter { it.status != PASSED }.mapNotNull { it.screenshot } +
                model.findings.flatMap { finding -> finding.artifactIds.map { it.value } }
        return ids.mapNotNull { model.artifactLinks[it] }.toSet()
    }

    private fun header(model: ReportModel): String {
        val tiers =
            EvidenceTier.entries
                .map { tier -> tier to model.findings.count { it.evidenceTier == tier } }
                .filter { it.second > 0 }
                .joinToString(", ") { (tier, count) -> "${ReportFormat.evidenceTier(tier)}: $count" }
                .ifEmpty { "tapıntı yoxdur" }
        val ai = listOfNotNull(aiProvider, aiModel).joinToString(" · ").ifEmpty { "naməlum" }
        return "<li>${escape("AI: $ai")}</li><li>${escape("Sübut səviyyələri: $tiers")}</li>"
    }

    private fun escape(text: String): String = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private companion object {
        const val PASSED = "PASSED"
    }
}
