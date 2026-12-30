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
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.ButtonTrial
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
import az.petek.core.time.HarnessTimestamp
import java.nio.file.Path
import kotlin.time.Duration

/**
 * The session an agent gets from the runner: every browser call it makes (observe or act) is a sign of life for the
 * [InactivityWatchdog], reported when the call starts and when it returns. This keeps the watchdog meaningful on its
 * own, independent of how the composition root wires the agent's evidence recorder ([ProgressTrackingRecorder] adds
 * recorded evidence as a second source): an agent that keeps driving its browser is never blocked, while one stuck in
 * a single call or outside the browser (a hung LLM request) is. Closing the session is the runner's job and is not
 * progress.
 */
internal class ProgressReportingSession(
    private val delegate: BrowserSession,
    private val onProgress: () -> Unit,
) : BrowserSession by delegate {
    private inline fun <T> tracked(call: () -> T): T {
        onProgress()
        return try {
            call()
        } finally {
            onProgress()
        }
    }

    override suspend fun navigate(pathOrUrl: String) = tracked { delegate.navigate(pathOrUrl) }

    override suspend fun snapshot(): PageSnapshot = tracked { delegate.snapshot() }

    // A look waits for the page to settle, seconds at a time: a sign of life when it starts and when it ends.
    override suspend fun look(request: LookRequest): PageLook? = tracked { delegate.look(request) }

    // A large file is waited for.
    override suspend fun downloads(
        since: HarnessTimestamp,
        patience: Duration,
        named: Regex?,
    ): List<DownloadedFile> = tracked { delegate.downloads(since, patience, named) }

    override suspend fun click(ref: Int) = tracked { delegate.click(ref) }

    override suspend fun fill(
        ref: Int,
        text: String,
        submit: Boolean,
    ) = tracked { delegate.fill(ref, text, submit) }

    override suspend fun select(
        ref: Int,
        option: String,
    ) = tracked { delegate.select(ref, option) }

    override suspend fun clickSelector(selector: String) = tracked { delegate.clickSelector(selector) }

    override suspend fun doubleClickSelector(selector: String) = tracked { delegate.doubleClickSelector(selector) }

    override suspend fun upload(
        ref: Int,
        file: Path,
    ) = tracked { delegate.upload(ref, file) }

    override suspend fun uploadSelector(
        selector: String,
        file: Path,
    ) = tracked { delegate.uploadSelector(selector, file) }

    override suspend fun fillSelector(
        selector: String,
        text: String,
    ) = tracked { delegate.fillSelector(selector, text) }

    override suspend fun selectSelector(
        selector: String,
        option: String,
    ) = tracked { delegate.selectSelector(selector, option) }

    override suspend fun readText(selector: String): String? = tracked { delegate.readText(selector) }

    override suspend fun fieldValue(selector: String): String? = tracked { delegate.fieldValue(selector) }

    override suspend fun readAttribute(
        selector: String,
        attribute: String,
    ): String? = tracked { delegate.readAttribute(selector, attribute) }

    override suspend fun waitForText(
        text: String,
        timeout: Duration,
        exact: Boolean,
    ): WaitOutcome = tracked { delegate.waitForText(text, timeout, exact) }

    override suspend fun waitForSelector(
        selector: String,
        timeout: Duration,
    ): WaitOutcome = tracked { delegate.waitForSelector(selector, timeout) }

    override suspend fun isTextVisible(
        text: String,
        exact: Boolean,
    ): Boolean = tracked { delegate.isTextVisible(text, exact) }

    override suspend fun isSelectorVisible(selector: String): Boolean = tracked { delegate.isSelectorVisible(selector) }

    override suspend fun count(selector: String): Int = tracked { delegate.count(selector) }

    override suspend fun currentUrl(): String = tracked { delegate.currentUrl() }

    override suspend fun screenshot(): ByteArray = tracked { delegate.screenshot() }

    override suspend fun accessibilitySnapshot(): String = tracked { delegate.accessibilitySnapshot() }

    override suspend fun domSnapshot(): String = tracked { delegate.domSnapshot() }

    override suspend fun saveStorageState(path: Path) = tracked { delegate.saveStorageState(path) }

    override suspend fun request(
        method: String,
        path: String,
        body: String?,
    ): HttpProbeResult = tracked { delegate.request(method, path, body) }

    override suspend fun networkObservation(): NetworkObservation = tracked { delegate.networkObservation() }

    override suspend fun press(
        ref: Int,
        key: String,
    ) = tracked { delegate.press(ref, key) }

    override suspend fun pressSelector(
        selector: String,
        key: String,
    ) = tracked { delegate.pressSelector(selector, key) }

    override suspend fun hoverSelector(selector: String) = tracked { delegate.hoverSelector(selector) }

    override suspend fun keepOff(
        host: String,
        closed: (pathAndQuery: String) -> Boolean,
    ) = tracked { delegate.keepOff(host, closed) }

    override suspend fun takeKeptOff(): String? = tracked { delegate.takeKeptOff() }

    override suspend fun lookBehind(
        selector: String,
        typed: Map<String, String>,
    ) = tracked { delegate.lookBehind(selector, typed) }

    override suspend fun endLookBehind(): List<String> = tracked { delegate.endLookBehind() }

    override suspend fun watchText(
        key: String,
        text: String,
        exact: Boolean,
    ): TextWatch = tracked { delegate.watchText(key, text, exact) }

    override suspend fun stopTextWatch(key: String): TextWatch = tracked { delegate.stopTextWatch(key) }

    override suspend fun setCorrelationId(id: String?) = tracked { delegate.setCorrelationId(id) }

    override suspend fun drainDialogs(): List<DialogEvent> = tracked { delegate.drainDialogs() }

    override suspend fun mutations(since: HarnessTimestamp): List<ObservedMutation> = tracked { delegate.mutations(since) }

    override suspend fun health(
        since: HarnessTimestamp,
        slowAfter: Duration,
    ): PageHealth = tracked { delegate.health(since, slowAfter) }

    override suspend fun links(): List<String> = tracked { delegate.links() }

    override suspend fun goBack(): Boolean = tracked { delegate.goBack() }

    override suspend fun reload() = tracked { delegate.reload() }

    override suspend fun clearCookies() = tracked { delegate.clearCookies() }

    override suspend fun forgetSignIn() = tracked { delegate.forgetSignIn() }

    override suspend fun horizontalOverflow(
        width: Int,
        height: Int,
    ): Int? = tracked { delegate.horizontalOverflow(width, height) }

    override suspend fun resizeViewport(
        width: Int,
        height: Int,
    ): Viewport? = tracked { delegate.resizeViewport(width, height) }

    override suspend fun windowPlace(
        selector: String?,
        text: String?,
    ): WindowPlace? = tracked { delegate.windowPlace(selector, text) }

    override suspend fun pageFacts(): PageFacts? = tracked { delegate.pageFacts() }

    override suspend fun accessFacts(): AccessFacts? = tracked { delegate.accessFacts() }

    override suspend fun basketFacts(): BasketFacts? = tracked { delegate.basketFacts() }

    override suspend fun layersOutside(): List<LayerFact> = tracked { delegate.layersOutside() }

    override suspend fun buttonTrial(asked: Set<String>): ButtonTrial? =
        tracked { delegate.buttonTrial(asked) }?.let { trial ->
            object : ButtonTrial {
                override suspend fun open(
                    address: String,
                    watched: Duration,
                ): PageControls = tracked { trial.open(address, watched) }

                override suspend fun controls(): List<PageControl> = tracked { trial.controls() }

                override suspend fun press(
                    selector: String,
                    moving: Set<String>,
                    within: Duration,
                ): PressAnswer? = tracked { trial.press(selector, moving, within) }

                override suspend fun close() = tracked { trial.close() }
            }
        }

    override suspend fun rowsWith(text: String): TextRows? = tracked { delegate.rowsWith(text) }

    override suspend fun listFacts(wanted: String?): ListFacts? = tracked { delegate.listFacts(wanted) }

    override suspend fun holdWrites(asked: Set<String>): Boolean = tracked { delegate.holdWrites(asked) }

    override suspend fun stillHoldsWrites(): Boolean = tracked { delegate.stillHoldsWrites() }

    override suspend fun stoppedWrites(): List<String> = tracked { delegate.stoppedWrites() }

    override suspend fun releaseWrites() = tracked { delegate.releaseWrites() }

    override suspend fun formFields(submitSelector: String): List<FormField>? = tracked { delegate.formFields(submitSelector) }

    override suspend fun pageTiming(): PageTiming? = tracked { delegate.pageTiming() }

    override suspend fun takeOpenedPages(): List<OpenedPage> = tracked { delegate.takeOpenedPages() }
}
