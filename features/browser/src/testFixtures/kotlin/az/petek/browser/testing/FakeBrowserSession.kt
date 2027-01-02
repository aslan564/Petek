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

package az.petek.browser.testing

import az.petek.browser.domain.AccessFacts
import az.petek.browser.domain.BasketFacts
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.ButtonTrial
import az.petek.browser.domain.DialogEvent
import az.petek.browser.domain.DialogType
import az.petek.browser.domain.DownloadedFile
import az.petek.browser.domain.FormField
import az.petek.browser.domain.HttpProbeResult
import az.petek.browser.domain.LookRequest
import az.petek.browser.domain.NetworkObservation
import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.OpenedPage
import az.petek.browser.domain.PageControl
import az.petek.browser.domain.PageControls
import az.petek.browser.domain.PageFacts
import az.petek.browser.domain.PageHealth
import az.petek.browser.domain.PageLook
import az.petek.browser.domain.PageSnapshot
import az.petek.browser.domain.PageTiming
import az.petek.browser.domain.PressAnswer
import az.petek.browser.domain.TextRows
import az.petek.browser.domain.TextWatch
import az.petek.browser.domain.Viewport
import az.petek.browser.domain.WaitOutcome
import az.petek.browser.domain.WindowPlace
import az.petek.core.time.HarnessClock
import az.petek.core.time.HarnessTimestamp
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration

/**
 * In-memory browser for unit tests. Tests set [snapshotProvider], [visibleTexts], [selectorTexts] and
 * [httpResponses]; every call is appended to [actions] as a readable string (e.g. `click 3`, `fillSelector #x=abc`).
 * Dialogs: [openDialog] queues one for [drainDialogs]; [onAction] lets a dialog appear as the effect of an action.
 * Requests: [observedMutations] is what [mutations] reads (filtered by time); [mutated] adds one at the clock's now.
 * Reading mutations is not an action and is not listed in [actions].
 * Text watches: [showText] makes a text visible at the clock's now; a watch started before sees it at that time, one
 * started while the text is visible already answers [TextWatch.WasThere]; [navigate] ends every watch like a new page
 * does; [canWatch] false plays a session that cannot watch. Watching is not an action either; [watched] lists the watches.
 */
