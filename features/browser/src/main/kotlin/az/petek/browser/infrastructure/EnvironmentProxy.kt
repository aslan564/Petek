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

import az.petek.browser.domain.BrowserProxy
import az.petek.core.security.Secret
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** The machine's own way out for one site, and the hosts reached without it. */
internal data class SystemProxy(
    val proxy: BrowserProxy,
    /** Playwright's form of `NO_PROXY`: hosts and `.suffixes`, by commas. */
    val bypass: String,
)

/**
 * The proxy of the machine's environment (`HTTPS_PROXY`, `HTTP_PROXY`, `ALL_PROXY`, `NO_PROXY`), as a company network sets
 * it. Chromium reads these by itself, but the direct requests of a session (link and status checks) do not: behind such
 * a proxy the page opened while every check of its links failed with an unknown host. A tester's own proxy
 * (`PETEK_PROXIES`) always wins over it, and a site on this machine is never sent through one.
 */
internal object EnvironmentProxy {
    fun forSite(
        site: URI,
        environment: Map<String, String> = System.getenv(),
    ): SystemProxy? = site.host?.let { forHost(site.scheme.equals("https", ignoreCase = true), it, environment) }

    /** The same for [name], which may be one no address can be made of (`my_files.example`). */
    fun forHost(
        secure: Boolean,
        name: String,
        environment: Map<String, String> = System.getenv(),
    ): SystemProxy? {
        val host = name.lowercase()
        val direct =
            environment
                .named("NO_PROXY")
                .orEmpty()
                .split(',')
                .map { it.trim().lowercase() }
        if (isLoopback(host) || direct.any { reaches(it, host) }) return null
        val names = listOf(if (secure) "HTTPS_PROXY" else "HTTP_PROXY", "ALL_PROXY")
        val address = names.firstNotNullOfOrNull { environment.named(it) } ?: return null
        val uri = runCatching { URI(if ("://" in address) address else "http://$address") }.getOrNull()
        if (uri?.host == null) return null
        val server = "${uri.scheme}://${uri.host}${if (uri.port > 0) ":${uri.port}" else ""}"
        val user = uri.rawUserInfo?.split(':', limit = 2)?.map { URLDecoder.decode(it.replace("+", "%2B"), StandardCharsets.UTF_8) }
        val bypass = (LOOPBACK + direct).filter { it.isNotEmpty() && '/' !in it }.map { it.removePrefix("*") }.distinct()
        return SystemProxy(BrowserProxy(server, user?.first(), user?.getOrNull(1)?.let(::Secret)), bypass.joinToString(","))
    }

    /** Both spellings are in use (`https_proxy`, `HTTPS_PROXY`); an empty value sets none. */
    private fun Map<String, String>.named(name: String): String? =
        listOf(name.lowercase(), name).firstNotNullOfOrNull { get(it)?.trim()?.ifEmpty { null } }

    private fun isLoopback(host: String): Boolean =
        host in LOOPBACK || host == "::1" || host.startsWith("127.") || host.endsWith(".localhost")

    private fun reaches(
        entry: String,
        host: String,
    ): Boolean {
        if (entry == "*") return true
        val name = entry.removePrefix("*").removePrefix(".").substringBefore(':')
        return name.isNotEmpty() && (host == name || host.endsWith(".$name"))
    }

    private val LOOPBACK = listOf("localhost", "127.0.0.1", "[::1]")
}
