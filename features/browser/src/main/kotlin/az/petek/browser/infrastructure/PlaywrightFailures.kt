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

import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserContextLostException
import com.microsoft.playwright.PlaywrightException
import java.io.IOException

/**
 * Runs one browser [action] and turns Playwright and I/O failures into a [BrowserActionException] whose message is
 * a short, single-line reason the agent (and the report) can use. [typedText] is text the action types into the
 * page: it may be a password, so it is masked in the message, and the original exception is not attached as the
 * cause when its own message contains it.
 */
internal inline fun <T> translatingFailures(
    action: String,
    typedText: String? = null,
    block: () -> T,
): T =
    try {
        block()
    } catch (e: PlaywrightException) {
        throw PlaywrightFailures.describe(action, e, typedText)
    } catch (e: IOException) {
        throw PlaywrightFailures.describe(action, e, typedText)
    } catch (_: StackOverflowError) {
        // One tester's page went deeper than the thread's stack ([ConfinedThread]): that ends this action, not everybody's run.
        throw PlaywrightFailures.describe(action, IllegalStateException(PlaywrightFailures.TOO_MUCH_AT_ONCE), typedText)
    }

internal object PlaywrightFailures {
    const val TOO_MUCH_AT_ONCE = "the page asked for more at once than the browser's connection can take"
    private const val MAX_REASON_CHARS = 400

    /** How much of a shortened reason is taken from the end, where Playwright names what blocked the action. */
    private const val TAIL_CHARS = 160

    /** A header as an HTTP call's log writes it: an RFC 9110 token, a colon and the value. */
    private val HEADER_LINE = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+: .*")

    /**
     * The failure of [action] as a [BrowserActionException]. [typedText] and [secrets] are masked in the reason; the
     * original exception is kept as the cause only when [keepCause] and its own message contains none of them, since
     * a logged cause would print them whole.
     */
    fun describe(
        action: String,
        failure: Exception,
        typedText: String?,
        secrets: Collection<String> = emptyList(),
        keepCause: Boolean = true,
    ): BrowserActionException {
        val raw = failure.message.orEmpty()
        val masked = (listOfNotNull(typedText) + secrets).filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }
        val reason = masked.fold(reasonOf(raw)) { text, secret -> mask(text, secret) }
        val cause = if (!keepCause || masked.any { raw.contains(it) }) null else failure
        if (isLostContext(raw)) return BrowserContextLostException("$action failed: $reason", cause)
        return BrowserActionException("$action failed: $reason", cause)
    }

    /** Playwright's own words when a document went away under a question. */
    const val NAVIGATED = "Execution context was destroyed"

    /** Whether [raw] says that the document went away under the question: the next one can be asked. */
    fun isNavigation(raw: String): Boolean = raw.contains(NAVIGATED)

    /** Whether [raw] says that the page, context or browser is gone, so nothing asked of it can be judged. */
    fun isLostContext(raw: String): Boolean = LOST_CONTEXT.any { raw.contains(it, ignoreCase = true) }

    /** A short value ("5") is masked only where it stands alone: inside `15000ms` or `#field5` it is no value of anybody. */
    private fun mask(
        text: String,
        secret: String,
    ): String =
        if (secret.length >= SecretRedactor.MIN_FREE_TEXT_LENGTH) {
            text.replace(secret, "***")
        } else {
            Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(secret) + "(?![\\p{L}\\p{N}])").replace(text, "***")
        }

    /** What Playwright says when the page, context or browser behind a session, or its own driver, is gone for good. */
    private val LOST_CONTEXT =
        listOf(
            "Target page, context or browser has been closed",
            "Target crashed",
            "Page crashed",
            "Browser has been closed",
            "Playwright connection closed",
            "Failed to read message from driver",
        )

    /**
     * Playwright Java renders driver errors as `Error { message='…' name='…' stack='…' }` followed by a `Call log:`
     * section. The reason is the message plus the call log (what Playwright was waiting for), on one line, without
     * the Node.js stack trace. The header lines an HTTP call logs (`authorization: Bearer …`, `cookie: …`) are left
     * out: they carry the session's credentials and say nothing about why the call failed.
     */
    fun reasonOf(raw: String): String {
        val message =
            if (raw.contains("message='")) {
                raw.substringAfter("message='").substringBefore("\n  name='")
            } else {
                raw.substringBefore("\nCall log:")
            }
        val callLog =
            raw
                .substringAfter("\nCall log:", missingDelimiterValue = "")
                .lineSequence()
                .map { it.trim().trimStart('-', ' ') }
                .filter { it.isNotEmpty() && !HEADER_LINE.matches(it) }
                .toList()
        val reason =
            buildString {
                append(oneLine(message))
                if (callLog.isNotEmpty()) append(" (").append(callLog.joinToString("; ")).append(')')
            }
        return when {
            reason.isBlank() -> "unknown browser error"
            reason.length > MAX_REASON_CHARS -> keepTail(reason)
            else -> reason
        }
    }

    /**
     * The useful part of a Playwright timeout sits at the end (`intercepts pointer events`, a download). Keeping only
     * the head drops it. The head stays so the timeout itself is still visible.
     */
    private fun keepTail(reason: String): String {
        val tail = minOf(TAIL_CHARS, MAX_REASON_CHARS - 2)
        val head = MAX_REASON_CHARS - 1 - tail
        return reason.take(head) + "…" + reason.takeLast(tail)
    }

    private fun oneLine(text: String): String =
        text
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
}