class FakeBrowserSession(
    override val label: String = "fake",
    private val clock: HarnessClock? = null,
) : BrowserSession {
    val actions = CopyOnWriteArrayList<String>()
    var url: String = "about:blank"
    var snapshotProvider: () -> PageSnapshot = { PageSnapshot(url, "", emptyList(), "") }
    val visibleTexts: MutableSet<String> =
        java.util.concurrent.ConcurrentHashMap
            .newKeySet()
    val visibleSelectors: MutableSet<String> =
        java.util.concurrent.ConcurrentHashMap
            .newKeySet()
    val selectorTexts = java.util.concurrent.ConcurrentHashMap<String, String>()
    val attributes = java.util.concurrent.ConcurrentHashMap<Pair<String, String>, String>()
    val counts = java.util.concurrent.ConcurrentHashMap<String, Int>()
    val httpResponses = java.util.concurrent.ConcurrentHashMap<String, HttpProbeResult>()
    var observation = NetworkObservation(emptySet(), emptyList())

    /** The label of the option a list really chooses for the one asked for; the same by default. */
    var chosenOption: (String) -> String = { it }
    var failOn: ((String) -> Boolean) = { false }
    var closed = false
    private val pendingDialogs = ArrayList<DialogEvent>()

    /** The mutating requests "the page sent"; tests add to it directly or through [mutated]. */
    val observedMutations = CopyOnWriteArrayList<ObservedMutation>()

    private fun record(action: String) {
        if (failOn(action)) throw BrowserActionException("scripted failure: $action")
        actions += action
        onAction(action)
    }

    /** Where the site sends whoever asks for an address. */
    val redirects = ConcurrentHashMap<String, String>()

    override suspend fun navigate(pathOrUrl: String) {
        record("navigate $pathOrUrl")
        url = redirects[pathOrUrl] ?: pathOrUrl
        // A new page: the watches of the old one are gone with it.
        watches.clear()
    }

    override suspend fun snapshot(): PageSnapshot = snapshotProvider()

    override suspend fun click(ref: Int) = record("click $ref")

    override suspend fun press(
        ref: Int,
        key: String,
    ) = record("press $ref=$key")

    override suspend fun fill(
        ref: Int,
        text: String,
        submit: Boolean,
    ) = record("fill $ref=$text" + if (submit) " +submit" else "")

    override suspend fun select(
        ref: Int,
        option: String,
    ): String {
        record("select $ref=$option")
        return chosenOption(option)
    }

    override suspend fun clickSelector(selector: String) = record("clickSelector $selector")

    override suspend fun doubleClickSelector(selector: String) = record("doubleClickSelector $selector")

    override suspend fun lookBehind(
        selector: String,
        typed: Map<String, String>,
    ) = record("lookBehind $selector")

    /** What [keepOff] was asked for: the host and which of its paths. */
    val keptOff = CopyOnWriteArrayList<Pair<String, (String) -> Boolean>>()

    /** The closed path the page "wanted to open"; [takeKeptOff] gives it once. */
    @Volatile
    var wantedClosed: String? = null

    override suspend fun keepOff(
        host: String,
        closed: (pathAndQuery: String) -> Boolean,
    ) {
        keptOff += host to closed
    }

    override suspend fun takeKeptOff(): String? = wantedClosed.also { wantedClosed = null }

    override suspend fun upload(
        ref: Int,
        file: Path,
    ) = record("upload [$ref] ${file.fileName}")

    override suspend fun uploadSelector(
        selector: String,
        file: Path,
    ) = record("uploadSelector $selector ${file.fileName}")

    override suspend fun hoverSelector(selector: String) = record("hoverSelector $selector")

    override suspend fun pressSelector(
        selector: String,
        key: String,
    ) = record("pressSelector $selector=$key")

    override suspend fun fillSelector(
        selector: String,
        text: String,
    ) = record("fillSelector $selector=$text")

    override suspend fun selectSelector(
        selector: String,
        option: String,
    ): String {
        record("selectSelector $selector=$option")
        return chosenOption(option)
    }

    override suspend fun readText(selector: String): String? = selectorTexts[selector]

    /** What stands in a field, by selector. */
    val fieldValues = ConcurrentHashMap<String, String>()

    override suspend fun fieldValue(selector: String): String? = fieldValues[selector]

    override suspend fun readAttribute(
        selector: String,
        attribute: String,
    ): String? = attributes[selector to attribute]

    override suspend fun waitForText(
        text: String,
        timeout: Duration,
        exact: Boolean,
    ): WaitOutcome = isTextVisible(text, exact).let { WaitOutcome(it, if (it) clock?.now() else null) }

    override suspend fun waitForSelector(
        selector: String,
        timeout: Duration,
    ): WaitOutcome = WaitOutcome(selector in visibleSelectors, if (selector in visibleSelectors) clock?.now() else null)

    /** Texts the page shows only as a part of longer words (`Ad` in `Soyad`): found, but not as whole words. */
    val insideWords: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override suspend fun isTextVisible(
        text: String,
        exact: Boolean,
    ): Boolean = text in visibleTexts || (!exact && text in insideWords)

    /** When each text became visible through [showText]. */
    val shownAt = ConcurrentHashMap<String, HarnessTimestamp>()

    /** Every watch started, as `key` to `text`, in order. */
    val watched = CopyOnWriteArrayList<Pair<String, String>>()

    /** False plays a session that cannot watch the page: every watch is [TextWatch.Lost]. */
    @Volatile
    var canWatch: Boolean = true

    private class Watch(
        val text: String,
        val armedAt: HarnessTimestamp,
        val before: Boolean,
    )

    private val watches = ConcurrentHashMap<String, Watch>()

    /** The keys of the watches running now: started, not stopped, the page not left. */
    val activeWatches: Set<String> get() = watches.keys.toSet()

    /** The page shows [text] from now on (the clock's now), as a live update would. */
    fun showText(text: String) {
        shownAt[text] = now()
        visibleTexts += text
    }

    override suspend fun watchText(
        key: String,
        text: String,
        exact: Boolean,
    ): TextWatch {
        if (!canWatch) return TextWatch.Lost
        watched += key to text
        val before = isTextVisible(text, exact)
        watches[key] = Watch(text, now(), before)
        return if (before) TextWatch.WasThere else TextWatch.NotYet
    }

    override suspend fun stopTextWatch(key: String): TextWatch {
        val watch = watches.remove(key) ?: return TextWatch.Lost
        return when {
            watch.before -> TextWatch.WasThere
            watch.text !in visibleTexts -> TextWatch.NotYet
            else -> TextWatch.Seen(shownAt[watch.text]?.takeIf { it.monotonicNanos >= watch.armedAt.monotonicNanos } ?: now())
        }
    }

    private fun now(): HarnessTimestamp = clock?.now() ?: HarnessTimestamp(Instant.EPOCH, 0)

    override suspend fun isSelectorVisible(selector: String): Boolean = selector in visibleSelectors

    override suspend fun count(selector: String): Int = counts[selector] ?: 0

    override suspend fun currentUrl(): String = url

    /** What [rowsWith] answers for a text; null (not readable) unless set. [onReload] may change it, as a server would. */
    val rows = ConcurrentHashMap<String, TextRows>()
    var onReload: () -> Unit = {}

    override suspend fun rowsWith(text: String): TextRows? = rows[text]

    override suspend fun reload() {
        record("reload")
        onReload()
    }

    /** The fields beside a button, by its selector. */
    val forms = ConcurrentHashMap<String, List<FormField>>()

    override suspend fun formFields(submitSelector: String): List<FormField>? = forms[submitSelector]

    override suspend fun screenshot(): ByteArray = "png:$label:$url".toByteArray()

    override suspend fun accessibilitySnapshot(): String = "- document \"$url\""

    override suspend fun domSnapshot(): String = "<html data-url=\"$url\"></html>"

    override suspend fun saveStorageState(path: Path) = record("saveStorageState $path")

    /** Correlation ids the harness tagged the session's requests with, in order (kept apart from [actions]). */
    val correlationIds = CopyOnWriteArrayList<String?>()

    override suspend fun setCorrelationId(id: String?) {
        correlationIds += id
    }

    override suspend fun request(
        method: String,
        path: String,
        body: String?,
    ): HttpProbeResult {
        record("request $method $path")
        return httpResponses["$method $path"] ?: HttpProbeResult(404, "")
    }

    override suspend fun networkObservation(): NetworkObservation = observation

    /** Simulates the page opening a dialog that the session accepted; reported once by [drainDialogs]. */
    fun openDialog(
        type: DialogType,
        message: String,
    ) {
        val at = clock?.now() ?: HarnessTimestamp(Instant.EPOCH, 0)
        synchronized(pendingDialogs) { pendingDialogs += DialogEvent(type, message, at) }
    }

    /** Called before a recorded action runs (e.g. `click 3`) so a test can open a dialog "caused" by that action. */
    var onAction: (String) -> Unit = {}

    override suspend fun drainDialogs(): List<DialogEvent> =
        synchronized(pendingDialogs) {
            val drained = pendingDialogs.toList()
            pendingDialogs.clear()
            drained
        }

    /** Simulates the page sending a mutating request that the target answered with [status], seen now. */
    fun mutated(
        method: String,
        path: String,
        status: Int,
        origin: String? = null,
    ): ObservedMutation {
        val at = clock?.now() ?: HarnessTimestamp(Instant.EPOCH, 0)
        return ObservedMutation(method.uppercase(), path, status, at, origin).also { observedMutations += it }
    }

    /** When set, [mutations] throws it, as a broken session would. */
    @Volatile
    var mutationsFailure: Exception? = null

    override suspend fun mutations(since: HarnessTimestamp): List<ObservedMutation> {
        mutationsFailure?.let { throw it }
        return observedMutations.filter { it.at.monotonicNanos >= since.monotonicNanos }
    }

    /** What [health] reports, whatever the window; tests set it to play a broken page. */
    @Volatile
    var pageHealth: PageHealth = PageHealth.NONE

    /** The links of the page, per URL; [links] answers those of the current [url]. */
    val pageLinks = ConcurrentHashMap<String, List<String>>()

    /** Overflow reported by [horizontalOverflow]; null plays a session that cannot measure. */
    @Volatile
    var overflow: Int? = 0

    /** What [downloads] lists, whatever moment is asked from. */
    @Volatile var downloaded: List<DownloadedFile> = emptyList()

    /** Every call of [downloads]: the name asked for, and how many [actions] had been done by then. */
    val downloadsAsked: MutableList<Pair<String?, Int>> = CopyOnWriteArrayList()

    /** What [downloads] throws instead, when set. */
    @Volatile var downloadsFail: Exception? = null

    override suspend fun downloads(
        since: HarnessTimestamp,
        patience: Duration,
        named: Regex?,
    ): List<DownloadedFile> {
        downloadsAsked += named?.pattern to actions.size
        return downloadsFail?.let { throw it } ?: downloaded
    }

    override suspend fun health(
        since: HarnessTimestamp,
        slowAfter: Duration,
    ): PageHealth = pageHealth.copy(slowResponses = pageHealth.slowResponses.filter { it.millis >= slowAfter.inWholeMilliseconds })

    override suspend fun links(): List<String> = pageLinks[url].orEmpty()

    override suspend fun goBack(): Boolean {
        record("back")
        val previous = actions.filter { it.startsWith("navigate ") }.dropLast(1).lastOrNull() ?: return false
        url = previous.removePrefix("navigate ")
        return true
    }

    override suspend fun clearCookies() = record("clearCookies")

    override suspend fun forgetSignIn() = record("forgetSignIn")

    /** The viewport [resizeViewport] set last; starts as a desktop browser's. */
    @Volatile
    var viewport: Viewport = Viewport(1280, 720)

    override suspend fun resizeViewport(
        width: Int,
        height: Int,
    ): Viewport {
        record("resize ${width}x$height")
        val before = viewport
        viewport = Viewport(width, height)
        return before
    }

    /** What [windowPlace] answers, one after another and then the last again; empty plays a session that cannot tell. */
    val places = CopyOnWriteArrayList<WindowPlace>()

    override suspend fun windowPlace(
        selector: String?,
        text: String?,
    ): WindowPlace? = if (places.size > 1) places.removeFirst() else places.firstOrNull()

    override suspend fun horizontalOverflow(
        width: Int,
        height: Int,
    ): Int? {
        record("viewport ${width}x$height")
        return overflow
    }

    /** Facts of the page at each address; [facts] for any other. */
    val pageFactsByUrl = ConcurrentHashMap<String, PageFacts>()
    var facts: PageFacts? = null

    /** Facts answered first, one for each look, before [facts]. */
    val factsInTurn = ArrayDeque<PageFacts>()

    override suspend fun pageFacts(): PageFacts? = factsInTurn.removeFirstOrNull() ?: pageFactsByUrl[url] ?: facts

    /** What [accessFacts] reports for every page. */
    var access: AccessFacts? = null

    override suspend fun accessFacts(): AccessFacts? = access

    /** What [basketFacts] reports for every page. */
    var basket: BasketFacts? = null

    override suspend fun basketFacts(): BasketFacts? = basket

    /** The controls [buttonTrial] reads on each page, by its URL, else [controls]; both null play a browser that has no trials. */
    val controlsByUrl = ConcurrentHashMap<String, PageControls>()
    var controls: PageControls? = null

    /** What came of pressing each selector in a trial, one answer after another, the last one staying; none: nothing happened. */
    val pressAnswers = ConcurrentHashMap<String, List<PressAnswer?>>()

    /** The place of a trial's opening, counted from one, that breaks the browser; null when none does. */
    var trialBreaksAt: Int? = null

    /** Where a trial's opening ends up, by its place, for one that does not stay on the page asked for. */
    val trialLands = ConcurrentHashMap<Int, String>()

    override suspend fun buttonTrial(): ButtonTrial? =
        if ((controls == null && controlsByUrl.isEmpty()) || redirects.containsValue(url)) null else FakeButtonTrial()

    private inner class FakeButtonTrial : ButtonTrial {
        private var opened = 0
        private var there = PageControls(emptyList())

        override suspend fun open(
            address: String,
            watched: Duration,
        ): PageControls {
            if (++opened == trialBreaksAt) throw BrowserActionException("the browser went away")
            record("open a trial of $address")
            there =
                (controlsByUrl[address] ?: controls ?: PageControls(emptyList())).let {
                    it.copy(
                        address =
                            trialLands[opened] ?: it.address.ifEmpty { address },
                    )
                }
            return there
        }

        override suspend fun controls(): List<PageControl> = there.controls

        override suspend fun press(
            selector: String,
            within: Duration,
        ): PressAnswer? {
            record("press $selector in a trial")
            val answers = pressAnswers[selector] ?: return null
            if (answers.size > 1) pressAnswers[selector] = answers.drop(1)
            return answers.first()
        }

        override fun close() = record("throw the trial away")
    }

    /** What [pageTiming] reports for the current page, by URL, else [timing]; null plays a session that cannot read it. */
    val pageTimingByUrl = ConcurrentHashMap<String, PageTiming>()
    var timing: PageTiming? = null

    override suspend fun pageTiming(): PageTiming? = pageTimingByUrl[url] ?: timing

    /** What the next [takeOpenedPages] gives, once; [openedPagesFailure] plays a session that cannot read them. */
    val openedPages = CopyOnWriteArrayList<OpenedPage>()
    var openedPagesFailure: Exception? = null

    override suspend fun takeOpenedPages(): List<OpenedPage> {
        openedPagesFailure?.let { throw it }
        return openedPages.toList().also { openedPages.clear() }
    }

    /** What [look] gives for the current page, by URL, else [look]; null plays a session that cannot take looks. */
    val lookByUrl = ConcurrentHashMap<String, PageLook>()
    var pageLook: PageLook? = null

    /** Every look asked for, in order. */
    val lookRequests = CopyOnWriteArrayList<LookRequest>()

    /** Thrown by [look] when set, e.g. a [BrowserActionException]. */
    var lookFailure: Exception? = null

    override suspend fun look(request: LookRequest): PageLook? {
        lookRequests += request
        lookFailure?.let { throw it }
        return lookByUrl[url] ?: pageLook
    }

    override suspend fun close() {
        closed = true
    }
}
