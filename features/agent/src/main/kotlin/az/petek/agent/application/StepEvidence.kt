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

package az.petek.agent.application

import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.StepContext
import az.petek.browser.domain.LookArea
import az.petek.browser.domain.LookAreaReason
import az.petek.browser.domain.LookShotKind
import az.petek.browser.domain.OpenedPage
import az.petek.browser.domain.PageAnchor
import az.petek.browser.domain.PageLook
import az.petek.browser.domain.PageTiming
import az.petek.core.ids.IdGenerator
import az.petek.core.ids.StepId
import az.petek.core.model.PathSegments
import az.petek.core.time.HarnessClock
import az.petek.core.time.HarnessTimestamp
import az.petek.evidence.domain.ArtifactStore
import az.petek.evidence.domain.ArtifactType
import az.petek.evidence.domain.EvidenceRecorder
import az.petek.evidence.domain.LookAnchor
import az.petek.evidence.domain.LookBox
import az.petek.evidence.domain.LookFrame
import az.petek.evidence.domain.LookFrameKind
import az.petek.evidence.domain.LookMask
import az.petek.evidence.domain.LookMaskReason
import az.petek.evidence.domain.PageLookRecord
import az.petek.evidence.domain.PageTimingRecord
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepRecord
import az.petek.evidence.domain.StepStatus
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import kotlin.time.Duration.Companion.seconds

private val logger = KotlinLogging.logger {}

/**
 * Writes the evidence of agent actions (AGENTS.md rules 1, 4, 5): one [StepRecord] per action with harness
 * timings, then the page artifacts linked to it. The step is recorded before its artifacts so every artifact
 * points at an existing step. A failing screenshot never fails the action it documents; it is logged instead. The
 * pages that opened by then are timed with the step ([PageTimingRecord]), and that never fails it either: its
 * record is written before they are read.
 */
