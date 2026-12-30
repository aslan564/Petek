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

package az.petek.browser.domain

import az.petek.core.error.PetekException
import az.petek.core.security.Secret
import az.petek.core.time.HarnessTimestamp
import java.net.URI
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** An interactive element as the agent sees it. [ref] is stable only until the next snapshot. */
data class PageElement(
    val ref: Int,
    val role: String,
    val name: String,
    val tag: String,
    val testId: String?,
    val value: String?,
    val enabled: Boolean,
    /** Inside a dialog the page shows now (`<dialog open>`, `role=dialog`, `role=alertdialog`, `aria-modal`). */
    val inDialog: Boolean = false,
    /** Within the part of the page the browser window shows now. */
    val inView: Boolean = false,
    /**
     * What the page says about the element besides its name (accname description): `aria-describedby`,
     * `aria-description`, or a `title` that did not become the name, e.g. a tooltip on a button with its own text.
     */
    val description: String? = null,
    /** The last heading (`h1`–`h6`, `legend`, `role=heading`) before the element: the part of the page it is in. */
    val section: String? = null,
)

/**
 * What a visible frame (`<iframe>`: a payment form, a map, an editor) of the page holds. It is kept apart from the page's own
 * elements and text, since it is often another site's: checks of the page itself do not look into it.
 */
data class FrameView(
    /** Its title or name, else the host it comes from. */
    val label: String,
    /** Their refs go on from the page's own, and are used in the same way. */
    val elements: List<PageElement>,
    val text: String,
    /** False when the browser could not look inside, or the frame has not loaded. */
    val readable: Boolean = true,
    /**
     * Where its content comes from; a frame the page wrote itself (`srcdoc`) has the address of the page around it. A
     * tester reads any frame but acts only in those of the site under test.
     */
    val address: String = "",
) {
    /** Whether there is, or may be, something to see in it. */
    val holdsSomething: Boolean get() = !readable || elements.isNotEmpty() || text.isNotBlank()
}

