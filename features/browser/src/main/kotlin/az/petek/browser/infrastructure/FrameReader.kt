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

package az.petek.browser.infrastructure

import az.petek.browser.domain.FrameView
import az.petek.browser.domain.PageSnapshot
import az.petek.core.security.ProductionHosts
import com.microsoft.playwright.ElementHandle
import com.microsoft.playwright.Frame
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.PlaywrightException
import java.util.UUID

/**
 * The frames (`<iframe>`) a visitor sees on [page]. Each is a document of its own, often another site's, that the page's
 * script cannot look into, but the browser can: the same script numbers its elements, going on from the page's. Session
 * thread only.
 *
 * Playwright waits without a limit for a frame that has shown no document yet (`loading="lazy"` below the window, a server
 * that never answers); such a frame has no address, and nothing is ever asked of it.
 */
internal class FrameReader(
    private val page: Page,
) {
    private class Shown(
        val frame: Frame,
        val label: String?,
        /** The `<iframe>` in the document around it, and that document's address; null for the page itself. */
        private val element: ElementHandle?,
        private val around: String,
    ) {
        /** A frame the browser refused to show, or whose server is not there, holds only the browser's own error page. */
        val loaded: Boolean get() = frame.url().let { it.isNotEmpty() && !it.startsWith("chrome-error:") }

        /**
         * Whose content the frame shows now. One without an address of its own (`srcdoc`, `about:blank`) belongs to the page
         * around it only when that page may look into it: another site's frame can turn itself into such a document too, and
         * must not pass for the site's own. Empty when nobody can tell.
         */
        fun address(): String {
            val url = frame.url().removePrefix("blob:")
            return when {
                url.startsWith("http://") || url.startsWith("https://") -> url
                url.startsWith("about:") && element?.evaluate(SAME_ORIGIN) == true -> around
                else -> ""
            }
        }
    }

    /** Which document holds which refs since the last [read]: its frame, and the mark that document alone bears. */
    private class Owner(
        val refs: IntRange,
        val frame: Frame,
        val mark: String,
    )

    private var owners: List<Owner> = emptyList()

    fun read(
        lastRef: Int,
        limits: SnapshotLimits,
    ): List<FrameView> {
        val found = mutableListOf<Owner>()
        var next = lastRef + 1
        val views =
            eachVisible { shown ->
                val label = oneLine(shown.label ?: "without a name", limits.maxNameChars)
                val mark = UUID.randomUUID().toString()
                val view =
                    inOneDocument(shown) { address ->
                        shown.frame.evaluate(SET_MARK, listOf(MARK, mark))
                        parsed(shown.frame.evaluate(BundledScripts.pageIndexer, limits.asScriptArgument(firstRef = next)))
                            ?.let { checked(it, next, limits) }
                            ?.let { FrameView(label, it.elements, it.visibleText, address = address) }
                    } ?: FrameView(label, emptyList(), "", readable = false, address = runCatching { shown.address() }.getOrDefault(""))
                view.elements.lastOrNull()?.let { last ->
                    found += Owner(next..last.ref, shown.frame, mark)
                    next = last.ref + 1
                }
                view
            }
        owners = found
        return views
    }

    private fun parsed(raw: Any?): PageSnapshot? = (raw as? Map<*, *>)?.let(SnapshotParser::parse)

    /**
     * The script runs in the frame's own world, where a hostile page can change what it returns: the limits are kept here
     * once more, and refs that are not the next ones in a row, which could name an element of another place, make the
     * frame unreadable.
     */
    private fun checked(
        inside: PageSnapshot,
        firstRef: Int,
        limits: SnapshotLimits,
    ): PageSnapshot? {
        val elements = inside.elements.take(limits.maxElements)
        if (elements.withIndex().any { (index, element) -> element.ref != firstRef + index }) return null
        return inside.copy(
            elements =
                elements.map {
                    it.copy(
                        role = oneLine(it.role, limits.maxNameChars),
                        name = oneLine(it.name, limits.maxNameChars),
                        testId = it.testId?.let { id -> oneLine(id, limits.maxValueChars) },
                        value = it.value?.let { value -> oneLine(value, limits.maxValueChars) },
                        description = it.description?.let { text -> oneLine(text, limits.maxValueChars) },
                        section = it.section?.let { heading -> oneLine(heading, limits.maxNameChars) },
                    )
                },
            visibleText = inside.visibleText.take(limits.maxTextChars),
        )
    }

    private fun oneLine(
        text: String,
        most: Int,
    ): String = text.take(most).replace(LINE_BREAKS, " ")

    /**
     * The element [selector] finds in the document [ref] was read from; null when the ref is the page's own. A frame may
     * have gone on to another site's page since then, which could bear the same number: it does not bear the mark.
     */
    fun locator(
        ref: Int,
        selector: String,
    ): Locator? = owners.firstOrNull { ref in it.refs }?.let { it.frame.locator("[$MARK=\"${it.mark}\"] $selector") }

    /** Whether [script] says yes in one of the visible frames. */
    fun any(
        script: String,
        argument: Any,
    ): Boolean = eachVisible { shown -> ask(shown) { it.evaluate(script, argument) } == true }.any { it }

    /** What [script] says in each visible frame of the page's own host. */
    fun ofSameHost(
        script: String,
        argument: Any,
    ): List<Any> {
        val host = ProductionHosts.hostOf(page.url()) ?: return emptyList()
        return eachVisible { shown ->
            inOneDocument(shown) { address ->
                if (ProductionHosts.hostOf(address) ==
                    host
                ) {
                    shown.frame.evaluate(script, argument)
                } else {
                    null
                }
            }
        }.filterNotNull()
    }

    /**
     * What [question] finds in one document, told where that document comes from. A frame can move on between two calls: a
     * handle of the document stops working then, and everything is asked again, so what was read never bears the address
     * of another page.
     */
    private fun <T : Any> inOneDocument(
        shown: Shown,
        question: (address: String) -> T?,
    ): T? =
        ask(shown) { frame ->
            val document = frame.evaluateHandle("() => document")
            try {
                val answer = question(shown.address())
                try {
                    document.evaluate("() => 1")
                } catch (e: PlaywrightException) {
                    throw PlaywrightException(PlaywrightFailures.NAVIGATED, e)
                }
                answer
            } finally {
                runCatching { document.dispose() }
            }
        }

    /** Null when the frame has not loaded or cannot be asked. One that goes on to its next document meanwhile is asked again. */
    private fun <T : Any> ask(
        shown: Shown,
        question: (Frame) -> T?,
    ): T? {
        repeat(ATTEMPTS) {
            if (!shown.loaded) return null
            try {
                return question(shown.frame)
            } catch (e: PlaywrightException) {
                val reason = e.message.orEmpty()
                // The page itself went on: the caller waits for its next document and reads all of it again.
                if (page.isClosed || shown.frame === page.mainFrame()) throw e
                if (!PlaywrightFailures.isNavigation(reason)) return null
            }
        }
        return null
    }

    /**
     * [use] for the page's own frames and the ones inside them. A counter's or an advertiser's tiny or hidden frame is none
     * of it; the page sorts those out itself in one go, since a page may have a hundred.
     */
    private fun <T> eachVisible(use: (Shown) -> T): List<T> {
        if (page.mainFrame().childFrames().isEmpty()) return emptyList()
        val handles = mutableListOf<ElementHandle>()
        try {
            val found = mutableListOf<Shown>()
            val waiting = ArrayDeque(listOf(Shown(page.mainFrame(), null, null, "")))
            while (waiting.isNotEmpty() && found.size < MAX_FRAMES) {
                val around = waiting.removeFirst()
                if (around.frame.childFrames().isEmpty()) continue
                val inside = inOneDocument(around) { address -> framesOf(around.frame, address, handles) }.orEmpty()
                found += inside.take(MAX_FRAMES - found.size)
                waiting += inside
            }
            return found.map(use)
        } finally {
            handles.forEach { runCatching { it.dispose() } }
        }
    }

    private fun framesOf(
        around: Frame,
        address: String,
        handles: MutableList<ElementHandle>,
    ): List<Shown> {
        val list = around.evaluateHandle(VISIBLE_FRAMES, mapOf("most" to MAX_FRAMES, "side" to MIN_SIDE))
        try {
            return list.properties.values.mapNotNull { handle ->
                val element = handle.asElement() ?: return@mapNotNull null
                handles += element
                val frame = element.contentFrame() ?: return@mapNotNull null
                val label = element.evaluate(NAME_OF_FRAME) as? String
                Shown(frame, label?.ifBlank { null }, element, address)
            }
        } finally {
            list.dispose()
        }
    }

    private companion object {
        val LINE_BREAKS = Regex("(?:${PageSnapshot.LINE_BREAK.pattern})+")
        const val MARK = "data-petek-document"
        const val SET_MARK = "([name, mark]) => { document.documentElement.setAttribute(name, mark) }"
        const val SAME_ORIGIN = "e => { try { return !!e.contentDocument } catch { return false } }"

        const val MAX_FRAMES = 10
        const val MIN_SIDE = 20
        const val ATTEMPTS = 3

        const val NAME_OF_FRAME =
            "e => ['title', 'aria-label', 'name'].map(n => (e.getAttribute(n) || '').trim()).find(v => v) || ''"

        /** Also those in open shadow roots, as payment forms put them. */
        val VISIBLE_FRAMES =
            """
            ({ most, side }) => {
              const found = [];
              const look = (root) => {
                for (const el of root.querySelectorAll('*')) {
                  if (found.length >= most) return;
                  if (el.shadowRoot) look(el.shadowRoot);
                  if (el.tagName !== 'IFRAME' && el.tagName !== 'FRAME') continue;
                  const box = el.getBoundingClientRect();
                  if (box.width >= side && box.height >= side && el.checkVisibility({ visibilityProperty: true })) found.push(el);
                }
              };
              look(document);
              return found;
            }
            """.trimIndent()
    }
}
