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
import az.petek.browser.domain.BrowserContextLostException
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.PageSnapshot
import az.petek.browser.domain.awaitDrawn
import az.petek.browser.domain.isBotCheck
import az.petek.browser.domain.saysLoading
import az.petek.browser.domain.showsOnlyLoading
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
import az.petek.explorer.domain.UrlPatterns
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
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
 * the page's, not that of a check before it. [came] is false when a route after the `#` went on showing the page before it,
 * [loading] when the page still says that something loads, [onlyLoading] when it says nothing else.
 */
internal data class PageLoad(
    val millis: Long,
    val shown: Boolean,
    val since: HarnessTimestamp,
    val botCheck: Boolean = false,
    val came: Boolean = true,
    val loading: Boolean = false,
    val onlyLoading: Boolean = false,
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

    /** A part of the site that never stops loading is not waited out again on every page that shows it. */
    @Volatile
    private var partLoads = false

    /**
     * Navigates, waits for the page to show something (see [settle]) and returns the time until then in milliseconds:
     * what a visitor waits for, not only the document's `load` event. A page that stays empty took what its own load
     * took: the wait after it is the explorer's, not the site's. A bot check is given time to pass by itself, never answered.
     */
    suspend fun load(
        session: BrowserSession,
        url: URI,
    ): PageLoad {
        val before = beforeRoute(session, url)
        val start = clock.now()
        session.navigate(url.toString())
        val loaded = clock.now()
        if (before != null && !leaves(session, before)) {
            return PageLoad(start.elapsedUntil(loaded).inWholeMilliseconds, shown = true, start, came = false)
        }
        var drawn = loaded
        val shown = settle(session) { drawn = clock.now() }
        val now = if (shown) stillLoading(session) { drawn = clock.now() } else null
        val millis = start.elapsedUntil(if (shown) drawn else loaded).inWholeMilliseconds
        if (optional("snapshot") { session.snapshot().isBotCheck } != true) {
            return PageLoad(millis, shown, start, loading = now?.saysLoading == true, onlyLoading = now?.showsOnlyLoading == true)
        }
        val wait = if (checkStays) Duration.ZERO else BOT_CHECK_WAIT
        checkStays = optional("snapshot") { session.staysOnBotCheck(wait) } ?: false
        if (checkStays) return PageLoad(millis, shown, start, botCheck = true)
        val passed = clock.now()
        return PageLoad(millis, settle(session) {}, passed)
    }

    /** What the page shows before it goes to [url], when only the route after the `#` changes: the browser loads nothing then. */
    private suspend fun beforeRoute(
        session: BrowserSession,
        url: URI,
    ): PageSnapshot? {
        if (UrlPatterns.routeOf(url) == null) return null
        val at = optional("address") { session.currentUrl() } ?: return null
        val sameDocument = at != url.toString() && documentOf(at) == documentOf(url.toString())
        return if (sameDocument) optional("snapshot") { session.snapshot() } else null
    }

    private fun documentOf(address: String): String = address.substringBefore('#').trimEnd('/')

    /** Waits until the page no longer shows what it did [before]; false when it still does after [settleTimeout]. */
    private suspend fun leaves(
        session: BrowserSession,
        before: PageSnapshot,
    ): Boolean {
        var waited = Duration.ZERO
        while (true) {
            val now = optional("snapshot") { session.snapshot() } ?: return true
            if (shownBy(now) != shownBy(before)) return true
            if (waited >= settleTimeout) return false
            delay(settlePoll)
            waited += settlePoll
        }
    }

    private fun shownBy(page: PageSnapshot) = Triple(page.title, page.visibleText, page.elements.map { it.role to it.name })

    /** A page that says it is loading gets more time, once more [LOADING_WAIT]; returns what it shows then, or null when it had come. */
    private suspend fun stillLoading(
        session: BrowserSession,
        changed: () -> Unit,
    ): PageSnapshot? {
        val shown = optional("snapshot") { session.snapshot() }?.takeIf { it.saysLoading && !it.isBotCheck } ?: return null
        if (partLoads && !shown.showsOnlyLoading) return shown
        optional("snapshot") { session.awaitDrawn(LOADING_WAIT, settlePoll, empty = LOADING_WAIT, changed = changed) }
        val now = optional("snapshot") { session.snapshot() }?.takeIf { it.saysLoading } ?: return null
        if (!now.showsOnlyLoading) partLoads = true
        return now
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
        } catch (e: BrowserContextLostException) {
            throw e
        } catch (e: BrowserActionException) {
            logger.warn { "Could not take the $what of $explorationId: ${e.message}" }
            null
        }

    private companion object {
        const val MAX_BODY_CHARS = 4_000
        val BOT_CHECK_WAIT = 20.seconds
        val LOADING_WAIT = 6.seconds
    }
}
