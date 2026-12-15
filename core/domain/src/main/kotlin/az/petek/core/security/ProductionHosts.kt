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

package az.petek.core.security

import java.net.IDN

/**
 * The owner's production hosts (AGENTS.md rule 8) and the one comparison every guard uses against them: a host is
 * compared [normalize]d (trimmed, lower case, without brackets or a trailing dot, in its ASCII form), so
 * `Portal.Example.` and `portal.example` are the same host.
 *
 * [covers] fails closed: a web address (`http:` or `https:`) whose host cannot be read is treated as a production host
 * while there are any, because a guard that lets through what it cannot parse is no guard (a redirect, a link or an
 * agent's `Navigate` could otherwise reach production). The host is read by hand rather than with `java.net.URI`,
 * which refuses many addresses a browser sends as they are (a `|`, a `{`, a bad `%` escape).
 */
class ProductionHosts(
    hosts: Collection<String>,
) {
    /** The hosts as compared: see [normalize]. */
    val names: Set<String> = hosts.map(::normalize).filter(String::isNotEmpty).toSet()

    fun isEmpty(): Boolean = names.isEmpty()

    /** Whether [host] is one of the production hosts. */
    fun contains(host: String): Boolean = normalize(host) in names

    /** Whether a request to [url] goes to one of the hosts; an unreadable web address does while there are any. */
    fun covers(url: String): Boolean {
        if (names.isEmpty()) return false
        val scheme = url.substringBefore(':', missingDelimiterValue = "").trim().lowercase()
        if (scheme !in WEB_SCHEMES) return false
        val host = hostOf(url) ?: return true
        return host in names
    }

    companion object {
        private val WEB_SCHEMES = setOf("http", "https")

        /** A host as the guards compare it: trimmed, lower case, without brackets or trailing dots, IDN as ASCII. */
        fun normalize(host: String): String {
            val plain =
                host
                    .trim()
                    .removeSurrounding("[", "]")
                    .trimEnd('.')
                    .lowercase()
            return try {
                IDN.toASCII(plain, IDN.ALLOW_UNASSIGNED).lowercase()
            } catch (_: IllegalArgumentException) {
                plain
            }
        }

        /**
         * The normalized host of the absolute address [url] (`scheme://[user@]host[:port][/?#…]`), or null when it
         * names none that could be a host.
         */
        fun hostOf(url: String): String? {
            val afterScheme = url.substringAfter("://", missingDelimiterValue = "")
            if (afterScheme.isEmpty()) return null
            val authority = afterScheme.takeWhile { it !in "/?#\\" }.substringAfterLast('@')
            val name =
                if (authority.startsWith("[")) {
                    if (!authority.contains(']')) return null
                    authority.substringBefore(']') + "]"
                } else {
                    authority.substringBefore(':')
                }
            val host = normalize(name)
            return host.takeIf { it.isNotEmpty() && it.none { c -> c.isWhitespace() || c in "<>\"`{}|^%" } }
        }
    }
}
