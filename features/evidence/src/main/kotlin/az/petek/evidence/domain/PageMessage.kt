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

package az.petek.evidence.domain

import az.petek.core.model.MessageKeys

/**
 * How a check names the part of its step that keeps a [PageMessage], after its own name (`site_health: page message`). The
 * record is SKIPPED: neutral, since the step's own record says that the check failed; the judge reads the pages from it.
 */
const val PAGE_MESSAGE_ACTION = "page message"

/**
 * What the browser reported on one or more pages: [kind] (`console error`, `request failed`) and the browser's own [text]. A
 * message a whole site repeats is one problem, however many [pages] (`/a`, or `/a (phone)` on a screen) and testers met it.
 */
data class PageMessage(
    val kind: String,
    val text: String,
    val pages: List<String>,
) {
    /** What two reports of the same message have in common ([MessageKeys]). */
    val key: String get() = "$kind|${MessageKeys.of(text)}"

    /** `/a: console error: x`, or `console error on 40 pages, seen by 3 testers (/a, /b, /c and 37 more): x`. */
    fun said(testers: Int = 1): String {
        val shown = pages.distinctBy(::pathOf)
        val seen = if (testers > 1) ", seen by $testers testers" else ""
        if (shown.size == 1) return "${pages.first()}: $kind$seen: $text"
        val more = if (shown.size > EXAMPLES) " and ${shown.size - EXAMPLES} more" else ""
        return "$kind on ${shown.size} pages$seen (${shown.take(EXAMPLES).joinToString()}$more): $text"
    }

    /** The details that keep this message, each at most [limit] characters long, so no page is cut off; [read] joins them. */
    fun details(limit: Int): List<String> {
        val head = "$kind: $text"
        val parts = mutableListOf(StringBuilder(head))
        pages.forEach { page ->
            val line = "\n$INDENT$page"
            if (parts.last().length + line.length > limit && parts.last().length > head.length) parts += StringBuilder(head)
            parts.last().append(line)
        }
        return parts.map(StringBuilder::toString)
    }

    companion object {
        private const val EXAMPLES = 3
        private const val INDENT = "  "
        private val SCREEN = Regex(" \\((phone|tablet|desktop)\\)$")

        /** A problem of a check's outcome that is a message of the browser, as [said] writes it. */
        val SAID = Regex("(?:\\S+(?: \\((?:phone|tablet|desktop)\\))?: )?(?:console error|request failed)(?: on \\d+ pages \\(|: )")

        /** The same with whoever and wherever met it apart, and the browser's own text. */
        private val SAID_WHOLE =
            Regex(
                "(?:\\S+(?: \\((?:phone|tablet|desktop)\\))?: )?(console error|request failed)" +
                    "(?: on \\d+ pages(?:, seen by \\d+ testers)? \\(.*?\\)|(?:, seen by \\d+ testers)?): (.*)",
                RegexOption.DOT_MATCHES_ALL,
            )

        /** The [key] of the message [said] tells, wherever and by however many it was met; null when it tells none. */
        fun keyOf(said: String): String? =
            SAID_WHOLE.matchEntire(said)?.destructured?.let { (kind, text) -> "$kind|${MessageKeys.of(text)}" }

        private fun pathOf(page: String): String = page.replace(SCREEN, "")

        /** The messages kept in [details], each once ([key]) with all its pages. */
        fun read(details: List<String>): List<PageMessage> = joined(details.mapNotNull(::one))

        /** [messages] with the same message once, its pages together. */
        fun joined(messages: List<PageMessage>): List<PageMessage> =
            messages.groupBy { it.key }.values.map { same -> same.first().copy(pages = same.flatMap { it.pages }.distinct()) }

        private fun one(detail: String): PageMessage? {
            val lines = detail.lines()
            val pages = lines.drop(1).filter { it.startsWith(INDENT) }.map { it.trim() }
            val kind = lines.first().substringBefore(": ", "")
            return PageMessage(kind, lines.first().substringAfter(": "), pages).takeIf { kind.isNotEmpty() && pages.isNotEmpty() }
        }
    }
}
