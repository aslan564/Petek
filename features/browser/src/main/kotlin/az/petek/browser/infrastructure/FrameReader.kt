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
import com.microsoft.playwright.ElementHandle
import com.microsoft.playwright.Frame
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.PlaywrightException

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
        val address: String,
    ) {
        /** A frame the browser refused to show, or whose server is not there, holds only the browser's own error page. */
        val loaded: Boolean get() = frame.url().let { it.isNotEmpty() && !it.startsWith("chrome-error:") }
    }

    /** Which frame holds which refs since the last [read]. */
    private var owners: List<Pair<IntRange, Frame>> = emptyList()

    fun read(
        lastRef: Int,
        limits: SnapshotLimits,
    ): List<FrameView> {
        val found = mutableListOf<Pair<IntRange, Frame>>()
        var next = lastRef + 1
        val views =
            shown().map { shown ->
                val label = oneLine(shown.label ?: "without a name", limits.maxNameChars)
                val inside =
                    ask(shown) { SnapshotParser.parse(it.evaluate(BundledScripts.pageIndexer, limits.asScriptArgument(firstRef = next))) }
                        ?.let { checked(it, next, limits) }
                        ?: return@map FrameView(label, emptyList(), "", readable = false, address = shown.address)
                if (inside.elements.isNotEmpty()) {
                    val last = inside.elements.last().ref
                    found += next..last to shown.frame
                    next = last + 1
                }
                FrameView(label, inside.elements, inside.visibleText, address = shown.address)
            }
        owners = found
        return views
    }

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

    /** The element [selector] finds in the frame that holds [ref]; null when the ref is the page's own. */
    fun locator(
        ref: Int,
        selector: String,
    ): Locator? = owners.firstOrNull { ref in it.first }?.second?.locator(selector)

    /** Whether [script] says yes in one of the visible frames. */
    fun any(
        script: String,
        argument: Any,
    ): Boolean = first(script, argument) { it == true } != null

    /** The first answer of a visible frame to [script] that is [wanted]. */
    fun first(
        script: String,
        argument: Any,
        wanted: (Any) -> Boolean,
    ): Any? = shown().firstNotNullOfOrNull { shown -> ask(shown) { it.evaluate(script, argument) }?.takeIf(wanted) }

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
                if (PlaywrightFailures.isLostContext(reason) && page.isClosed) throw e
                if (!PlaywrightFailures.isNavigation(reason)) return null
            }
        }
        return null
    }

    /**
     * The page's own frames and the ones inside them. A counter's or an advertiser's tiny or hidden frame is none of it;
     * the page sorts those out itself in one go, since a page may have a hundred.
     */
    private fun shown(): List<Shown> {
        if (page.mainFrame().childFrames().isEmpty()) return emptyList()
        val found = mutableListOf<Shown>()
        val waiting = ArrayDeque(listOf(Shown(page.mainFrame(), null, page.url())))
        while (waiting.isNotEmpty() && found.size < MAX_FRAMES) {
            val around = waiting.removeFirst()
            val inside =
                when {
                    around.frame.childFrames().isEmpty() -> emptyList()
                    around.frame === page.mainFrame() -> framesOf(around)
                    else -> ask(around) { framesOf(around) }.orEmpty()
                }
            found += inside.take(MAX_FRAMES - found.size)
            waiting += inside
        }
        return found
    }

    private fun framesOf(around: Shown): List<Shown> {
        val list = around.frame.evaluateHandle(VISIBLE_FRAMES, mapOf("most" to MAX_FRAMES, "side" to MIN_SIDE))
        try {
            return list.properties.values.mapNotNull { handle ->
                val element = handle.asElement() ?: return@mapNotNull null
                try {
                    val frame = element.contentFrame() ?: return@mapNotNull null
                    val label = element.evaluate(NAME_OF_FRAME) as? String
                    Shown(frame, label?.ifBlank { null }, addressOf(frame, element, around))
                } finally {
                    handle.dispose()
                }
            }
        } finally {
            list.dispose()
        }
    }

    /**
     * Whose content the frame shows. One without an address of its own (`srcdoc`, `about:blank`) belongs to the page around
     * it only when that page may look into it: another site's frame can turn itself into such a document too, and must
     * not pass for the site's own. Empty when nobody can tell.
     */
    private fun addressOf(
        frame: Frame,
        element: ElementHandle,
        around: Shown,
    ): String {
        val url = frame.url().removePrefix("blob:")
        return when {
            url.startsWith("http://") || url.startsWith("https://") -> url
            url.startsWith("about:") && element.evaluate(SAME_ORIGIN) == true -> around.address
            else -> ""
        }
    }

    private companion object {
        val LINE_BREAKS = Regex("[\\r\\n\\u0085\\u2028\\u2029]+")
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
