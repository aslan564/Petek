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

package az.petek.explorer.application

import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.PageSnapshot
import az.petek.browser.domain.awaitDrawn
import az.petek.browser.domain.isBotCheck
import az.petek.browser.domain.staysOnBotCheck
import az.petek.core.ids.ArtifactId
import az.petek.core.ids.IdGenerator
import az.petek.core.ids.StepId
import az.petek.core.time.HarnessClock
import az.petek.core.time.HarnessTimestamp
import az.petek.evidence.domain.ArtifactStore
import az.petek.evidence.domain.ArtifactType
import az.petek.explorer.domain.ExplorationArtifacts
import az.petek.explorer.domain.ExplorationId
import az.petek.explorer.domain.HtmlScanner
import az.petek.explorer.domain.ScannedDocument
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import java.net.URI
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val logger = KotlinLogging.logger {}

/** A loaded page as evidence: what the explorer reads from it and the artifacts that prove it. */
internal data class CapturedPage(
    val snapshot: PageSnapshot,
    val document: ScannedDocument,
    val screenshot: ArtifactId?,
    val dom: ArtifactId?,
) {
    val evidence: List<ArtifactId> get() = listOfNotNull(screenshot, dom)
}

/**
 * How long a page took to show itself, and whether it showed anything at all. [botCheck]: what it shows is the site's guard
 * asking whether the visitor is a human, and it did not pass by itself. [since]: from when on what the browser reports is
 * the page's, not that of a check before it.
 */
internal data class PageLoad(
    val millis: Long,
    val shown: Boolean,
    val since: HarnessTimestamp,
    val botCheck: Boolean = false,
)

/**
 * Loads pages and turns them into evidence under the exploration's own evidence directory
 * (`<evidence root>/exp_…/<viewpoint>/…`); every artifact record is stored with [records] so the panel can resolve an
 * artifact id to its file. Load time is measured by the harness clock (AGENTS.md rule 1). The snapshot is taken
 * before the DOM, so the DOM carries the snapshot's element refs and both can be joined. A failing screenshot or DOM
 * capture costs that artifact only, never the page.
 */
internal class PageCapture(
    private val artifacts: ArtifactStore,
    private val records: ExplorationArtifacts,
    private val clock: HarnessClock,
    private val ids: IdGenerator,
    private val explorationId: ExplorationId,
    private val settleTimeout: Duration = ExplorerSettings().pageSettleTimeout,
    private val settlePoll: Duration = ExplorerSettings().pageSettlePoll,
) {
    /** A bot check that stayed once is not waited out again on every other page of the site. */
    @Volatile
    private var checkStays = false

    /**
     * Navigates, waits for the page to show something (see [settle]) and returns the time until then in milliseconds:
     * what a visitor waits for, not only the document's `load` event. A page that stays empty took what its own load
     * took: the wait after it is the explorer's, not the site's. A bot check is given time to pass by itself, never answered.
     */
    suspend fun load(
        session: BrowserSession,
        url: URI,
    ): PageLoad {
        val start = clock.now()
        session.navigate(url.toString())
        val loaded = clock.now()
        var drawn = loaded
        val shown = settle(session) { drawn = clock.now() }
        val millis = start.elapsedUntil(if (shown) drawn else loaded).inWholeMilliseconds
        if (optional("snapshot") { session.snapshot().isBotCheck } != true) return PageLoad(millis, shown, start)
        val wait = if (checkStays) Duration.ZERO else BOT_CHECK_WAIT
        checkStays = optional("snapshot") { session.staysOnBotCheck(wait) } ?: false
        if (checkStays) return PageLoad(millis, shown, start, botCheck = true)
        val passed = clock.now()
        return PageLoad(millis, settle(session) {}, passed)
    }

    /**
     * Single-page applications answer `load` with an empty shell, or with a menu and nothing else, and draw the rest once
     * their API has answered; a snapshot taken then shows the analyst a page that is not there yet (seen on a real
     * single-page application, 2026-09-26, and on a page with a menu, 2026-12-29). Waits as [awaitDrawn] does, for at most
     * [settleTimeout]. A page that stays empty is captured as it is: that is a finding, not a reason to wait longer.
     * Returns whether it showed anything; also true when the page could not be read (nothing to wait for then).
     */
    private suspend fun settle(
        session: BrowserSession,
        changed: () -> Unit,
    ): Boolean = optional("snapshot") { session.awaitDrawn(settleTimeout, settlePoll, empty = settleTimeout, changed = changed) } ?: true

    suspend fun capture(
        session: BrowserSession,
        owner: String,
    ): CapturedPage {
        val snapshot = session.snapshot()
        val html = optional("DOM snapshot") { session.domSnapshot() }
        val step = ids.stepId()
        val screenshot = optional("screenshot") { session.screenshot() }?.let { write(step, owner, ArtifactType.SCREENSHOT, it) }
        val dom = html?.let { write(step, owner, ArtifactType.DOM, it.toByteArray()) }
        return CapturedPage(snapshot, html?.let(HtmlScanner::scan) ?: ScannedDocument.EMPTY, screenshot, dom)
    }

    /** Stores an HTTP answer as evidence (`<status> <body>`, body cut to [MAX_BODY_CHARS]). */
    suspend fun httpEvidence(
        owner: String,
        status: Int,
        body: String,
    ): ArtifactId = write(ids.stepId(), owner, ArtifactType.HTTP, "$status ${body.take(MAX_BODY_CHARS)}".toByteArray())

    suspend fun screenshot(
        session: BrowserSession,
        owner: String,
    ): ArtifactId? = optional("screenshot") { session.screenshot() }?.let { write(ids.stepId(), owner, ArtifactType.SCREENSHOT, it) }

    private suspend fun write(
        step: StepId,
        owner: String,
        type: ArtifactType,
        bytes: ByteArray,
    ): ArtifactId {
        val record = artifacts.write(explorationId.evidenceKey, step, owner, type, bytes)
        records.saveArtifact(record)
        return record.artifactId
    }

    private suspend fun <T> optional(
        what: String,
        block: suspend () -> T,
    ): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: BrowserActionException) {
            logger.warn { "Could not take the $what of $explorationId: ${e.message}" }
            null
        }

    private companion object {
        const val MAX_BODY_CHARS = 4_000
        val BOT_CHECK_WAIT = 20.seconds
    }
}