/** Compact, LLM-friendly view of the page: numbered interactive elements plus visible text (no raw HTML). */
data class PageSnapshot(
    val url: String,
    val title: String,
    val elements: List<PageElement>,
    val visibleText: String,
    /** What the open dialogs say, apart from [visibleText]: a dialog is often the last thing of a long page. */
    val dialogText: String = "",
    val frames: List<FrameView> = emptyList(),
    /** Elements beyond the most one snapshot holds: they have no ref. */
    val unlisted: Int = 0,
) {
    /** Everything with a ref: the page's own elements and those inside its frames. */
    val reachable: List<PageElement> get() = if (frames.isEmpty()) elements else elements + frames.flatMap { it.elements }

    /**
     * Stable text form used in prompts, e.g.
     * `[3] button "Elan yarat" (testid=announcement-create)`; text truncated to [maxTextChars].
     *
     * An open dialog always comes first, under its own heading. A page with more than [maxElements] elements shows the
     * ones a tester needs most: the dialog's, those matching [sought] (`find_element`), those in the browser window, the
     * last of the page (where long forms keep their buttons) and then the first; in each of these, elements that are only
     * clickable by script (role `clickable`, such as a table row) come after real controls. Every gap says how many it leaves out
     * and under which headings, so nothing is hidden without a word; text cut short says so too. [textPart] shows a
     * later part of a long text (`read_page`), each beginning with the last [SEAM_CHARS] characters of the one before, so
     * no word is lost where they meet; a part beyond the end shows the last one.
     */
    fun render(
        maxElements: Int = DEFAULT_MAX_ELEMENTS,
        maxTextChars: Int = DEFAULT_MAX_TEXT_CHARS,
        sought: String? = null,
        textPart: Int = 1,
    ): String =
        buildString {
            val shown = shown(maxElements, sought)
            appendLine("URL: $url")
            appendLine("Title: $title")
            val dialog = elements.filter { it.inDialog }
            if (dialog.isNotEmpty() || dialogText.isNotBlank()) {
                appendLine("Open dialog (shown over the page; while it covers the page, deal with it first):")
                if (dialogText.isNotBlank()) appendLine(dialogText)
                appendElements(dialog, shown)
            }
            appendLine("Elements:")
            appendElements(elements.filterNot { it.inDialog }, shown)
            if (elements.size > shown.size) {
                appendLine("(${elements.size - shown.size} of ${elements.size} elements omitted; find_element shows the ones you name)")
            }
            if (unlisted > 0) appendLine("($unlisted more elements of this very long page have no number and cannot be used from here)")
            frames.forEach { appendFrame(it, maxElements, maxTextChars, sought) }
            val parts = textParts(maxTextChars)
            val part = textPart.coerceIn(1, parts)
            val from = (part - 1) * (maxTextChars - SEAM_CHARS)
            val whole = textToRead(maxTextChars)
            val length = whole.sumOf { it.second.length }
            val text = shownOf(whole, from, from + maxTextChars)
            val read = minOf(maxTextChars, length - from)
            if (part == 1) {
                appendLine("Visible text:")
            } else {
                appendLine("Visible text (part $part of $parts, characters ${from + 1} to ${from + read} of $length):")
            }
            append(text)
            if (parts > 1) {
                val next = if (part < parts) "read_page shows the next part" else "read_page shows the first part again"
                append("\n… (text cut: $read of $length characters shown; $next, wait_text looks at the whole page)")
            }
        }

    /** How many parts of [maxTextChars] the page's text is read in. */
    fun textParts(maxTextChars: Int = DEFAULT_MAX_TEXT_CHARS): Int {
        val length = textToRead(maxTextChars).sumOf { it.second.length }
        if (length <= maxTextChars) return 1
        val step = maxTextChars - SEAM_CHARS
        return 1 + (length - maxTextChars + step - 1) / step
    }

    /** The page's text, and after it that of the frames whose text did not fit under their own heading. */
    private fun textToRead(maxTextChars: Int): List<Pair<FrameView?, String>> =
        listOf(null to visibleText) + frames.filter { it.text.length > frameRoom(maxTextChars) }.map { it to it.text }

    /** Characters [from] until [to] of [whole]; what a frame says stands under its name in every part, and marked. */
    private fun shownOf(
        whole: List<Pair<FrameView?, String>>,
        from: Int,
        to: Int,
    ): String {
        var start = 0
        return whole
            .mapNotNull { (frame, text) ->
                val piece = text.substring((from - start).coerceIn(0, text.length), (to - start).coerceIn(0, text.length))
                start += text.length
                if (frame == null || piece.isEmpty()) piece.ifEmpty { null } else "$FRAME_TEXT \"${frame.label}\":\n${quoted(piece)}"
            }.joinToString("\n")
    }

    private fun frameRoom(maxTextChars: Int): Int = maxOf(maxTextChars / FRAME_SHARE, 1)

    /** A frame may be a stranger's: marked line by line, its text cannot pass for a heading or the text of the page. */
    private fun quoted(text: String): String = text.split(LINE_BREAK).joinToString("\n") { "| $it" }

    /** The elements whose name, description, test id or value contains [text], ignoring case. */
    fun matching(text: String): List<PageElement> {
        val wanted = text.trim()
        if (wanted.isEmpty()) return emptyList()
        return reachable.filter { element ->
            listOfNotNull(element.name, element.description, element.testId, element.value).any {
                it.contains(wanted, ignoreCase = true)
            }
        }
    }

    /** How many of the elements [matching] [text] a [render] looking for it lists: a page may hold more than fit. */
    fun listed(text: String): Int {
        val shown = shown(DEFAULT_MAX_ELEMENTS, text) + frames.flatMap { shownIn(it, DEFAULT_MAX_ELEMENTS, text) }
        return matching(text).count { it.ref in shown }
    }

    /** The refs of the at most [max] elements [render] lists. */
    private fun shown(
        max: Int,
        sought: String?,
    ): Set<Int> {
        if (elements.size <= max) return elements.mapTo(HashSet()) { it.ref }
        val chosen = LinkedHashSet<Int>()

        fun add(
            wanted: List<PageElement>,
            upTo: Int = max,
        ) = wanted.forEach { if (chosen.size < upTo) chosen += it.ref }
        val end = max / END_SHARE
        // What was asked for by name comes first: a dialog of more elements than fit must not push it off.
        sought?.let { wanted -> add(matching(wanted).filter { it in elements }) }
        add(elements.filter { it.inDialog })
        // A long table of clickable rows must not push the page's own buttons and fields off the list.
        val (rows, controls) = elements.partition { it.role == CLICKABLE }
        add(controls.filter { it.inView }, upTo = max - end)
        add(rows.filter { it.inView }, upTo = max - end)
        add(controls.takeLast(end))
        add(controls)
        add(rows)
        return chosen
    }

    private fun StringBuilder.appendFrame(
        frame: FrameView,
        maxElements: Int,
        maxTextChars: Int,
        sought: String?,
    ) {
        val host = runCatching { URI(frame.address).host }.getOrNull()?.let { " ($it)" }.orEmpty()
        if (!frame.readable) {
            appendLine(
                "Frame \"${frame.label}\"$host: it is on the page, but what is inside cannot be read. Do not conclude that something is missing.",
            )
            return
        }
        appendLine("Inside the frame \"${frame.label}\"$host:")
        appendElements(frame.elements, shownIn(frame, maxElements, sought))
        if (frame.text.isBlank()) return
        val text = frame.text.take(frameRoom(maxTextChars))
        appendLine("$FRAME_TEXT \"${frame.label}\":")
        appendLine(quoted(text))
        if (text.length < frame.text.length) {
            appendLine("(cut: ${text.length} of ${frame.text.length} characters; read_page shows the rest, after the page's own text)")
        }
    }

    /** The refs of [frame] that are listed: the ones asked for by name first. */
    private fun shownIn(
        frame: FrameView,
        max: Int,
        sought: String?,
    ): Set<Int> {
        val wanted = sought?.let(::matching).orEmpty().filter { it in frame.elements }
        return (wanted + frame.elements).distinct().take(maxOf(max / FRAME_SHARE, 1)).mapTo(HashSet()) { it.ref }
    }

    private fun StringBuilder.appendElements(
        section: List<PageElement>,
        shown: Set<Int>,
    ) {
        val omitted = mutableListOf<PageElement>()

        fun gap() {
            if (omitted.isNotEmpty()) appendLine("… ${omitted.size} elements omitted here${headings(omitted)}")
            omitted.clear()
        }
        section.forEach { e ->
            if (e.ref !in shown) {
                omitted += e
                return@forEach
            }
            gap()
            append("[${e.ref}] ${e.role} \"${e.name}\"")
            if (!e.description.isNullOrBlank()) append(" (description: \"${e.description}\")")
            if (e.testId != null) append(" (testid=${e.testId})")
            if (!e.value.isNullOrEmpty()) append(" value=\"${e.value}\"")
            if (!e.enabled) append(" [disabled]")
            appendLine()
        }
        gap()
    }

    /** ` (under "Leave", "Payroll" and 2 more headings)`: where the left-out elements are, for find_element. */
    private fun headings(omitted: List<PageElement>): String {
        val names = omitted.mapNotNull { it.section?.takeIf(String::isNotBlank) }.distinct()
        if (names.isEmpty()) return ""
        val named = names.take(MAX_GAP_HEADINGS).joinToString(", ") { "\"$it\"" }
        val more = names.size - MAX_GAP_HEADINGS
        return when {
            more > 1 -> " (under $named and $more more headings)"
            more == 1 -> " (under $named and 1 more heading)"
            else -> " (under $named)"
        }
    }

    companion object {
        /**
         * The version of the [render] text, named in every prompt (`Page format: 5`). It goes up whenever the text
         * changes in a way a reader of saved prompts would notice: 2 is 0.6.0's, which put an open dialog first under
         * its own heading; 3 (after 0.7.1) takes names in accname order (a button's own text before its `title`),
         * shows a `title` that is not the name as `(description: "…")`, names the headings of left-out elements and says
         * when the text is cut; 4 (after 0.8.0) says the true length of a cut text and names `read_page`, and lists
         * elements only their hand cursor shows to be clickable (`[7] clickable "…"`); 5 (after 0.12.0) lists what is inside
         * the page's frames and the `summary` of a part that opens. The prompt is not an interface for
         * other programs (the MCP tools are); this number only tells a reader that it changed.
         */
        const val FORMAT = 5

        /** The role of an element without one of its own that reacts to a click: a table row, a card. */
        const val CLICKABLE = "clickable"

        private const val FRAME_TEXT = "Text in the frame"

        /** Everything that may read as the end of a line. */
        internal val LINE_BREAK = Regex("\\r\\n|[\\n\\r\\u000B\\u000C\\u0085\\u2028\\u2029]")

        /** The role of a `summary`: the head of a part that opens and closes. */
        const val DISCLOSURE = "disclosure"

        /** Roles of Pətək's own: the page knows no such role, so none of them finds an element again (`role=…`). */
        val OWN_ROLES = setOf(CLICKABLE, DISCLOSURE)

        /** How many elements a prompt lists at most. */
        const val DEFAULT_MAX_ELEMENTS = 150

        /** How much of the page's text a prompt shows at once. */
        const val DEFAULT_MAX_TEXT_CHARS = 4000

        /** A frame may take this part of a prompt's room for elements and for text. */
        private const val FRAME_SHARE = 4

        /** How much of a part of the text the next part repeats. */
        private const val SEAM_CHARS = 100

        /** How many headings a gap of left-out elements names. */
        private const val MAX_GAP_HEADINGS = 3

        /** One in this many of the listed elements is kept for the end of a long page. */
        private const val END_SHARE = 4
    }
}

