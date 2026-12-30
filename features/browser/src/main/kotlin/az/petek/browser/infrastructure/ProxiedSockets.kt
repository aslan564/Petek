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
import java.net.Socket
import java.net.URI
import java.util.Base64
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Connects to a site for [OnlyWayOut] the way the session itself does: through the tester's own proxy, else through the one of
 * the machine's environment unless the host is reached without it ([EnvironmentProxy]), else directly.
 */
internal class ProxiedSockets(
    private val own: BrowserProxy?,
    /** The site under test: its own port says whether it is spoken to in the open. */
    private val site: URI? = null,
    private val tls: () -> SSLSocketFactory = { SSLSocketFactory.getDefault() as SSLSocketFactory },
    private val environment: (String, Int) -> BrowserProxy? = { host, port ->
        val open = port == HTTP || (port == site?.port && site.scheme.equals("http", ignoreCase = true))
        EnvironmentProxy.forHost(!open, host)?.proxy
    },
) {
    fun connect(
        host: String,
        port: Int,
    ): Socket {
        val proxy = own ?: environment(host, port) ?: return open(InetSocketAddress(host, port))
        val at = URI(proxy.server)
        return when (at.scheme.lowercase()) {
            "socks5", "socks" -> {
                val socket = open(InetSocketAddress(at.host, portOf(at, SOCKS)))
                orClosed(socket) { socket.also { askSocks(it, proxy, host, port) } }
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
        val plain = open(InetSocketAddress(at.host, portOf(at, if (secure) HTTPS else HTTP)))
        return orClosed(plain) {
            plain.soTimeout = ANSWER_MS
            val socket = if (secure) secured(plain, at.host) else plain
            val who =
                proxy.username?.let { user ->
                    val pair = "$user:${proxy.password?.reveal().orEmpty()}".toByteArray()
                    "Proxy-Authorization: Basic ${Base64.getEncoder().encodeToString(pair)}\r\n"
                }
            socket.getOutputStream().write("CONNECT $site HTTP/1.1\r\nHost: $site\r\n${who.orEmpty()}\r\n".toByteArray())
            val said = headOf(socket.getInputStream())
            if (!SAID_YES.containsMatchIn(said)) throw IOException("the proxy answered ${said.lineSequence().first()}")
            plain.soTimeout = 0
            socket
        }
    }

    /** The proxy hears a password next, so it has to be the one the name says and not only one with papers. */
    private fun secured(
        plain: Socket,
        host: String,
    ): Socket {
        val socket = tls().createSocket(plain, host, plain.port, true) as SSLSocket
        socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        socket.startHandshake()
        return socket
    }

    /**
     * Asks a SOCKS5 proxy (RFC 1928, RFC 1929) for [host] by its name. Java's own way would tell it the name of this machine's
     * user when no other is given.
     */
    private fun askSocks(
        socket: Socket,
        proxy: BrowserProxy,
        host: String,
        port: Int,
    ) {
        fun counted(text: String) = text.toByteArray().let { byteArrayOf(it.size.toByte()) + it }
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        socket.soTimeout = ANSWER_MS
        val user = proxy.username
        output.write(if (user == null) byteArrayOf(SOCKS5, 1, 0) else byteArrayOf(SOCKS5, 2, 0, BY_PASSWORD))
        val asks = input.exactly(2)[1]
        if (asks == BY_PASSWORD && user != null) {
            output.write(byteArrayOf(1) + counted(user) + counted(proxy.password?.reveal().orEmpty()))
            if (input.exactly(2)[1] != TAKEN) throw IOException("the proxy does not take the password")
        } else if (asks != TAKEN) {
            throw IOException("the proxy wants to be asked in another way")
        }
        output.write(byteArrayOf(SOCKS5, 1, 0, BY_NAME) + counted(host) + byteArrayOf((port shr Byte.SIZE_BITS).toByte(), port.toByte()))
        val said = input.exactly(NUMBER)
        if (said[1] != TAKEN) throw IOException("the proxy answered ${said[1]}")
        // Where it connected from, which nobody asked.
        val from =
            when (said[3]) {
                BY_NAME -> input.number()
                BY_LONG_NUMBER -> LONG_NUMBER
                else -> NUMBER
            }
        input.exactly(from + 2)
        socket.soTimeout = 0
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

    private fun open(address: InetSocketAddress): Socket {
        val socket = Socket()
        return orClosed(socket) {
            socket.tcpNoDelay = true
            socket.connect(address, CONNECT_MS)
            socket
        }
    }

    private fun orClosed(
        socket: Socket,
        block: () -> Socket,
    ): Socket =
        try {
            block()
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
        const val SOCKS5: Byte = 5
        const val TAKEN: Byte = 0
        const val BY_PASSWORD: Byte = 2
        const val BY_NAME: Byte = 3
        const val BY_LONG_NUMBER: Byte = 4
        const val NUMBER = 4
        const val LONG_NUMBER = 16
        const val CONNECT_MS = 15_000
        const val ANSWER_MS = 20_000
        const val LONGEST_HEAD = 16_384
        val SAID_YES = Regex("^HTTP/1\\.[01] 2\\d\\d")
    }
}
