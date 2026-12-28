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

import az.petek.app.runs.LookSummaries
import az.petek.app.runs.SlowerLines
import az.petek.evidence.domain.RunRecord
import az.petek.reporting.application.CompareRunsUseCase
import az.petek.reporting.domain.StepChange
import az.petek.reporting.domain.visual.LookSide
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.nio.file.Path

/** The two outputs of `petek compare`: the lines it prints and its `--json` document (a published format, see PublishedFormatsTest). */
internal object CompareOutput {
    /** What `petek compare` prints: the two runs, whether it got worse, the changed steps, looks and the files written. */
    fun text(result: CompareRunsUseCase.Result): List<String> =
        buildList {
            val comparison = result.comparison

            fun line(
                title: String,
                items: List<String>,
            ) = add("$title (${items.size})" + if (items.isEmpty()) "" else ": ${items.joinToString("; ")}")
            add("Comparing ${label(comparison.current)} with ${label(comparison.baseline)}, scenario '${comparison.current.campaignName}'.")
            if (comparison.scenarioChanged) add("The scenario file changed between them: steps are matched by their ids.")
            add("Worse: ${if (comparison.regressed) "yes" else "no"}")
            line("New failures", comparison.steps.filter { it.change == StepChange.NEW_FAILURE }.map { it.scenarioStep })
            line("Fixed", comparison.fixed.map { it.scenarioStep })
            line("Still failing", comparison.steps.filter { it.change == StepChange.STILL_FAILING }.map { it.scenarioStep })
            if (comparison.knownIssues.isNotEmpty()) line("Known issues", comparison.knownIssues.map { it.scenarioStep })
            line("Slower", SlowerLines.CLI.of(comparison))
            line("Not comparable", comparison.steps.filter { it.change == StepChange.NOT_COMPARABLE }.map { it.scenarioStep })
            if (comparison.looks.isNotEmpty()) {
                add("Visual gate: ${comparison.visualGate.name.lowercase()}")
                line("Looks changed", comparison.changedLooks.map(LookSummaries::changed))
                line("Looks not comparable", comparison.incomparableLooks.map(LookSummaries::notComparable))
            }
            result.files.forEach { add("Written: $it") }
            result.visualDirectory?.let { add("Pictures: $it") }
        }

    private fun label(run: RunRecord): String = run.runId.value + (run.release?.let { " (release $it)" } ?: "")

