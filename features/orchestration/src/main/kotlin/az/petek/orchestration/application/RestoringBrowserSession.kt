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

package az.petek.orchestration.application

import az.petek.browser.domain.AccessFacts
import az.petek.browser.domain.BasketFacts
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserContextLostException
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.DialogEvent
import az.petek.browser.domain.DownloadedFile
import az.petek.browser.domain.FormField
import az.petek.browser.domain.HttpProbeResult
import az.petek.browser.domain.LayerFact
import az.petek.browser.domain.ListFacts
import az.petek.browser.domain.LookRequest
import az.petek.browser.domain.NetworkObservation
import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.OpenedPage
import az.petek.browser.domain.PageFacts
import az.petek.browser.domain.PageHealth
import az.petek.browser.domain.PageLook
import az.petek.browser.domain.PageSnapshot
import az.petek.browser.domain.PageTiming
import az.petek.browser.domain.RangeFilter
import az.petek.browser.domain.RequestsUnknownException
import az.petek.browser.domain.TextRows
import az.petek.browser.domain.TextWatch
import az.petek.browser.domain.Viewport
import az.petek.browser.domain.WaitOutcome
import az.petek.browser.domain.WindowPlace
import az.petek.core.time.HarnessClock
import az.petek.core.time.HarnessTimestamp
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration

/**
 * A tester's session that survives a crashed browser context (docs/PLAN.md Faza 3): when a call fails with
 * [BrowserContextLostException], [reopen] gives a new context for the same identity (with its saved `storage_state`
 * when the tester had signed in, so it is still signed in), the page the tester was on is opened again, [onRestored]
 * records it, and the call is made once more, unless it acts on a page that stopped answering ([BrowserContextLostException.started]). At most [maxRestores] times per run; after that the loss is final and
 * the exception reaches the caller as before. The old context is closed quietly. Every other failure passes through.
 *
 * A new context that cannot hold back what the lost one held ([holdWrites]) stays on its empty page: nothing is opened or
 * pressed there until [releaseWrites], which opens the page, or a [holdWrites] that succeeds.
 */
