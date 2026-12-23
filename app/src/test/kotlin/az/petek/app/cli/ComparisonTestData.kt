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

import az.petek.core.ids.AgentId
import az.petek.core.ids.ArtifactId
import az.petek.core.ids.RunId
import az.petek.core.ids.RunTag
import az.petek.core.ids.StepId
import az.petek.evidence.domain.LookBox
import az.petek.evidence.domain.RunRecord
import az.petek.evidence.domain.RunResult
import az.petek.reporting.application.CompareRunsUseCase
import az.petek.reporting.domain.DeliveryComparison
import az.petek.reporting.domain.PageComparison
import az.petek.reporting.domain.RunComparison
import az.petek.reporting.domain.ScreenComparison
import az.petek.reporting.domain.SpeedChange
import az.petek.reporting.domain.SpeedThresholds
import az.petek.reporting.domain.StepChange
import az.petek.reporting.domain.StepComparison
import az.petek.reporting.domain.visual.Band
import az.petek.reporting.domain.visual.BandKind
import az.petek.reporting.domain.visual.ChangedRegion
import az.petek.reporting.domain.visual.IgnoredBy
import az.petek.reporting.domain.visual.LookChange
import az.petek.reporting.domain.visual.LookComparison
import az.petek.reporting.domain.visual.LookCrop
import az.petek.reporting.domain.visual.LookFact
import az.petek.reporting.domain.visual.LookFactKind
import az.petek.reporting.domain.visual.LookFiles
import az.petek.reporting.domain.visual.LookKey
import az.petek.reporting.domain.visual.LookReason
import az.petek.reporting.domain.visual.LookSide
import az.petek.reporting.domain.visual.VisualGate
import az.petek.reporting.domain.visual.VisualThresholds
import java.nio.file.Path
import java.time.Instant

/**
 * A comparison with every part filled in (steps of each change, a slower delivery and page, a changed look with its
 * frames, regions, bands and crops, a look that could not be compared), for the outputs of `petek compare`.
 */
internal object ComparisonTestData {
    val BASE = RunId("run_base")
    val NOW = RunId("run_now")

    fun run(
        runId: RunId,
        release: String?,
    ) = RunRecord(
        runId = runId,
        runTag = RunTag("k7x2"),
        campaignHash = "c0ffee",
        campaignName = "portal-core",
        seed = 42,
        target = "https://staging.portal.test",
        startedAt = Instant.parse("2026-12-20T10:00:00Z"),
        endedAt = Instant.parse("2026-12-20T10:04:05Z"),
        result = RunResult.FAILED,
        release = release,
    )

    private fun side(
        runId: RunId,
        file: String,
    ) = LookSide(
        runId,
        AgentId("a01"),
        StepId("stp_look_${runId.value}"),
        ArtifactId("art_${runId.value}"),
        "${runId.value}/a01/$file",
        "3f2a9c1b0d4e5f60718293a4b5c6d7e8f9a0b1c2d3e4f5061728394a5b6c7d8e",
        true,
        "chromium 141.0; Linux x86_64; headless",
        375,
        812,
        2_310,
        "/prices",
        200,
        true,
        2,
    )

    private const val VISUAL = "visual/run_base/001-public-look-prices-phone"

    val changedLook =
        LookComparison(
            index = 1,
            key = LookKey("public-look", "/prices", "phone"),
            change = LookChange.CHANGED,
            facts = listOf(LookFact(LookFactKind.HEIGHT, "2310", "2430")),
            before = side(BASE, "0003-visual.png"),
            after = side(NOW, "0004-visual.png"),
            regions = listOf(ChangedRegion(LookBox(0, 388, 375, 120), 9_000, 40)),
            bands = listOf(Band(BandKind.INSERTED, 388, 120, 388, counted = true)),
            comparedPixels = 1_000_000,
            changedPixels = 14_000,
            differingPixels = 15_000,
            capturedPixels = 1_000_000,
            ignored = mapOf(IgnoredBy.RUN_TEXT to 12_000L),
            pairs = 4,
            suggestions = listOf("'[data-testid=\"price\"]'"),
            files =
                LookFiles(
                    "$VISUAL.png",
                    "../../run_base/a01/0003-visual.png",
                    "../a01/0004-visual.png",
                    listOf(LookCrop(1, LookBox(0, 388, 375, 120), "$VISUAL-r1-before.png", "$VISUAL-r1-after.png", "$VISUAL-r1-diff.png")),
                ),
        )

    val otherBrowser =
        LookComparison(
            index = 2,
            key = LookKey("public-look", "/login", "desktop"),
            change = LookChange.NOT_COMPARABLE,
            reason = LookReason.OTHER_BROWSER,
        )

    fun comparison(
        gate: VisualGate = VisualGate.REPORT,
        looks: List<LookComparison> = listOf(changedLook, otherBrowser),
    ) = RunComparison(
        baseline = run(BASE, "v1.4.1"),
        current = run(NOW, "v1.4.2"),
        scenarioChanged = true,
        steps =
            listOf(
                StepComparison("signup", StepChange.UNCHANGED, 900, 2_400, SpeedChange.SLOWER),
                StepComparison("pay", StepChange.NEW_FAILURE),
                StepComparison("menu", StepChange.FIXED),
                StepComparison("invite", StepChange.STILL_FAILING),
                StepComparison("report", StepChange.NOT_COMPARABLE),
            ),
        deliveries = listOf(DeliveryComparison("message.sent", 120, 300, 400, 1_500, SpeedChange.SLOWER)),
        thresholds = SpeedThresholds(),
        pages = listOf(PageComparison("/prices", "phone", 800, 2_000, 600, 1_800, 0.02, 0.2, SpeedChange.SLOWER, shiftGrew = true)),
        screens = listOf(ScreenComparison("/orders", 400, 900, SpeedChange.SLOWER)),
        looks = looks,
        visualGate = gate,
        visualThresholds = if (looks.isEmpty()) null else VisualThresholds(),
    )

    /** [comparison] as `compare` returns it, with its pages written under [reportDirectory]. */
    fun result(
        reportDirectory: Path,
        comparison: RunComparison = comparison(),
    ) = CompareRunsUseCase.Result(
        comparison,
        listOf(reportDirectory.resolve("compare-run_base.html"), reportDirectory.resolve("compare-run_base.md")),
        reportDirectory.resolve("visual"),
    )
}