    /**
     * `petek --json compare`: the whole comparison for CI and a coding AI; [evidenceRoot] is the evidence directory,
     * against which the frames of the looks are given by absolute path.
     */
    fun document(
        result: CompareRunsUseCase.Result,
        evidenceRoot: Path,
    ): JsonObject {
        val comparison = result.comparison
        val reportDirectory =
            result.files
                .firstOrNull()
                ?.toAbsolutePath()
                ?.parent

        fun reportFile(link: String?): String? = link?.let { reportDirectory?.resolve(it)?.normalize()?.toString() }
        return buildJsonObject {
            put("runId", comparison.current.runId.value)
            put("release", comparison.current.release)
            put("baseline", comparison.baseline.runId.value)
            put("baselineRelease", comparison.baseline.release)
            put("scenario", comparison.current.campaignName)
            put("scenarioChanged", comparison.scenarioChanged)
            put("regressed", comparison.regressed)
            putJsonArray("steps") {
                comparison.steps.forEach { step ->
                    add(
                        buildJsonObject {
                            put("step", step.scenarioStep)
                            put("change", step.change.name)
                            put("beforeMs", step.beforeMs)
                            put("afterMs", step.afterMs)
                            put("speed", step.speed?.name)
                        },
                    )
                }
            }
            putJsonArray("deliveries") {
                comparison.deliveries.forEach { delivery ->
                    add(
                        buildJsonObject {
                            put("event", delivery.event)
                            put("beforeP50Ms", delivery.beforeP50Ms)
                            put("beforeP95Ms", delivery.beforeP95Ms)
                            put("afterP50Ms", delivery.afterP50Ms)
                            put("afterP95Ms", delivery.afterP95Ms)
                            put("speed", delivery.speed?.name)
                        },
                    )
                }
            }
            putJsonArray("pages") {
                comparison.pages.forEach { page ->
                    add(
                        buildJsonObject {
                            put("page", page.page)
                            put("device", page.device)
                            put("beforeLoadMs", page.beforeLoadMs)
                            put("afterLoadMs", page.afterLoadMs)
                            put("beforeLargestPaintMs", page.beforePaintMs)
                            put("afterLargestPaintMs", page.afterPaintMs)
                            put("beforeLayoutShift", page.beforeShift)
                            put("afterLayoutShift", page.afterShift)
                            put("speed", page.speed?.name)
                            put("layoutShiftGrew", page.shiftGrew)
                        },
                    )
                }
            }
            putJsonArray("screens") {
                comparison.screens.forEach { screen ->
                    add(
                        buildJsonObject {
                            put("page", screen.page)
                            put("beforeMs", screen.beforeMs)
                            put("afterMs", screen.afterMs)
                            put("speed", screen.speed?.name)
                        },
                    )
                }
            }
            put("visualGate", comparison.visualGate.name.lowercase())
            putJsonArray("looks") {
                comparison.looks.forEach { look ->
                    add(
                        buildJsonObject {
                            put("index", look.index)
                            put("step", look.key.scenarioStep)
                            put("page", look.key.page)
                            put("device", look.key.device)
                            put("change", look.change.name)
                            put("reason", look.reason?.name)
                            putJsonArray("facts") {
                                look.facts.forEach { fact ->
                                    add(
                                        buildJsonObject {
                                            put("kind", fact.kind.name)
                                            put("before", fact.before)
                                            put("after", fact.after)
                                        },
                                    )
                                }
                            }
                            putJsonArray("regions") {
                                look.regions.forEach { region ->
                                    add(
                                        buildJsonObject {
                                            put("x", region.box.x)
                                            put("y", region.box.y)
                                            put("width", region.box.width)
                                            put("height", region.box.height)
                                            put("pixels", region.pixels)
                                            put("runContent", region.runContent)
                                        },
                                    )
                                }
                            }
                            putJsonArray("bands") {
                                look.bands.forEach { band ->
                                    add(
                                        buildJsonObject {
                                            put("kind", band.kind.name)
                                            put("y", band.y)
                                            put("height", band.height)
                                            put("at", band.at)
                                            put("counted", band.counted)
                                        },
                                    )
                                }
                            }
                            put("changedPixels", look.changedPixels)
                            put("comparedPixels", look.comparedPixels)
                            putJsonObject("ignored") { look.ignored.forEach { (by, pixels) -> put(by.name.lowercase(), pixels) } }
                            look.before?.let { side -> put("before", side(side, evidenceRoot)) }
                            look.after?.let { side -> put("after", side(side, evidenceRoot)) }
                            put("overlay", reportFile(look.files?.overlay))
                            putJsonArray("crops") {
                                look.files?.crops?.forEach { crop ->
                                    add(
                                        buildJsonObject {
                                            put("before", reportFile(crop.before))
                                            put("after", reportFile(crop.after))
                                            put("diff", reportFile(crop.diff))
                                        },
                                    )
                                }
                            }
                            putJsonArray("suggestions") { look.suggestions.forEach { add(JsonPrimitive(it)) } }
                        },
                    )
                }
            }
            putJsonObject("thresholds") {
                put("ratio", comparison.thresholds.ratio)
                put("atLeastMs", comparison.thresholds.atLeast.toMillis())
                comparison.visualThresholds?.let { visual ->
                    putJsonObject("visual") {
                        put("colorDelta", visual.colorDelta)
                        put("shiftRadius", visual.shiftRadius)
                        put("cell", visual.cell)
                        put("regionCells", visual.regionCells)
                        put("bandRows", visual.bandRows)
                    }
                }
            }
            putJsonArray("files") { result.files.forEach { add(JsonPrimitive(it.toAbsolutePath().toString())) } }
            put("visualDirectory", result.visualDirectory?.toAbsolutePath()?.toString())
        }
    }

    /** One side of a look: whose capture it is, and its frame by absolute path and verified hash. */
    private fun side(
        side: LookSide,
        evidenceRoot: Path,
    ): JsonObject =
        buildJsonObject {
            put("runId", side.runId.value)
            put("agentId", side.agentId.value)
            put("stepId", side.stepId.value)
            put("artifactId", side.artifactId.value)
            put("path", evidenceRoot.resolve(side.relativePath).normalize().toString())
            put("sha256", side.sha256)
            put("verified", side.verified)
            put("renderer", side.renderer)
            put("samples", side.samples)
        }
}