data class Viewport(
    val width: Int = 1280,
    val height: Int = 800,
)

/**
 * The proxy one tester's browser goes out through (Faza 21, `PETEK_PROXIES`), so the site sees each tester from its own
 * IP address. [server] is `scheme://host:port`; the password is a [Secret] and never printed.
 */
data class BrowserProxy(
    val server: String,
    val username: String? = null,
    val password: Secret? = null,
) {
    override fun toString(): String = "BrowserProxy($server${username?.let { ", user=$it" }.orEmpty()})"
}

data class SessionOptions(
    /** Owner label used for thread names and logs, e.g. `a07`. */
    val label: String,
    val baseUrl: URI,
    /**
     * Restore cookies and storage saved after an earlier login ([BrowserSession.saveStorageState]): cookies and
     * localStorage at once, sessionStorage into the session's tab when it first opens a page of that origin.
     */
    val storageState: Path? = null,
    val viewport: Viewport = Viewport(),
    val defaultTimeout: Duration = Duration.parse("15s"),
    /**
     * Seeded into the localStorage of [baseUrl]'s origin before any page script runs, on every page load (so a flag
     * such as "first-visit dialog dismissed" holds even after the site clears it). Other origins are left alone.
     */
    val localStorage: Map<String, String> = emptyMap(),
    /** This tester's own proxy (Faza 21); null goes out directly, like every other tester. */
    val proxy: BrowserProxy? = null,
    /**
     * Send `X-Petek-Correlation-Id` with every request of the session (Faza 14, `PETEK_CORRELATION_HEADER`), so the
     * target's own logs can be joined to the evidence. Off by default: a custom header makes cross-origin API calls
     * preflighted, which a site's CORS must allow.
     */
    val correlationHeader: Boolean = false,
    /**
     * Hosts no page of this session may open (top-level page or frame) or write to (`POST`, `PUT`, `PATCH`, `DELETE`):
     * the owner's production hosts (AGENTS.md rule 8). Other requests there, such as an image a page loads, pass.
     */
    val blockedHosts: Set<String> = emptySet(),
    /**
     * The site's API on its own host (a full `api_prefix`, 2026-09-30): the credential headers the page sends there are
     * kept for the session's own probes to it ([BrowserSession.request]), as those it sends [baseUrl]. Null: none.
     */
    val apiOrigin: URI? = null,
    /**
     * The origin of the site's API on its own host, as the target profile declares it (a full `api_prefix`): what the
     * page sends there counts as sent to the site ([BrowserSession.mutations], [BrowserSession.health]). It only looks:
     * it allows nothing, so [blockedHosts] and [apiOrigin] are not affected. Null: only [baseUrl]'s origin is the site.
     */
    val observedApi: URI? = null,
)

/** Result of waiting for something to appear. [observedAt] is the harness time it was seen (t1). */
data class WaitOutcome(
    val found: Boolean,
    val observedAt: HarnessTimestamp?,
    /** The text is in a frame, where it is looked for only now and then: it came at [observedAt] or somewhat before. */
    val inFrame: Boolean = false,
)

/**
 * What a page watching for a text saw ([BrowserSession.watchText]): a receiver starts watching before the change it
 * waits for is written, so the moment the text appears is timed by the page itself instead of by whenever the
 * receiver looks next (docs/adr/0006).
 */
sealed interface TextWatch {
    /** The text appeared after the watch began; [at] is the harness time the page saw it. */
    data class Seen(
        val at: HarnessTimestamp,
    ) : TextWatch

    /** Watching; the text has not appeared yet. */
    data object NotYet : TextWatch

    /** The text was visible already when the watch began, so its appearance cannot be timed or told apart from it. */
    data object WasThere : TextWatch

    /** No watch: the page it lived in was replaced (a navigation, a reload), or the session cannot watch. */
    data object Lost : TextWatch
}

data class HttpProbeResult(
    val status: Int,
    val body: String,
    /**
     * The names of the credential headers the page itself had sent to the target and the probe sent again (e.g.
     * `authorization`); never their values. Empty: only the session's cookies went.
     */
    val credentials: Set<String> = emptySet(),
    /** Where the answer sends to, as its `Location` header says it; the probe does not go there. */
    val location: String? = null,
)

enum class RealtimeTransport { WEBSOCKET, SSE, POLLING }

/** What the page used to receive live updates, detected from network traffic (the target does not have to say). */
data class NetworkObservation(
    val transports: Set<RealtimeTransport>,
    val details: List<String>,
    /**
     * The origins (`https://api.example.com`) the page's own calls (`fetch`, XHR) went to besides the site's, the most
     * called first: an analytics service, or an API nobody declared ([SessionOptions.observedApi]).
     */
    val otherOrigins: List<String> = emptyList(),
    /**
     * How many of the page's own calls (`fetch`, XHR) and page loads are still without a complete answer now, whatever
     * their address: while there are any, the page may not have said its last word.
     */
    val pendingCalls: Int = 0,
)

/** The kinds of JavaScript dialog a page can open (`window.alert`, `confirm`, `prompt`, and the leave-page prompt). */
enum class DialogType {
    ALERT,
    CONFIRM,
    PROMPT,
    BEFOREUNLOAD,
    ;

    /** Lower-case name as the browser reports it, e.g. `confirm`. */
    val key: String get() = name.lowercase()
}

