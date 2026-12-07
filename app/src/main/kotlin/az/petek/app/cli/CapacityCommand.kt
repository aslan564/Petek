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

import az.petek.app.config.PetekConfig
import az.petek.capacity.application.RecommendCapacityUseCase
import az.petek.capacity.domain.Bytes
import az.petek.capacity.domain.CapacityRecommendation
import az.petek.capacity.infrastructure.BrowserSessionCostProbe
import az.petek.capacity.infrastructure.SystemHostResourceProbe
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.int
import com.github.ajalt.clikt.parameters.types.restrictTo
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * `petek capacity [--measure N] [--url <url>]`: how many testers this machine can run at once; a run above its memory
 * stops before a browser opens unless the owner allows it (see [RecommendCapacityUseCase]). Without `--measure` the answer is instant and uses the documented
 * per-session estimates; with `--measure N` it opens N real Chromium sessions on the target (or `--url`), measures
 * what they cost on this machine and recommends from that. Exit code 0; 2 when the page to measure on is refused
 * by the target policy.
 */
class CapacityCommand : PetekSubcommand("capacity") {
    private val measure by option(
        "--measure",
        help = "open N real browser sessions and measure their cost instead of using the estimates",
        metavar = "N",
    ).int().restrictTo(min = 1)
    private val url by urlOption("page the measured sessions open (default: PETEK_TARGET)")

    override fun help(context: Context): String =
        "Recommend how many testers this machine can run at once; a run above its memory stops unless allowed."

    override suspend fun execute(): Int =
        withContainer { container ->
            val browserConfig = container.browserConfig()
            val measurement =
                measure?.let { sessions ->
                    val page = url ?: container.config.target
                    TargetGuard.requireAllowed(container.config.targetPolicy, page)
                    if (!json) echo("Measuring $sessions real browser sessions on ${PetekConfig.masked(page)}…")
                    RecommendCapacityUseCase.Measurement(sessions = sessions, url = page)
                }
            val advice =
                RecommendCapacityUseCase(
                    hostProbe = session.runtime.hostResources,
                    costProbe = BrowserSessionCostProbe(container.browserEngine, browserConfig),
                ).execute(contextsPerBrowser = browserConfig.contextsPerBrowser, measurement = measurement)
            if (json) {
                emitJson(
                    buildJsonObject {
                        put("maxTesters", advice.maxTesters)
                        put("limitingFactor", advice.limitingFactor.name)
                        put("memoryBound", advice.memoryBound)
                        put("cpuBound", advice.cpuBound)
                        put("bytesPerSession", advice.perSession.bytesPerSession)
                        put("bytesPerBrowser", advice.perSession.bytesPerBrowser)
                        put("measured", advice.perSession.measured)
                        put("cpuCores", advice.host.cpuCores)
                        put("memoryAvailableBytes", advice.host.availableMemoryBytes)
                        putJsonArray("notes") { advice.notes.forEach { add(it) } }
                    },
                )
                return@withContainer ExitCodes.OK
            }
            echo("Recommended maximum: ${advice.maxTesters} testers at once (limited by ${advice.limitingFactor.name.lowercase()}).")
            echo(TextTable.render(listOf("Figure", "Value"), rows(advice)))
            echo("")
            advice.notes.forEach { echo("- $it") }
            ExitCodes.OK
        }

    private fun rows(advice: CapacityRecommendation): List<List<String>> =
        listOf(
            listOf("Memory total", Bytes.format(advice.host.totalMemoryBytes)),
            listOf("Memory available", Bytes.format(advice.host.availableMemoryBytes)),
            listOf("Reserved for the system", Bytes.format(advice.reserveBytes)),
            listOf("CPU cores", advice.host.cpuCores.toString()),
            listOf("Per session", Bytes.format(advice.perSession.bytesPerSession) + source(advice)),
            listOf(
                "Per shared browser",
                Bytes.format(advice.perSession.bytesPerBrowser) + " (up to ${advice.contextsPerBrowser} sessions)",
            ),
            listOf("Memory allows", "${advice.memoryBound} testers"),
            listOf("CPU allows", "${advice.cpuBound} testers"),
        )

    private fun source(advice: CapacityRecommendation): String = if (advice.perSession.measured) " (measured)" else " (estimate)"
}