internal class RestoringBrowserSession(
    initial: BrowserSession,
    private val reopen: suspend () -> BrowserSession,
    private val onRestored: suspend (restored: Int, reason: String, url: String?) -> Unit,
    private val clock: HarnessClock,
    private val maxRestores: Int = DEFAULT_MAX_RESTORES,
) : BrowserSession {
    @Volatile
    private var restoredAt: HarnessTimestamp? = null

    @Volatile
    private var current: BrowserSession = initial

    @Volatile
    private var lastUrl: String? = null

    /** What the session was asked to hold back ([holdWrites]); a new context must not let it out. */
    @Volatile
    private var held: Set<String>? = null

    /** Whether the new context lets out what was to be held: it must not get to a page then. */
    @Volatile
    private var lets = false

    /** What the session was told to keep off ([keepOff]); a new context must not open it either. */
    private val keptOff = CopyOnWriteArrayList<Triple<String, Boolean, (String) -> Boolean>>()

    /** The window size asked for last: a new context starts with its own. */
    @Volatile
    private var screen: Viewport? = null

    private val restoring = Mutex()
    private var restores = 0

    /** The session calls go to right now (a restored one after a crash). */
    val active: BrowserSession get() = current

    override val label: String get() = current.label

    private suspend fun <T> guarded(call: suspend (BrowserSession) -> T): T {
        val used = current
        return try {
            call(used)
        } catch (e: BrowserContextLostException) {
            if (!restore(used, e)) throw e
            // The browser is opened again even for a step that was cancelled; what the step wanted is not done any more.
            currentCoroutineContext().ensureActive()
            call(current)
        }
    }

    /**
     * [call] acts on the page, so it may have written something before the page stopped answering: the browser is opened
     * again, but the call is not made twice.
     */
    private suspend fun <T> acting(call: suspend (BrowserSession) -> T): T =
        reaching { session ->
            try {
                call(session)
            } catch (e: BrowserContextLostException) {
                if (!e.started || !restore(session, e)) throw e
                throw BrowserActionException("${e.message}; it is not known whether it was done, so it was not done again", e)
            }
        }

    /** [call] may make a page send something, so it waits until the browser holds that back or need not any more. */
    private suspend fun <T> reaching(call: suspend (BrowserSession) -> T): T =
        guarded { session ->
            if (lets) throw BrowserActionException(LETS_OUT)
            call(session)
        }

    /** True when a new context is in place (by this call or by a concurrent one that saw the same loss). */
    private suspend fun restore(
        lost: BrowserSession,
        cause: BrowserContextLostException,
    ): Boolean =
        restoring.withLock {
            if (current !== lost) return@withLock true
            if (restores >= maxRestores) return@withLock false
            restores++
            // A step that is cancelled meanwhile must not leave the tester a closed browser, or one without its guards.
            withContext(NonCancellable) { replace(lost, cause) }
            true
        }

    private suspend fun replace(
        lost: BrowserSession,
        cause: BrowserContextLostException,
    ) {
        runCatching { lost.close() }
        val fresh = reopen()
        val holds =
            try {
                // Before the page is opened: it may write, or lead to a closed one, as it opens.
                keptOff.forEach { (host, frames, closed) -> fresh.keepOff(host, frames, closed) }
                held?.let { fresh.holdWrites(it) } != false
            } catch (e: BrowserActionException) {
                runCatching { fresh.close() }
                throw e
            }
        // Shut before anybody can reach the new browser, opened only after it.
        if (!holds) lets = true
        current = fresh
        restoredAt = clock.now()
        lets = !holds
        screen?.let { runCatching { fresh.resizeViewport(it.width, it.height) } }
        val url = lastUrl.takeIf { holds }
        if (url != null) runCatching { fresh.navigate(url) }
        onRestored(restores, cause.message.orEmpty(), url)
        if (lets) throw BrowserActionException(LETS_OUT, cause)
    }

    private fun reopenedSince(since: HarnessTimestamp): Boolean = restoredAt?.let { it.monotonicNanos >= since.monotonicNanos } == true

    override suspend fun navigate(pathOrUrl: String) {
        // An empty page sends nothing, and is where a browser that lets writes out waits for its page.
        if (lets && pathOrUrl == EMPTY_PAGE) return
        reaching { it.navigate(pathOrUrl) }
        lastUrl = pathOrUrl
    }

    override suspend fun snapshot(): PageSnapshot = guarded { it.snapshot() }

    override suspend fun click(ref: Int) = acting { it.click(ref) }

    override suspend fun press(
        ref: Int,
        key: String,
    ) = acting { it.press(ref, key) }

    override fun takeDownloadNote(): String? = current.takeDownloadNote()

    // What the lost browser had brought is gone with it, and "no file" would blame the site for that.
    override suspend fun downloads(
        since: HarnessTimestamp,
        patience: Duration,
        named: Regex?,
    ): List<DownloadedFile> {
        if (reopenedSince(since)) {
            throw BrowserActionException("the browser was opened again meanwhile, so the files it had brought are not known")
        }
        return current.downloads(since, patience, named)
    }

    override suspend fun fill(
        ref: Int,
        text: String,
        submit: Boolean,
    ) = acting { it.fill(ref, text, submit) }

    override suspend fun select(
        ref: Int,
        option: String,
    ) = acting { it.select(ref, option) }

    override suspend fun clickSelector(selector: String) = acting { it.clickSelector(selector) }

    override suspend fun hoverSelector(selector: String) = reaching { it.hoverSelector(selector) }

    override suspend fun doubleClickSelector(selector: String) = acting { it.doubleClickSelector(selector) }

    override suspend fun keepOff(
        host: String,
        frames: Boolean,
        closed: (pathAndQuery: String) -> Boolean,
    ) {
        guarded { it.keepOff(host, frames, closed) }
        keptOff += Triple(host, frames, closed)
    }

    override suspend fun takeKeptOff(): String? = guarded { it.takeKeptOff() }

    override suspend fun lookBehind(
        selector: String,
        typed: Map<String, String>,
    ) = reaching { it.lookBehind(selector, typed) }

    override suspend fun endLookBehind(): List<String> = guarded { it.endLookBehind() }

    override suspend fun upload(
        ref: Int,
        file: Path,
    ) = acting { it.upload(ref, file) }

    override suspend fun uploadSelector(
        selector: String,
        file: Path,
    ) = acting { it.uploadSelector(selector, file) }

    override suspend fun pressSelector(
        selector: String,
        key: String,
    ) = acting { it.pressSelector(selector, key) }

    override suspend fun fillSelector(
        selector: String,
        text: String,
    ) = acting { it.fillSelector(selector, text) }

    override suspend fun selectSelector(
        selector: String,
        option: String,
    ) = acting { it.selectSelector(selector, option) }

    override suspend fun readText(selector: String): String? = guarded { it.readText(selector) }

    override suspend fun fieldValue(selector: String): String? = guarded { it.fieldValue(selector) }

    override suspend fun readAttribute(
        selector: String,
        attribute: String,
    ): String? = guarded { it.readAttribute(selector, attribute) }

    override suspend fun waitForText(
        text: String,
        timeout: Duration,
        exact: Boolean,
    ): WaitOutcome = guarded { it.waitForText(text, timeout, exact) }

    override suspend fun waitForSelector(
        selector: String,
        timeout: Duration,
    ): WaitOutcome = guarded { it.waitForSelector(selector, timeout) }

    override suspend fun isTextVisible(
        text: String,
        exact: Boolean,
    ): Boolean = guarded { it.isTextVisible(text, exact) }

    // A watch lives in the page: after a restore the new context has none, and stopTextWatch says it is lost.
    override suspend fun watchText(
        key: String,
        text: String,
        exact: Boolean,
    ): TextWatch = guarded { it.watchText(key, text, exact) }

    override suspend fun stopTextWatch(key: String): TextWatch = guarded { it.stopTextWatch(key) }

    override suspend fun isSelectorVisible(selector: String): Boolean = guarded { it.isSelectorVisible(selector) }

    override suspend fun count(selector: String): Int = guarded { it.count(selector) }

    override suspend fun currentUrl(): String = guarded { it.currentUrl() }.also { if (!lets) lastUrl = it }

    override suspend fun screenshot(): ByteArray = guarded { it.screenshot() }

    override suspend fun accessibilitySnapshot(): String = guarded { it.accessibilitySnapshot() }

    override suspend fun domSnapshot(): String = guarded { it.domSnapshot() }

    override suspend fun saveStorageState(path: Path) = guarded { it.saveStorageState(path) }

    override suspend fun setCorrelationId(id: String?) = guarded { it.setCorrelationId(id) }

    override suspend fun request(
        method: String,
        path: String,
        body: String?,
    ): HttpProbeResult = acting { it.request(method, path, body) }

    override suspend fun networkObservation(): NetworkObservation = guarded { it.networkObservation() }

    override suspend fun drainDialogs(): List<DialogEvent> = guarded { it.drainDialogs() }

    // What the lost browser had sent is gone with it, and "nothing was sent" would be said of a form that was.
    override suspend fun mutations(since: HarnessTimestamp): List<ObservedMutation> {
        val sent = guarded { it.mutations(since) }
        if (reopenedSince(since)) {
            throw RequestsUnknownException("the browser was opened again meanwhile, so the requests it had sent are not known", sent)
        }
        return sent
    }

    override suspend fun health(
        since: HarnessTimestamp,
        slowAfter: Duration,
    ): PageHealth = guarded { it.health(since, slowAfter) }

    override suspend fun links(): List<String> = guarded { it.links() }

    override suspend fun goBack(): Boolean = reaching { it.goBack() }

    override suspend fun clearCookies() = guarded { it.clearCookies() }

    override suspend fun forgetSignIn() = guarded { it.forgetSignIn() }

    override suspend fun horizontalOverflow(
        width: Int,
        height: Int,
    ): Int? = guarded { it.horizontalOverflow(width, height) }

    override suspend fun resizeViewport(
        width: Int,
        height: Int,
    ): Viewport? = guarded { it.resizeViewport(width, height) }.also { screen = Viewport(width, height) }

    override suspend fun windowPlace(
        selector: String?,
        text: String?,
    ): WindowPlace? = guarded { it.windowPlace(selector, text) }

    override suspend fun pageFacts(): PageFacts? = guarded { it.pageFacts() }

    override suspend fun accessFacts(): AccessFacts? = guarded { it.accessFacts() }

    override suspend fun basketFacts(): BasketFacts? = guarded { it.basketFacts() }

    override suspend fun layersOutside(): List<LayerFact> = guarded { it.layersOutside() }

    override suspend fun rowsWith(text: String): TextRows? = guarded { it.rowsWith(text) }

    override suspend fun listFacts(wanted: String?): ListFacts? = guarded { it.listFacts(wanted) }

    override suspend fun rangeFilters(): List<RangeFilter> = guarded { it.rangeFilters() }

    override suspend fun holdWrites(asked: Set<String>): Boolean =
        guarded { it.holdWrites(asked) }.also {
            held = asked.takeIf { _ -> it }
            if (it) lets = false
        }

    override suspend fun stillHoldsWrites(): Boolean = guarded { !lets && it.stillHoldsWrites() }

    override suspend fun stoppedWrites(): List<String> = guarded { it.stoppedWrites() }

    override suspend fun releaseWrites() {
        held = null
        guarded { it.releaseWrites() }
        if (!lets) return
        lets = false
        lastUrl?.let { url -> runCatching { current.navigate(url) } }
    }

    override suspend fun formFields(submitSelector: String): List<FormField>? = guarded { it.formFields(submitSelector) }

    override suspend fun reload() = reaching { it.reload() }

    override suspend fun pageTiming(): PageTiming? = guarded { it.pageTiming() }

    // A page of a lost context is gone with it: nothing to open again for.
    override suspend fun takeOpenedPages(): List<OpenedPage> = current.takeOpenedPages()

    override suspend fun look(request: LookRequest): PageLook? = guarded { it.look(request) }

    override suspend fun close() = current.close()

    companion object {
        const val DEFAULT_MAX_RESTORES = 2
        private const val EMPTY_PAGE = "about:blank"
        private const val LETS_OUT = "the browser was opened anew and can no longer keep the page from changing something"
    }
}