/**
 * A JavaScript dialog the page opened and the session accepted (OK / leave page; a prompt gets its default text).
 * Dialogs block the page until answered, so a session answers them at once and keeps them as evidence: [at] is the
 * harness time the dialog was seen, [message] its text (secrets typed by the session are masked).
 */
data class DialogEvent(
    val type: DialogType,
    val message: String,
    val at: HarnessTimestamp,
)

/**
 * A mutating request (`POST`, `PUT`, `PATCH`, `DELETE`) the session's page sent to the target's origin and the answer it
 * got: a form post as well as a `fetch`/XHR call. The site's API on its own host counts as the target when it is declared
 * ([SessionOptions.observedApi]); an answer the browser hid from the page (no CORS headers) counts as well. It is what a race verdict rests on (`only_one_succeeds`): code reads
 * which request the target accepted or refused instead of trusting the agent's summary (AGENTS.md rule 2).
 *
 * [path] is the URL path without query string or fragment (those may carry tokens), [status] the HTTP status of the
 * answer (a redirect after a form post counts with its own status, e.g. 303), and [at] the harness time the session saw
 * the answer (rule 1).
 */
data class ObservedMutation(
    val method: String,
    val path: String,
    val status: Int,
    val at: HarnessTimestamp,
    /** The API's origin (`https://api.example.com`) for a request that went there; null for the target's own origin. */
    val origin: String? = null,
    /** What a GraphQL request calls its order; empty for any other, and where it does not say. */
    val order: String = "",
) {
    /** `POST /tickets/t2/approve -> 303`, the form used in verdicts and reports; the API's address is written in full. */
    fun describe(): String = "$method ${origin.orEmpty()}$path -> $status"

    companion object {
        /** The methods that change something on the target; only these are recorded. */
        val METHODS: Set<String> = setOf("POST", "PUT", "PATCH", "DELETE")
    }
}

/**
 * What went wrong on the pages a session loaded, as the browser itself saw it (Faza 13 blind patterns: console and
 * network errors, slow endpoints). Only the target's origin, and its declared API's, count for requests; texts are redacted like the rest of
 * the session's output.
 */
data class PageHealth(
    /** `console.error` messages and uncaught page exceptions, oldest first. */
    val consoleErrors: List<String>,
    /** Requests to the target that failed: `GET /api/x -> 500`, or `GET /x -> net::ERR_…` when no answer came. */
    val failedRequests: List<String>,
    /** Requests to the target that took at least the asked threshold. */
    val slowResponses: List<SlowResponse>,
    /**
     * The errors (status 400 or more) other origins answered the page's own calls with, oldest first. They never make a
     * page unhealthy: an analytics service may fail all day. They are kept for the one question they matter to, whether
     * a site whose API was not declared refused somebody or broke.
     */
    val errorsElsewhere: List<ErrorElsewhere> = emptyList(),
    /** What the site answered the last page load with (an address, a link, a form); null when no page was loaded. */
    val lastPage: PageAnswer? = null,
) {
    val isHealthy: Boolean get() = consoleErrors.isEmpty() && failedRequests.isEmpty() && slowResponses.isEmpty()

    companion object {
        val NONE: PageHealth = PageHealth(emptyList(), emptyList(), emptyList())
    }
}

/** The site's answer to a page the browser loaded: `POST /password` with [status]; redirects on the way are left out. */
data class PageAnswer(
    val method: String,
    /** The path, or the API's full address; no query string. */
    val address: String,
    val status: Int,
    /** The session opened the address itself ([BrowserSession.navigate]), so a 404 may be the address, not the site. */
    val byAddress: Boolean,
) {
    val failed: Boolean get() = status >= FIRST_ERROR

    /** The site itself broke (status 500 or more). */
    val broken: Boolean get() = status >= FIRST_SERVER_ERROR

    /** `POST /password answered 403`. */
    fun describe(): String = "$method $address answered $status"

    private companion object {
        const val FIRST_ERROR = 400
        const val FIRST_SERVER_ERROR = 500
    }
}

/** A file a page gave the browser; its content is not kept. */
data class DownloadedFile(
    /** The name the site gave it. */
    val name: String,
    val bytes: Long,
    /** Guessed from the name; null when the name does not tell. */
    val type: String?,
    val at: HarnessTimestamp,
    /** Why the browser did not get the whole file; null when it did. */
    val failure: String? = null,
) {
    /** `report.xlsx (5120 bytes, application/…)`. */
    fun describe(): String =
        when (failure) {
            null -> "$name ($bytes bytes${type?.let { ", $it" }.orEmpty()})"
            ANOTHER_NAME -> name
            else -> "$name (not completed: $failure)"
        }

    companion object {
        /** The [failure] of a file nobody asked for by its name: it was not looked into. */
        const val ANOTHER_NAME = "another name than the one asked for"

        /** No file is waited for longer. */
        val LONGEST_WAIT = 120.seconds
    }
}

/** An error another origin than the site's answered a page's own call with; [address] has no query string. */
data class ErrorElsewhere(
    val method: String,
    /** Scheme, host, port and path: `https://api.example.com/login`. */
    val address: String,
    val status: Int,
) {
    val origin: String get() = URI(address).let { "${it.scheme}://${it.rawAuthority}" }

    /** `POST https://api.example.com/login -> 500`. */
    fun describe(): String = "$method $address -> $status"
}

/**
 * How fast the current page became usable, as the browser itself timed it (Navigation Timing and paint entries, read by
 * code): milliseconds from the start of the navigation to its first byte, DOM ready, load and largest contentful paint,
 * and the cumulative layout shift while it loaded (unitless). Null where the browser reported nothing.
 */
data class PageTiming(
    val ttfbMs: Long?,
    val domContentLoadedMs: Long?,
    val loadMs: Long?,
    val largestPaintMs: Long?,
    val layoutShift: Double?,
)

/**
 * A page that opened in the session, however it was opened (an address, a link, a form, the site's own script), with
 * the time the browser measured ([BrowserSession.takeOpenedPages]). [url] is its full address: a reader keeps the path only.
 */
sealed interface OpenedPage {
    val url: String

    /** A document the browser loaded; [timing] as [BrowserSession.pageTiming] reads it. */
    data class Loaded(
        override val url: String,
        val timing: PageTiming,
    ) : OpenedPage

