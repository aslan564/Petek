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

package az.petek.dashboard.infrastructure

import java.net.InetAddress
import java.net.URI
import java.net.URISyntaxException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Who may talk to the panel. The server listens on the loopback interface only; on top of that:
 * - the `Host` header must name a loopback host, so a web page elsewhere cannot reach the panel through DNS rebinding;
 * - a browser `Origin` (sent with every cross-origin request and every POST) must be a loopback origin too;
 * - every request proves it holds [token] (random per process): the page's own link `/?token=…` signs a browser in
 *   with a cookie, a program sends [TOKEN_HEADER]; every mutating request carries [TOKEN_HEADER] too. See [PanelAccess].
 */
internal class RequestGuard(
    host: String,
    val token: String = newToken(),
) {
    private val allowedHosts = setOf("127.0.0.1", "localhost", "::1", host.lowercase().removeSurrounding("[", "]"))

    /** Requests without a Host header (HTTP/1.0 tools) are local by construction of the loopback bind. */
    fun hostAllowed(header: String?): Boolean = header == null || hostName(header) in allowedHosts

    fun originAllowed(header: String?): Boolean {
        if (header == null) return true
        val host =
            try {
                URI(header).host
            } catch (_: URISyntaxException) {
                null
            }
        return host != null && host.lowercase().removeSurrounding("[", "]") in allowedHosts
    }

    /** Constant-time comparison, so the token cannot be guessed byte by byte from response times. */
    fun tokenValid(header: String?): Boolean =
        header != null && MessageDigest.isEqual(header.toByteArray(Charsets.UTF_8), token.toByteArray(Charsets.UTF_8))

    private fun hostName(header: String): String {
        val name =
            if (header.startsWith("[")) {
                header.substringBefore(']').removePrefix("[")
            } else if (header.count { it == ':' } == 1) {
                header.substringBefore(':')
            } else {
                header
            }
        return name.lowercase()
    }

    companion object {
        const val TOKEN_HEADER = "X-Petek-Token"

        /** The query parameter of the page's own link that signs a browser in (see [PanelAccess]). */
        const val TOKEN_PARAMETER = "token"
        private const val TOKEN_BYTES = 32

        fun newToken(): String {
            val bytes = ByteArray(TOKEN_BYTES).also(SecureRandom()::nextBytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        /** The sign-in cookie of the page on [port]; one per port, since browsers share cookies across ports. */
        fun cookieName(port: Int): String = "petek_$port"

        /** The page's own link: [base] (`http://host:port/`) with the secret that signs a browser in. */
        fun openUri(
            base: URI,
            token: String,
        ): URI = URI("$base?$TOKEN_PARAMETER=$token")

        /** Whether [host] (a name or an address, IPv6 with or without brackets) is the loopback interface. */
        fun isLoopback(host: String): Boolean =
            try {
                InetAddress.getByName(host.removeSurrounding("[", "]")).isLoopbackAddress
            } catch (_: UnknownHostException) {
                false
            }
    }
}
