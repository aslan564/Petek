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

package az.petek.verification.domain

import az.petek.campaign.domain.ApiAddress
import az.petek.campaign.domain.TemplateContext
import java.net.URI

/**
 * Request paths of `oracle` and `http_status` assertions, which are sent to the target (the latter with the agent's
 * cookies and any method, e.g. POST or DELETE).
 *
 * Placeholder values come from places the harness does not control: the target's page (`dom`, `url_regex`), the
 * oracle or an agent's own report. So they are percent-encoded before substitution ([encodeValues]): an id such as
 * `42/../../admin` stays inside its path segment or query value instead of changing the endpoint. The rendered path
 * must then be a plain path on the target ([problem]): it starts with a single `/` (no absolute or protocol-relative
 * URL that would bypass the target policy), has no `.`/`..` segments, backslashes, spaces or control characters.
 */
object TargetPath {
    /** Characters kept as they are: RFC 3986 unreserved plus `@`, which is legal in paths and queries (e-mails). */
    private const val KEPT = "-._~@"

    private const val HEX = "0123456789ABCDEF"

    private val DOT_SEGMENTS = setOf(".", "..")

    fun encodeValues(context: TemplateContext): TemplateContext =
        TemplateContext(
            lastId = context.lastId?.let(::encode),
            self = context.self.mapValues { encode(it.value) },
            eventIds = context.eventIds.mapValues { encode(it.value) },
            testers = context.testers.mapValues { (_, fields) -> fields.mapValues { encode(it.value) } },
            pass = context.pass?.let(::encode),
            // An ISO date is digits and hyphens: nothing to encode.
            today = context.today,
        )

    /** Percent-encodes [value] as UTF-8 so it can only ever be one path segment or one query value. */
    fun encode(value: String): String =
        buildString {
            value.toByteArray(Charsets.UTF_8).forEach { byte ->
                val code = byte.toInt() and 0xff
                val char = code.toChar()
                if (code < 0x80 && (char.isLetterOrDigit() || char in KEPT)) {
                    append(char)
                } else {
                    append('%').append(HEX[code shr 4]).append(HEX[code and 0x0f])
                }
            }
        }

    /**
     * [path] in one form whatever wrote it (RFC 3986 normalization): an escape of a character that may stand as it is
     * in a path (unreserved, sub-delims, `:`, `@`) becomes the character, every other escape gets upper-case hex, and
     * a character that may not stand in a path (a space, `ə`, a stray `%`) is escaped as UTF-8. `/`, `?` and `#`
     * keep their meaning: an escaped `%2F` stays escaped. A browser's request path and a scenario's rendered path
     * compare equal in this form when they address the same resource.
     */
    fun canonical(path: String): String =
        buildString {
            var index = 0
            while (index < path.length) {
                val char = path[index]
                val escaped = if (char == '%') hexByte(path, index + 1) else null
                when {
                    escaped != null -> {
                        val decoded = escaped.toChar()
                        if (escaped < 0x80 && decoded.isPathChar()) append(decoded) else appendEscape(escaped)
                        index += 3
                    }

                    char.code < 0x80 && (char.isPathChar() || char == '/' || char == '?' || char == '#') -> {
                        append(char)
                        index++
                    }

                    else -> {
                        val end = if (char.isHighSurrogate() && index + 1 < path.length) index + 2 else index + 1
                        path.substring(index, end).toByteArray(Charsets.UTF_8).forEach { appendEscape(it.toInt() and 0xff) }
                        index = end
                    }
                }
            }
        }

    private fun hexByte(
        text: String,
        at: Int,
    ): Int? {
        if (at + 1 >= text.length) return null
        val high = Character.digit(text[at], 16)
        val low = Character.digit(text[at + 1], 16)
        return if (high < 0 || low < 0) null else high * 16 + low
    }

    private fun StringBuilder.appendEscape(code: Int) {
        append('%').append(HEX[code shr 4]).append(HEX[code and 0x0f])
    }

    /** Characters that may stand unescaped in a path segment: unreserved, sub-delims, `:` and `@`. */
    private fun Char.isPathChar(): Boolean = code < 0x80 && (isLetterOrDigit() || this in PATH_KEPT)

    private const val PATH_KEPT = "-._~!$&'()*+,;=:@"

    /**
     * Why [path] must not be requested, or null when it is a plain path on the target, or on the site's API host
     * ([apiOrigin], a full `api_prefix`) followed by such a path.
     */
    fun problem(
        path: String,
        apiOrigin: URI? = null,
    ): String? {
        if (apiOrigin != null && ApiAddress.onOrigin(path, apiOrigin)) return problem(path.substring(apiOrigin.toString().length))
        val route = path.substringBefore('?').substringBefore('#')
        return when {
            !path.startsWith('/') -> "must start with '/' (absolute URLs are not allowed)"
            path.startsWith("//") -> "must not start with '//' (protocol-relative URL)"
            '\\' in path -> "must not contain '\\'"
            path.any { it.code <= 0x20 || it.code == 0x7f } -> "must not contain spaces or control characters"
            route.split('/').any { it.replace("%2e", ".", ignoreCase = true) in DOT_SEGMENTS } -> "must not contain '.' or '..' segments"
            else -> null
        }
    }
}