    /**
     * Another screen of a single-page application: the address changed and no document was loaded. [settledMs] runs from
     * the change of the address to the last change of the page's content before it went quiet. An estimate, not a load time.
     */
    data class ScreenChanged(
        override val url: String,
        val settledMs: Long,
    ) : OpenedPage
}

/**
 * The current page as a visitor sees it, for checks that only read (Faza 19, the showcase cards): its title, main
 * headings, description and language, its images, its visible links with their absolute address, and the in-page
 * anchors (`#id`) that name no element. Texts are redacted like everything else the session reads.
 */
data class PageFacts(
    val title: String,
    /** Visible `<h1>` texts. */
    val headings: List<String>,
    /** `<meta name="description">`; null when the page has none. */
    val description: String?,
    /** `<html lang>`; null when it is not set. */
    val language: String?,
    val images: List<ImageFact>,
    val links: List<LinkFact>,
    val missingAnchors: List<String>,
    /** The page's language versions (`<link rel="alternate" hreflang>`), as the page names them. */
    val alternates: List<AlternateFact> = emptyList(),
    /**
     * Buttons nobody can press: wherever the page is scrolled, something fixed to the screen lies over them. A dialog, a
     * consent bar and a wall over the whole screen are not told, since a visitor closes those first.
     */
    val coveredButtons: List<String> = emptyList(),
    /**
     * On a phone's screen: controls (buttons, links, fields) that another control of the page's own flow lies over, so a
     * press in the middle reaches the other one. Bars fixed to the screen are [coveredButtons]'s; layers made on purpose
     * (slides, tabs, menus, dialogs) are not told.
     */
    val overlaps: List<OverlapFact> = emptyList(),
    /** Texts of the page's own flow drawn over each other on the screen the page has now, so that neither can be read. */
    val textOverlaps: List<OverlapFact> = emptyList(),
    /** Texts and labels of buttons cut in the middle, with neither a sign ("…") nor a way to scroll to the rest. */
    val clippedTexts: List<String> = emptyList(),
)

/**
 * A request that [BrowserSession.holdWrites] stopped, or is asked about ([BrowserSession.letThrough]): [name]
 * (`POST https://site.example/save`), and the things its query and its body may name. Nothing else of the body is told.
 */
data class StoppedWrite(
    val name: String,
    /**
     * Whatever may be the id of a thing: what is given under a name that ends in `id` or `ids`, every whole number but 0, every long id,
     * and every single word with a figure in it. What was typed into a field may be among them.
     */
    val ids: Set<String> = emptySet(),
    /** Query and body were understood to their end; else they may name more than [ids]. */
    val known: Boolean,
    /** One address takes all orders there (GraphQL): what is changed is said in the body alone. */
    val byBody: Boolean = false,
    /** What such a body calls its order (`UpdateBoard`); empty when it does not say. */
    val order: String = "",
    /** Such a body makes, adds or sends something, whatever it names besides ([OrdersByBody.makes]). */
    val makes: Boolean = false,
    /** Which of the words given to [BrowserSession.letThrough] its query or body holds. */
    val says: Set<String> = emptySet(),
) {
    /** The same for every request that orders the same, whatever about: a page counts its visits by one like that. */
    val kind: String get() = "$name $order".trim()

    /** What would go through a WebSocket is seen by nobody. */
    val isSocket: Boolean get() = name.startsWith(SOCKET)

    companion object {
        const val SOCKET = "WEBSOCKET "
    }
}

/** The control (or text) [name] lies under the control (or text) [over]. */
data class OverlapFact(
    val name: String,
    val over: String,
)

/** What the control [name] opens begins [px] pixels outside the screen on the [side] (`left`, `right`, `top`). */
data class LayerFact(
    val name: String,
    val side: String,
    val px: Int,
)

/** A language version of a page: its `hreflang` (`az`, `en-GB`, `x-default`) and its absolute address. */
data class AlternateFact(
    val language: String,
    val url: String,
)

/** An image of the page: [alt] null when the attribute is missing; [loaded] false only for one that finished and failed. */
data class ImageFact(
    val src: String,
    val alt: String?,
    val loaded: Boolean,
)

/** A visible link: its text (or accessible name) and its absolute address. */
data class LinkFact(
    val text: String,
    val url: String,
    /** The text of the list entry (`li`, `tr`, `article`) the link stands in; empty when it stands in none. */
    val row: String = "",
)

/**
 * Where a text stands in the lists of the current page ([BrowserSession.rowsWith]). A row is an entry a list keeps: `li`,
 * `tr`, `article`, their ARIA roles, or an element named an item; a text in a heading or a message is in no row.
 */
data class TextRows(
    /** How many visible rows show the text. */
    val rows: Int,
    /** The most rows of one list that say the same but for their numbers (`#12 Tea`, `#13 Tea`); 1 when each is its own. */
    val alike: Int,
    /** The page's main headings and chosen tabs, without numbers and without the text: the same view shows the same. */
    val view: String,
    /** The page offers more of a list ("Next", "Load more"), so a row that is not shown may be on another part. */
    val partial: Boolean = false,
    /** The addresses the rows, or the text itself, link to, in page order. */
    val links: List<String> = emptyList(),
    /** False when the page asked no server for anything by script and keeps nothing in the browser: it shows, but stores nothing. */
    val keeps: Boolean = true,
    /** The rows, and everything else here, are those of a frame in the page. */
    val inFrame: Boolean = false,
)

/** A field a visitor can fill beside a button ([BrowserSession.formFields]). [selector] addresses it in the current page. */
data class FormField(
    val selector: String,
    /** `text`, `email`, `number`, `select`, `textarea`, …: the input's type, or the tag; `password` for a text field called one. */
    val type: String,
    val label: String,
    /** The page says it may stay empty, or it is a coupon or a remark beside other fields. */
    val optional: Boolean,
    /** The page says it must be filled (`required`, a star), or it is what the thing is called: a name, a title, a subject. */
    val required: Boolean = false,
    /** What a `<select>` offers, by value; empty for any other field. */
    val options: List<String> = emptyList(),
    /** How the page names each of [options], in the same order. */
    val optionLabels: List<String> = emptyList(),
    /** What stands in the field now; empty for a password. */
    val value: String = "",
    /** A text field the page itself means for a number: its keyboard, its pattern, or the number that stands in it. */
    val numeric: Boolean = false,
    /** The least and the most the field says it takes; empty when it does not say. */
    val min: String = "",
    val max: String = "",
    /** What else the page calls the field: its name, its id and its placeholder, for a field whose label says little. */
    val names: String = "",
    /** What the page shows in the empty field as an example (its placeholder). */
    val example: String = "",
    /** The most characters the field takes; 0 when it does not say. */
    val length: Int = 0,
    /** Whether [value] is all that stands there; false for a long text or one of several lines, which is shown shortened. */
    val exact: Boolean = true,
    /** What the page shows in the field's own row, card or form, with what stands in its fields: which thing it belongs to. */
    val beside: String = "",
)

