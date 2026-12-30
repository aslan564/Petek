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
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URI
import java.util.Base64
import javax.net.ssl.SSLSocketFactory

/**
 * Connects to a site for [OnlyWayOut] the way the session itself does: through the tester's own proxy, else through the one of
 * the machine's environment unless the host is reached without it ([EnvironmentProxy]), else directly.
 */
internal class ProxiedSockets(
    private val own: BrowserProxy?,
    private val environment: (String, Int) -> BrowserProxy? = { host, port ->
        val scheme = if (port == HTTP) "http" else "https"
        EnvironmentProxy.forSite(URI(scheme, null, host, port, null, null, null))?.proxy
    },
) {
    fun connect(
        host: String,
        port: Int,
    ): Socket {
        val proxy = own ?: environment(host, port) ?: return open(Socket(), InetSocketAddress(host, port))
        val at = URI(proxy.server)
        return when (at.scheme.lowercase()) {
            "socks5", "socks" -> {
                val socks = Proxy(Proxy.Type.SOCKS, InetSocketAddress(at.host, portOf(at, SOCKS)))
                open(Socket(socks), InetSocketAddress.createUnresolved(host, port))
            }

            "http", "https" -> {
                ask(proxy, at, if (':' in host) "[$host]:$port" else "$host:$port")
            }

            else -> {
                throw IOException("a proxy of the kind ${at.scheme} is not spoken to")
            }
        }
    }

    private fun ask(
        proxy: BrowserProxy,
        at: URI,
        site: String,
    ): Socket {
        val secure = at.scheme.equals("https", ignoreCase = true)
        val plain = open(Socket(), InetSocketAddress(at.host, portOf(at, if (secure) HTTPS else HTTP)))
        try {
            val socket =
                if (secure) (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, at.host, plain.port, true) else plain
            val who =
                proxy.username?.let { user ->
                    val pair = "$user:${proxy.password?.reveal().orEmpty()}".toByteArray()
                    "Proxy-Authorization: Basic ${Base64.getEncoder().encodeToString(pair)}\r\n"
                }
            socket.soTimeout = ANSWER_MS
            socket.getOutputStream().write("CONNECT $site HTTP/1.1\r\nHost: $site\r\n${who.orEmpty()}\r\n".toByteArray())
            val said = headOf(socket.getInputStream())
            if (!SAID_YES.containsMatchIn(said)) throw IOException("the proxy answered ${said.lineSequence().first()}")
            socket.soTimeout = 0
            return socket
        } catch (e: IOException) {
            plain.close()
            throw e
        }
    }

    /** Up to the empty line and not a byte further: what follows is the site's. */
    private fun headOf(input: InputStream): String {
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) {
            val next = input.read()
            if (next < 0 || head.length > LONGEST_HEAD) throw IOException("the proxy did not answer")
            head.append(next.toChar())
        }
        return head.toString()
    }

    private fun open(
        socket: Socket,
        address: InetSocketAddress,
    ): Socket =
        try {
            socket.tcpNoDelay = true
            socket.connect(address, CONNECT_MS)
            socket
        } catch (e: IOException) {
            socket.close()
            throw e
        }

    private fun portOf(
        at: URI,
        usual: Int,
    ) = if (at.port > 0) at.port else usual

    private companion object {
        const val HTTP = 80
        const val HTTPS = 443
        const val SOCKS = 1080
        const val CONNECT_MS = 15_000
        const val ANSWER_MS = 20_000
        const val LONGEST_HEAD = 16_384
        val SAID_YES = Regex("^HTTP/1\\.[01] 2\\d\\d")
    }
}
