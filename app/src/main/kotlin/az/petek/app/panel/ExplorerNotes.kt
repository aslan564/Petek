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

package az.petek.app.panel

import az.petek.app.di.AppContainer
import az.petek.app.panel.explorer.ExplorerTexts
import az.petek.core.ids.RunId
import az.petek.evidence.domain.EXPLORER_NOTES_ACTION
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepRecord
import az.petek.evidence.domain.StepStatus
import az.petek.explorer.domain.ExplorationFinding
import az.petek.explorer.domain.ExplorationId
import az.petek.explorer.domain.FindingKind
import az.petek.explorer.domain.UrlPatterns
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.net.URI
import kotlin.time.Duration.Companion.milliseconds

private val logger = KotlinLogging.logger {}

/**
 * Gives a run's report what the explorer noticed while it learned the site for that run (a dead link, a page too wide for
 * a phone): a harness step of the run, one line per thing, so the owner of a single command sees it without the panel.
 */
internal class ExplorerNotes(
    private val container: AppContainer,
) {
    /** Writes [first] and the notes of [exploration] into [run]'s evidence once the run is stored; a failure costs the notes alone. */
    suspend fun keep(
        exploration: ExplorationId,
        run: RunId,
        first: List<String> = emptyList(),
    ) {
        try {
            val lines = first + lines(container.explorations.findings(exploration))
            if (lines.isEmpty()) return
            repeat(LOOKS) {
                if (container.runs.find(run) != null) return record(run, lines)
                delay(LOOK_AGAIN)
            }
            logger.warn { "The explorer's notes are not in the report of ${run.value}: the run was not stored in time" }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn { "The explorer's notes are not in the report of ${run.value}: ${e.message}" }
        }
    }

    private suspend fun record(
        run: RunId,
        lines: List<String>,
    ) {
        val now = container.clock.now().wall
        container.recorder.step(
            StepRecord(
                stepId = container.ids.stepId(),
                runId = run,
                agentId = null,
                scenarioStep = "harness",
                kind = StepKind.SYSTEM,
                action = EXPLORER_NOTES_ACTION,
                llmReason = null,
                startedAt = now,
                endedAt = now,
                durationMs = 0,
                status = StepStatus.SKIPPED,
                detail = lines.joinToString("\n"),
                correlationId = container.ids.correlationId(),
            ),
        )
    }

    companion object {
        private const val LOOKS = 40
        private val LOOK_AGAIN = 250.milliseconds
        private const val MAX_LINES = 30
        private const val MAX_PAGES = 3
        private const val MAX_DETAIL = 200

        /** Messages of the browser are one finding each already; a number in one is its answer (403, 500). */
        private val MESSAGES = setOf(FindingKind.CONSOLE_ERROR, FindingKind.FAILED_REQUEST)
        private val NUMBERS = Regex("\\d+")
        private val SPACES = Regex("\\s+")

        /**
         * The findings as lines, the grave ones first. The same thing on many pages (their footer's dead link, a layout
         * that is too wide everywhere) is one line that names the first pages.
         */
        fun lines(findings: List<ExplorationFinding>): List<String> {
            val groups =
                findings
                    .groupBy { it.kind to if (it.kind in MESSAGES) it.detail else it.detail.replace(NUMBERS, "#") }
                    .values
                    .sortedWith(compareByDescending<List<ExplorationFinding>> { it.first().severity }.thenByDescending { pages(it).size })
            val shown =
                groups.take(MAX_LINES).map { group ->
                    val pages = pages(group)
                    val more = if (pages.size > MAX_PAGES) " və daha ${pages.size - MAX_PAGES} səhifə" else ""
                    val detail =
                        group
                            .first()
                            .detail
                            .replace(SPACES, " ")
                            .trim()
                    val text = if (detail.length > MAX_DETAIL) detail.take(MAX_DETAIL) + "…" else detail
                    "${ExplorerTexts.finding(group.first().kind)} (${pages.take(MAX_PAGES).joinToString()}$more): $text"
                }
            return if (groups.size > MAX_LINES) shown + "Daha ${groups.size - MAX_LINES} qeyd panelin kəşfiyyat bölməsindədir." else shown
        }

        private fun pages(group: List<ExplorationFinding>): List<String> = group.flatMap { it.pages }.map(::pathOf).distinct()

        private fun pathOf(url: String): String = runCatching { UrlPatterns.pathOf(URI(url)) }.getOrDefault(url)
    }
}