/** Where an element stands in the browser window ([BrowserSession.windowPlace]), without scrolling. */
data class WindowPlace(
    /** The page shows it at all, in the window or not. */
    val visible: Boolean,
    /** Its whole box is within the window. */
    val inside: Boolean = false,
    /** What lies over it, in a few words; null when nothing does. */
    val coveredBy: String? = null,
) {
    /** A visitor sees it as the window stands now. */
    val seen: Boolean get() = visible && inside && coveredBy == null

    fun describe(): String =
        when {
            !visible -> "not on the page"
            !inside -> "on the page, but not wholly in the window"
            coveredBy != null -> "in the window, but covered by $coveredBy"
            else -> "in the window"
        }
}

/** One slow request to the target: `GET /api/reports` answered in [millis] ms (browser-measured, request to end). */
data class SlowResponse(
    val method: String,
    val path: String,
    val millis: Long,
) {
    fun describe(): String = "$method $path took $millis ms"
}

/**
 * One isolated browser context owned by one agent (own cookies, localStorage, sessionStorage).
 * Implementations confine every underlying browser call to the session's own thread (AGENTS.md rule 9);
 * callers may invoke these suspend functions from any coroutine.
 */
interface BrowserSession {
    val label: String

    /** Absolute URL or a path relative to [SessionOptions.baseUrl]. A leading slash stays under the target's own path. */
    suspend fun navigate(pathOrUrl: String)

    /**
     * The file the last click saved, then forgotten. Null when that click saved nothing. Adapters that do not
     * download keep the default.
     */
    fun takeDownloadNote(): String? = null

    /**
     * The files the page gave the browser at or after [since], oldest first, whether a click or the page's own script
     * started them. Nothing is forgotten by reading. A file that is still coming is waited for, about [patience] in all, and
     * then given up for good, so a caller that looks for one name says so ([named]) and leaves the others alone: they are
     * listed by name only. A browser that is gone, or was opened again since then, is a [BrowserActionException]: what it had
     * brought is not known. Sessions that cannot download keep the default: none.
     */
    suspend fun downloads(
        since: HarnessTimestamp,
        patience: Duration,
        named: Regex? = null,
    ): List<DownloadedFile> = emptyList()

    suspend fun snapshot(): PageSnapshot

    // Agent (LLM) actions address elements by snapshot ref.
    suspend fun click(ref: Int)

    /** Presses [key] on element [ref]. Adapters that cannot press keep the default. */
    suspend fun press(
        ref: Int,
        key: String,
    ): Unit = throw BrowserActionException("press is not implemented for this session")

    suspend fun fill(
        ref: Int,
        text: String,
        submit: Boolean = false,
    )

    /** Chooses [option] in the list [ref] and answers the name of the option chosen, which may be longer than what was asked. */
    suspend fun select(
        ref: Int,
        option: String,
    ): String

    // Deterministic `run` functions address elements by selector.
    suspend fun clickSelector(selector: String)

    /** Puts the pointer on [selector], so what the page shows only then can be used next. Adapters that cannot keep the default. */
    suspend fun hoverSelector(selector: String): Unit = throw BrowserActionException("hover is not implemented for this session")

    /** Two clicks on [selector] at once, as an impatient visitor makes them. Adapters that cannot keep the default. */
    suspend fun doubleClickSelector(selector: String): Unit =
        throw BrowserActionException("a double click is not implemented for this session")

    /**
     * From now on a page of [host] whose path (with its query) is [closed] is not even asked for, whatever leads there: a
     * click, a form, a script, the back button. The page stays where it is and [takeKeptOff] names the path. Adapters that
     * cannot keep the default.
     */
    suspend fun keepOff(
        host: String,
        closed: (pathAndQuery: String) -> Boolean,
    ) {}

    /** The closed path the page wanted to open since this was last asked; null for none. */
    suspend fun takeKeptOff(): String? = null

    /**
     * Presses [selector] to see what it opens while nothing the page writes leaves the browser: until [endLookBehind] every
     * request that could change something is stopped. Refused on a page that could write past that (a WebSocket, a service
     * worker). [typed] is put into the fields first (selector to text), for a button that only leads on from a form that is
     * filled in. Adapters that cannot keep the default.
     */
    suspend fun lookBehind(
        selector: String,
        typed: Map<String, String> = emptyMap(),
    ): Unit = throw BrowserActionException("looking behind a button is not implemented for this session")

    /**
     * Leaves the page [lookBehind] was used on for an empty one, puts back what the site had kept in the browser before the
     * press (a language, an opened guide), lets requests through again and tells which were stopped.
     */
    suspend fun endLookBehind(): List<String> = emptyList()

    /** Presses [key] on the element [selector] names. Adapters that cannot press keep the default. */
    suspend fun pressSelector(
        selector: String,
        key: String,
    ): Unit = throw BrowserActionException("press is not implemented for this session")

    suspend fun fillSelector(
        selector: String,
        text: String,
    )

    /** [select] by selector. */
    suspend fun selectSelector(
        selector: String,
        option: String,
    ): String

    /**
     * Attaches [file] to the file field [ref], or to the button [ref] that opens the file chooser. Sessions that
     * cannot attach files (read-only ones) refuse.
     */
    suspend fun upload(
        ref: Int,
        file: Path,
    ): Unit = throw BrowserActionException("This browser session cannot attach files")

    /** [upload] by selector, for flows: the first match, hidden or not (file fields are often hidden behind a button). */
    suspend fun uploadSelector(
        selector: String,
        file: Path,
    ): Unit = throw BrowserActionException("This browser session cannot attach files")

    suspend fun readText(selector: String): String?

    /**
     * What stands in the field [selector] names at this moment, typed or set by the page; for a choice, the words of
     * what is chosen. Null when it is no field, or a password, which is never read back.
     */
    suspend fun fieldValue(selector: String): String? = null

    /** The attribute as the page wrote it; `checked` tells whether the box is ticked at this moment. */
    suspend fun readAttribute(
        selector: String,
        attribute: String,
    ): String?