internal class StepEvidence(
    private val recorder: EvidenceRecorder,
    private val artifacts: ArtifactStore,
    private val clock: HarnessClock,
    private val ids: IdGenerator,
) {
    fun now(): HarnessTimestamp = clock.now()

    suspend fun record(
        runtime: AgentRuntime,
        step: StepContext,
        kind: StepKind,
        action: String,
        reason: String?,
        startedAt: HarnessTimestamp,
        status: StepStatus,
        detail: String?,
        snapshotHash: String? = null,
        snapshotVersion: Int? = null,
        timePages: Boolean = true,
        judged: Boolean = true,
    ): StepId {
        val endedAt = clock.now()
        val stepId = ids.stepId()
        recorder.step(
            StepRecord(
                stepId = stepId,
                runId = runtime.runId,
                agentId = runtime.identity.agentId,
                scenarioStep = step.scenarioStep,
                kind = kind,
                action = runtime.redact(action).clip(MAX_ACTION_CHARS),
                llmReason = reason?.let { runtime.redact(it).clip(MAX_DETAIL_CHARS) },
                startedAt = startedAt.wall,
                endedAt = endedAt.wall,
                durationMs = startedAt.elapsedUntil(endedAt).inWholeMilliseconds.coerceAtLeast(0),
                status = status,
                detail = detail?.let { runtime.redact(it).clip(MAX_DETAIL_CHARS) },
                correlationId = step.correlationId,
                snapshotHash = snapshotHash,
                snapshotVersion = snapshotVersion,
                judged = judged,
            ),
        )
        val opened = openedPages(runtime)
        if (timePages) opened.forEach { keep(runtime, step, stepId, it) }
        return stepId
    }

    private suspend fun openedPages(runtime: AgentRuntime): List<OpenedPage> =
        try {
            withTimeoutOrNull(TIMING_TIMEOUT) { runtime.session.takeOpenedPages() }.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.debug { "${runtime.identity.agentId}: the opened pages were not timed: ${runtime.redact(e.message.orEmpty())}" }
            emptyList()
        }

    /** A page of the site under test by its path, ids generalised (`/tickets/{id}`): a query or another site is no page of it. */
    private suspend fun keep(
        runtime: AgentRuntime,
        step: StepContext,
        stepId: StepId,
        opened: OpenedPage,
    ) {
        val address = runCatching { URI(opened.url) }.getOrNull() ?: return
        val host = address.host?.lowercase()
        if (runtime.siteHosts.isNotEmpty() && host !in runtime.siteHosts) return
        val route = address.rawFragment?.takeIf { it.startsWith("/") || it.startsWith("!/") }?.substringBefore('?')
        val path = address.rawPath.orEmpty() + route?.let { "/#$it" }.orEmpty()
        val page = runtime.redact(PathSegments.generalize(path, "{id}"))
        when (opened) {
            is OpenedPage.Loaded -> pageTiming(runtime, step, stepId, page, null, opened.timing)
            is OpenedPage.ScreenChanged -> pageTiming(runtime, step, stepId, page, null, NO_LOAD, opened.settledMs)
        }
    }

    /**
     * Records how fast [page] became usable for [runtime]'s tester on [device], as the browser timed it ([timing]), with
     * the sub-action [stepId] that read it; [screenMs] for a change of screen, where nothing was loaded.
     */
    suspend fun pageTiming(
        runtime: AgentRuntime,
        step: StepContext,
        stepId: StepId,
        page: String,
        device: String?,
        timing: PageTiming,
        screenMs: Long? = null,
    ) {
        recorder.pageTiming(
            PageTimingRecord(
                runId = runtime.runId,
                stepId = stepId,
                agentId = runtime.identity.agentId,
                scenarioStep = step.scenarioStep,
                page = page,
                device = device,
                ttfbMs = timing.ttfbMs,
                domContentLoadedMs = timing.domContentLoadedMs,
                loadMs = timing.loadMs,
                largestPaintMs = timing.largestPaintMs,
                layoutShift = timing.layoutShift,
                recordedAt = clock.now().wall,
                screenMs = screenMs,
            ),
        )
    }

    /**
     * Keeps [look], the look of [page] for [runtime]'s tester on [device] taken by the sub-action [stepId] with the height
     * cap [maxHeight]: every frame, the main one first, as a [ArtifactType.VISUAL] artifact of [stepId], then the
     * [PageLookRecord] naming them. When a frame cannot be written no record is written either (AGENTS.md rule 5: no
     * look without its picture); the failure is logged, and the step it documents goes on. Returns null when the look
     * was kept, else why it was not (redacted), so the look is not counted as kept.
     */
    suspend fun pageLook(
        runtime: AgentRuntime,
        step: StepContext,
        stepId: StepId,
        page: String,
        device: String?,
        look: PageLook,
        maxHeight: Int,
    ): String? {
        val agentId = runtime.identity.agentId
        return try {
            val frames =
                look.shots.sortedBy { it.kind.ordinal }.map { shot ->
                    val artifact = artifacts.write(runtime.runId, stepId, agentId.value, ArtifactType.VISUAL, shot.png)
                    recorder.artifact(artifact)
                    LookFrame(artifact.artifactId, frameKind(shot.kind), shot.width, shot.height, shot.areas.map(::mask))
                }
            recorder.pageLook(
                PageLookRecord(
                    runId = runtime.runId,
                    stepId = stepId,
                    agentId = agentId,
                    scenarioStep = step.scenarioStep,
                    page = page,
                    device = device,
                    landedPath = look.landedPath,
                    status = look.status,
                    viewportWidth = look.viewport.width,
                    viewportHeight = look.viewport.height,
                    pageHeight = look.pageHeight,
                    maxHeight = maxHeight,
                    testers = step.share.of,
                    renderer = look.renderer,
                    settled = look.settled,
                    unsettled = look.unsettled,
                    fonts = look.fonts,
                    frames = frames,
                    anchors = look.anchors.map(::anchor),
                    recordedAt = clock.now().wall,
                ),
            )
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val why = runtime.redact(e.message.orEmpty()).ifBlank { e::class.simpleName.orEmpty() }
            logger.warn { "$agentId: could not keep the look of $page for $stepId: $why" }
            why
        }
    }

    /**
     * Captures the page after [stepId]: a screenshot when [screenshot], the accessibility tree when [accessibility].
     * Bounded in time so a hung browser cannot stall the run while evidence is collected.
     */
    suspend fun capture(
        runtime: AgentRuntime,
        stepId: StepId,
        screenshot: Boolean,
        accessibility: Boolean,
    ) {
        if (screenshot) attach(runtime, stepId, ArtifactType.SCREENSHOT) { runtime.session.screenshot() }
        if (accessibility) {
            attach(runtime, stepId, ArtifactType.A11Y) { runtime.redact(runtime.session.accessibilitySnapshot()).toByteArray() }
        }
    }

    /** Keeps [prompt], what the AI was given for the decision recorded as [stepId], as a [ArtifactType.PROMPT] file. */
    suspend fun prompt(
        runtime: AgentRuntime,
        stepId: StepId,
        prompt: String,
    ) = attach(runtime, stepId, ArtifactType.PROMPT) { runtime.redact(prompt).toByteArray() }

    /** Keeps [text] whole as a [ArtifactType.LOG] file of [stepId]: a step's record holds only the beginning of a long one. */
    suspend fun text(
        runtime: AgentRuntime,
        stepId: StepId,
        text: String,
    ) = attach(runtime, stepId, ArtifactType.LOG) { runtime.redact(text).toByteArray() }

    private suspend fun attach(
        runtime: AgentRuntime,
        stepId: StepId,
        type: ArtifactType,
        bytes: suspend () -> ByteArray,
    ) {
        try {
            val captured =
                withTimeoutOrNull(CAPTURE_TIMEOUT) { bytes() }
                    ?: return logger.warn { "${runtime.identity.agentId}: $type capture timed out after $CAPTURE_TIMEOUT" }
            val record = artifacts.write(runtime.runId, stepId, runtime.identity.agentId.value, type, captured)
            recorder.artifact(record)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn { "${runtime.identity.agentId}: could not capture $type for $stepId: ${runtime.redact(e.message.orEmpty())}" }
        }
    }

    private fun frameKind(kind: LookShotKind): LookFrameKind =
        when (kind) {
            LookShotKind.MAIN -> LookFrameKind.MAIN
            LookShotKind.MOVED -> LookFrameKind.MOVED
            LookShotKind.RELOADED -> LookFrameKind.RELOADED
        }

    private fun mask(area: LookArea): LookMask =
        LookMask(
            LookBox(area.x, area.y, area.width, area.height),
            when (area.reason) {
                LookAreaReason.PROFILE -> LookMaskReason.PROFILE
                LookAreaReason.STEP -> LookMaskReason.STEP
                LookAreaReason.MARKUP -> LookMaskReason.MARKUP
                LookAreaReason.RUN_TEXT -> LookMaskReason.RUN_TEXT
                LookAreaReason.TIME_TEXT -> LookMaskReason.TIME_TEXT
                LookAreaReason.EMBED -> LookMaskReason.EMBED
            },
            area.source,
        )

    private fun anchor(anchor: PageAnchor): LookAnchor =
        LookAnchor(anchor.selector, LookBox(anchor.x, anchor.y, anchor.width, anchor.height))

    companion object {
        val CAPTURE_TIMEOUT = 10.seconds

        /** A page too busy to answer in this time is not timed. */
        private val TIMING_TIMEOUT = 2.seconds
        private val NO_LOAD = PageTiming(null, null, null, null, null)
        private const val MAX_ACTION_CHARS = 300

        /** The most of a step's detail its record keeps. */
        const val MAX_DETAIL_CHARS = 2000
    }
}
