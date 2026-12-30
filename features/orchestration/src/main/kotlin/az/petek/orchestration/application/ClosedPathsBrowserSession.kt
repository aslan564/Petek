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

import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.ButtonTrial
import az.petek.browser.domain.ClosedPageException
import az.petek.browser.domain.HttpProbeResult
import az.petek.browser.domain.LayerFact
import az.petek.browser.domain.LookRequest
import az.petek.browser.domain.PageControls
import az.petek.browser.domain.PageLook
import az.petek.browser.domain.PageSnapshot
import az.petek.orchestration.domain.ClosedPaths
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.net.URI
import java.nio.file.Path
import kotlin.time.Duration

/**
 * Keeps a tester off the pages of [target] that are closed to it ([closed]), for `run` and `do` steps alike: such a page
 * is not opened, nothing is typed or clicked on one, and a click that leads to one is answered by going back to the home
 * page, or to [target]'s own page when the home page is closed. Each time the action fails with the reason, so the report never shows a closed page as checked.
 */
class ClosedPathsBrowserSession(
    private val delegate: BrowserSession,
    private val target: URI,
    private val closed: ClosedPaths,
) : BrowserSession by delegate {
    override suspend fun navigate(pathOrUrl: String) {
        closedPath(resolve(pathOrUrl))?.let { throw refusal(it) }
        delegate.navigate(pathOrUrl)
        refuseKeptOff()
        leaveClosed()
    }

    /** A closed page inside a frame of an open one is not read either, so nothing in it has a number to act on. */
    override suspend fun snapshot(): PageSnapshot {
        val page = delegate.snapshot()
        if (page.frames.none { closedPath(resolve(it.address)) != null }) return page
        return page.copy(
            frames =
                page.frames.map { frame ->
                    if (closedPath(resolve(frame.address)) ==
                        null
                    ) {
                        frame
                    } else {
                        frame.copy(elements = emptyList(), text = "", readable = false)
                    }
                },
        )
    }

    override suspend fun click(ref: Int) = acting { delegate.click(ref) }

    override suspend fun clickSelector(selector: String) = acting { delegate.clickSelector(selector) }

    override suspend fun doubleClickSelector(selector: String) = acting { delegate.doubleClickSelector(selector) }

    override suspend fun lookBehind(
        selector: String,
        typed: Map<String, String>,
    ) = acting { delegate.lookBehind(selector, typed) }

    override suspend fun hoverSelector(selector: String) = acting { delegate.hoverSelector(selector) }

    override suspend fun goBack(): Boolean = acting { delegate.goBack() }

    override suspend fun reload() = acting { delegate.reload() }

    // It opens the page's menus.
    override suspend fun layersOutside(): List<LayerFact> = acting { delegate.layersOutside() }

    override suspend fun buttonTrial(asked: Set<String>): ButtonTrial? =
        delegate.buttonTrial(asked)?.let { trial ->
            object : ButtonTrial by trial {
                override suspend fun open(
                    address: String,
                    watched: Duration,
                ): PageControls {
                    closedPath(resolve(address))?.let { throw refusal(it) }
                    return trial.open(address, watched).also { page -> closedPath(resolve(page.address))?.let { throw refusal(it) } }
                }
            }
        }

    // It loads the page again.
    override suspend fun look(request: LookRequest): PageLook? = acting { delegate.look(request) }

    override suspend fun press(
        ref: Int,
        key: String,
    ) = acting { delegate.press(ref, key) }

    override suspend fun pressSelector(
        selector: String,
        key: String,
    ) = acting { delegate.pressSelector(selector, key) }

    override suspend fun fill(
        ref: Int,
        text: String,
        submit: Boolean,
    ) = acting { delegate.fill(ref, text, submit) }

    override suspend fun fillSelector(
        selector: String,
        text: String,
    ) = acting { delegate.fillSelector(selector, text) }

    override suspend fun select(
        ref: Int,
        option: String,
    ) = acting { delegate.select(ref, option) }

    override suspend fun selectSelector(
        selector: String,
        option: String,
    ) = acting { delegate.selectSelector(selector, option) }

    override suspend fun upload(
        ref: Int,
        file: Path,
    ) = acting { delegate.upload(ref, file) }

    override suspend fun uploadSelector(
        selector: String,
        file: Path,
    ) = acting { delegate.uploadSelector(selector, file) }

    /** A request without the page (a scripted check, a link asked for its status) keeps off closed paths too. */
    override suspend fun request(
        method: String,
        path: String,
        body: String?,
    ): HttpProbeResult {
        closedPath(resolve(path))?.let { throw refusal(it) }
        return delegate.request(method, path, body)
    }

    /** Without those to closed pages: checks of a page's links ask each of them. */
    override suspend fun links(): List<String> = delegate.links().filter { closedPath(resolve(it)) == null }

    /** Looked at before too: a page built in the browser may change its address only after the last action returned. */
    private suspend fun <T> acting(action: suspend () -> T): T {
        leaveClosed()
        return action().also {
            refuseKeptOff()
            leaveClosed()
        }
    }

    /** The browser did not ask the site for a closed page the last action led to; the page stayed where it was. */
    private suspend fun refuseKeptOff() {
        delegate.takeKeptOff()?.let { throw refusal(it) }
    }

    private suspend fun leaveClosed() {
        val path = closedPath(resolve(delegate.currentUrl())) ?: return
        listOf(HOME, target.rawPath.orEmpty().ifEmpty { HOME }).firstOrNull { !closed.isClosed(it) }?.let { delegate.navigate(it) }
        throw refusal(path)
    }

    private fun resolve(pathOrUrl: String): URI? =
        try {
            target.resolve(pathOrUrl).normalize()
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun closedPath(url: URI?): String? {
        if (url == null || !url.host.equals(target.host, ignoreCase = true)) return null
        val path = url.rawPath.orEmpty().ifEmpty { HOME }
        return path.takeIf { closed.isClosed(path + url.rawQuery?.let { "?$it" }.orEmpty()) }
    }

    private fun refusal(path: String) =
        ClosedPageException(
            "$path is closed to testers (by the site's robots.txt, or it is not open for testing), so nothing is done there.",
        )

    companion object {
        private const val HOME = "/"

        /**
         * [session] kept off what is [closed] on [target], before the site is asked wherever the browser can do that. One
         * that cannot be kept off is closed: its caller never gets it, so nobody else could.
         */
        suspend fun over(
            session: BrowserSession,
            target: URI,
            closed: ClosedPaths,
        ): BrowserSession {
            try {
                target.host?.let { host -> session.keepOff(host) { closed.isClosed(it) } }
            } catch (e: Exception) {
                withContext(NonCancellable) { runCatching { session.close() }.onFailure(e::addSuppressed) }
                throw e
            }
            return ClosedPathsBrowserSession(session, target, closed)
        }
    }
}