    /**
     * Waits until [text] is on the page: any part of the visible text, ignoring case. [exact] asks for whole words:
     * the text must not be a part of a longer word (`Ad boş` is not found in `Soyad boş`).
     */
    suspend fun waitForText(
        text: String,
        timeout: Duration,
        exact: Boolean = false,
    ): WaitOutcome

    suspend fun waitForSelector(
        selector: String,
        timeout: Duration,
    ): WaitOutcome

    /** Whether [text] is visible now, matched like [waitForText]. */
    suspend fun isTextVisible(
        text: String,
        exact: Boolean = false,
    ): Boolean

    /**
     * Starts watching the current page for [text] (matched like [waitForText]) under [key], replacing an earlier watch
     * with that key. Answers [TextWatch.WasThere] when the text is visible already (nothing to watch for), else
     * [TextWatch.NotYet]; the page then times the text's first appearance on its own, without further calls, until
     * [stopTextWatch]. A watch lives in the page: navigating away or reloading ends it. Sessions that cannot watch
     * keep the default: [TextWatch.Lost].
     */
    suspend fun watchText(
        key: String,
        text: String,
        exact: Boolean = false,
    ): TextWatch = TextWatch.Lost

    /**
     * Ends the watch [key] and says what it saw: [TextWatch.Seen] with the harness time the text appeared,
     * [TextWatch.NotYet], [TextWatch.WasThere], or [TextWatch.Lost] when there is no such watch in the current page.
     */
    suspend fun stopTextWatch(key: String): TextWatch = TextWatch.Lost

    suspend fun isSelectorVisible(selector: String): Boolean

    suspend fun count(selector: String): Int

    suspend fun currentUrl(): String

    /** The browser window as a picture (JPEG in the real browser; the artifact store names it by its bytes). */
    suspend fun screenshot(): ByteArray

    /** Accessibility tree as YAML (Playwright ARIA snapshot). */
    suspend fun accessibilitySnapshot(): String

    suspend fun domSnapshot(): String

    /**
     * Saves the session's cookies, localStorage and the open tabs' sessionStorage to [path] (Playwright's storage state
     * format; sessionStorage as `origins[].sessionStorage`), readable by its owner only.
     */
    suspend fun saveStorageState(path: Path)

    /**
     * Tags the session's next requests with [id] as `X-Petek-Correlation-Id` (null stops it) when the session was opened
     * with [SessionOptions.correlationHeader]; otherwise nothing happens.
     */
    suspend fun setCorrelationId(id: String?) = Unit

    /**
     * HTTP call that carries this session's cookies and, to the target, the credential headers its page sent there
     * itself (for `http_status` assertions); see [HttpProbeResult.credentials].
     */
    suspend fun request(
        method: String,
        path: String,
        body: String? = null,
    ): HttpProbeResult

    suspend fun networkObservation(): NetworkObservation

    /**
     * The dialogs accepted since the previous call, oldest first, and forgets them, so each dialog is reported once.
     * Callers drain after an action to show the model and the evidence what the page asked. Sessions that cannot
     * see dialogs keep the default: none.
     */
    suspend fun drainDialogs(): List<DialogEvent> = emptyList()

    /**
     * The mutating requests the page sent to the target's origin (scheme, host and port of [SessionOptions.baseUrl])
     * whose answers the session saw at or after [since], oldest first. Unlike [drainDialogs] nothing is forgotten, so
     * several readers may ask for overlapping windows. Requests to other origins (analytics, CDNs) and requests made
     * by [request] (assertion probes, not the page) are not included.
     *
     * An answer is timestamped when the session sees it, which may be a moment after it arrived; reading makes the
     * session catch up first. A caller that wants only the requests of one action therefore reads once right before
     * taking the action's start time (so answers to earlier requests are seen, and timestamped, before it) and once
     * after the action. Sessions that cannot see network traffic keep the default: none.
     */
    suspend fun mutations(since: HarnessTimestamp): List<ObservedMutation> = emptyList()

    /**
     * Console errors, failed requests to the target and requests that took at least [slowAfter], seen at or after
     * [since]. Sessions that cannot see them keep the default: nothing seen.
     */
    suspend fun health(
        since: HarnessTimestamp,
        slowAfter: Duration,
    ): PageHealth = PageHealth.NONE

    /** Paths of the links on the current page that stay on the target's origin (no `mailto:`, no other hosts). */
    suspend fun links(): List<String> = emptyList()

    /** The browser's back button; false when there was no page to go back to (or the session cannot). */
    suspend fun goBack(): Boolean = false

    /** Forgets the session's cookies, as an expired session would; sessions that cannot keep the default no-op. */
    suspend fun clearCookies() = Unit

    /** Signs the browser out without the site's help: forgets its cookies and what the open page's site stored in it. */
    suspend fun forgetSignIn() = clearCookies()

    /**
     * Shows the current page at [width] × [height] (a phone), measures how many pixels it is wider than the screen
     * and restores the session's own viewport; null when the session cannot measure.
     */
    suspend fun horizontalOverflow(
        width: Int,
        height: Int,
    ): Int? = null

    /**
     * Shows the pages at [width] × [height] from now on (a phone, a tablet, a desktop) and returns the viewport it had
     * before, so the caller can put it back; null when the session cannot change it.
     */
    suspend fun resizeViewport(
        width: Int,
        height: Int,
    ): Viewport? = null

    /**
     * Where the element [selector] names, or the text [text] (any case), stands in the window now; of several the one a
     * visitor sees best. Exactly one of the two is given. Null when the session cannot tell.
     */
    suspend fun windowPlace(
        selector: String?,
        text: String?,
    ): WindowPlace? = null

    /** What a visitor can check on the current page without acting on it ([PageFacts]); null when the session cannot read it. */
    suspend fun pageFacts(): PageFacts? = null

    /** What keeps a visitor with a screen reader or without a mouse from using the page; null when the session cannot tell. */
    suspend fun accessFacts(): AccessFacts? = null

    /** What the page lets a visitor put into a basket and what its basket holds; null when the session cannot tell. Presses nothing. */
    suspend fun basketFacts(): BasketFacts? = null

    /**
     * Opens and closes again what the page says opens a menu or a dialog, and tells what lies partly outside the screen.
     * It presses, so the caller first lets nothing out that writes ([holdWrites]); empty when the session cannot tell.
     */
    suspend fun layersOutside(): List<LayerFact> = emptyList()

    /** Where [text] stands in the lists of the current page, matched like [waitForText]; null when the session cannot read it. */
    suspend fun rowsWith(text: String): TextRows? = null

    /**
     * The main list of the current page with what sorts, filters and pages it; [wanted] is the [ListFacts.mark] of the list to
     * read again, or a CSS selector of the list. Null when the page has none, or the session cannot read it.
     */
    suspend fun listFacts(wanted: String? = null): ListFacts? = null

    /**
     * From now on every request that could change something on a server is stopped in the browser, until [releaseWrites];
     * those in [asked] (`POST /search`, as [ObservedMutation] names them) pass when they ask what the page now shown asked by
     * only being opened. No WebSocket is opened either: a page that holds one open is left and opened anew without it. False
     * when the session, or the page it shows (a service worker), cannot be held so.
     */
    suspend fun holdWrites(asked: Set<String> = emptySet()): Boolean = false

    /** Whether [holdWrites] still keeps everything: a page opened since may be served by a service worker by now. */
    suspend fun stillHoldsWrites(): Boolean = false

    /** What [holdWrites] stopped since this was last asked (`POST https://site.example/save`). */
    suspend fun stoppedWrites(): List<String> = emptyList()

    /** The same as [stoppedWrites], and takes them like it, with the things each request names. */
    suspend fun stoppedRequests(): List<StoppedWrite> = stoppedWrites().map { StoppedWrite(it, known = false) }

    /**
     * While writes are held, those that [rule] says yes to go out all the same, from now on until it is null again; everything else stays
     * stopped. [rule] is asked in the middle of the request, so it only looks at what it is given, and notes it at most. Each is told which of [words]
     * it holds ([StoppedWrite.says]). A session that cannot do so lets none out.
     */
    suspend fun letThrough(
        words: Set<String> = emptySet(),
        rule: ((StoppedWrite) -> Boolean)?,
    ) {}

    suspend fun releaseWrites() {}

    /**
     * The visible, editable fields of the form the button [submitSelector] belongs to (its `<form>`, or the nearest part of
     * the page around it that has fields), in page order; null when the session cannot read them.
     */
    suspend fun formFields(submitSelector: String): List<FormField>? = null

    /** Loads the current address again without sending a form again; sessions that cannot throw. */
    suspend fun reload(): Unit = throw BrowserActionException("reload is not implemented for this session")

    /** How fast the current page became usable, as the browser timed it ([PageTiming]); null when the session cannot read it. */
    suspend fun pageTiming(): PageTiming? = null

    /**
     * The pages that opened since the last call and can be timed by now, in order; each is given once. Never throws for
     * a page it cannot read and never waits for one: a page still loading comes with a later call, and one that was left
     * before it loaded, or that answered with an error status, never comes. Empty when the session cannot tell.
     */
    suspend fun takeOpenedPages(): List<OpenedPage> = emptyList()

    /**
     * A look of the current page for comparing releases ([LookRequest], `site_health`'s `look`); null when this session
     * cannot take one, or the page navigated away during it. The page is left at its top, with nothing added to it.
     */
    suspend fun look(request: LookRequest): PageLook? = null

    suspend fun close()
}

fun interface BrowserSessionFactory {
    suspend fun open(options: SessionOptions): BrowserSession
}

enum class BrowserTopology {
    /**
     * Chromium browser servers shared by the agents; each agent connects with its own Playwright instance. One server
     * hosts up to [BrowserEngineConfig.contextsPerBrowser] sessions, and more servers start as more agents open
     * sessions, so any number of agents can run.
     */
    SHARED_SERVER,

    /** Fallback: one Chromium per agent. Heavier, but independent of the server protocol. */
    PER_SESSION,
}

/**
 * @property contextsPerBrowser how many sessions (browser contexts) one shared browser server hosts before the next
 *   server starts (SHARED_SERVER only). It shards large runs over several Chromium processes, so one browser never
 *   carries hundreds of contexts; it is not a limit on the number of sessions. Must be at least 1.
 */
data class BrowserEngineConfig(
    val headless: Boolean = true,
    val topology: BrowserTopology = BrowserTopology.SHARED_SERVER,
    val slowMo: Duration = Duration.ZERO,
    val contextsPerBrowser: Int = DEFAULT_CONTEXTS_PER_BROWSER,
    /**
     * Accept TLS certificates the browser does not trust (a staging site with a self-signed certificate, a corporate
     * proxy that re-signs traffic). Off by default: a target with a broken certificate is a finding, not noise, unless
     * the owner says otherwise.
     */
    val ignoreTlsErrors: Boolean = false,
    /** The language the testers' browsers ask the site for (`Accept-Language`, `navigator.language`), such as `en-US`. */
    val locale: String = DEFAULT_LOCALE,
) {
    init {
        require(contextsPerBrowser >= 1) { "contextsPerBrowser must be at least 1, was $contextsPerBrowser" }
    }

    companion object {
        /** Twenty contexts keep one Chromium responsive; 100 agents then use five browser servers. */
        const val DEFAULT_CONTEXTS_PER_BROWSER = 20
        const val DEFAULT_LOCALE = "az-AZ"
    }
}

/**
 * Prints a self-contained HTML document ([html]: every image inside it) to a PDF file ([pdf]) with the browser's own
 * print, offline: nothing the document names is fetched.
 */
fun interface HtmlPdfPrinter {
    suspend fun print(
        html: Path,
        pdf: Path,
    )
}

/** Owns the browser process(es). [start] returns the factory agents use to open their sessions. */
interface BrowserEngine {
    suspend fun start(config: BrowserEngineConfig): BrowserSessionFactory

    suspend fun stop()
}

open class BrowserActionException(
    message: String,
    cause: Throwable? = null,
) : PetekException(message, cause)

/** The page is closed to testers (by the site's `robots.txt` or by who opened it for testing): nothing was done there. */
class ClosedPageException(
    message: String,
) : BrowserActionException(message)

/**
 * The browser context itself is gone (the page or browser crashed, or was closed under the session): no call on this
 * session can succeed any more. The runner answers it by restoring the tester in a new context with the same identity
 * and its saved `storage_state` (docs/PLAN.md Faza 3).
 */
class BrowserContextLostException(
    message: String,
    cause: Throwable? = null,
) : BrowserActionException(message, cause)
