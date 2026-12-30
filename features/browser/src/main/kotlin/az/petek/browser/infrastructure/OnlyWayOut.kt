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

import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The only way out of one browser context: a SOCKS5 proxy of its own on this machine, whose door can be [shut]. A route sees
 * what a page asks for, but not what goes through a WebSocket of a worker, a SharedWorker, a page loaded ahead or a message sent
 * after the page is gone; all of it has to pass here, so a shut door is a promise. It passes bytes on and reads none.
 */
internal class OnlyWayOut(
    /** Connects to a host and port for the browser. */
    private val connect: (String, Int) -> Socket,
) : AutoCloseable {
    private val door = ServerSocket(0, WAITING, InetAddress.getLoopbackAddress())
    private val passing = ConcurrentHashMap.newKeySet<Socket>()
    private val turnedAway = AtomicInteger()

    @Volatile
    private var isShut = false

    val address: String get() = "socks5://127.0.0.1:${door.localPort}"

    init {
        Thread.ofVirtual().name("way-out").start {
            while (!door.isClosed) {
                val browser = runCatching { door.accept() }.getOrNull() ?: continue
                Thread.ofVirtual().name("way-out-one").start { serve(browser) }
            }
        }
    }

    /** Ends what is under way, and lets nothing pass from now on. */
    fun shut() {
        isShut = true
        passing.forEach(::end)
    }

    /** How many times something wanted to get out since this was last asked, the door being shut. */
    fun turnedAway(): Int = turnedAway.getAndSet(0)

    override fun close() {
        shut()
        runCatching { door.close() }
    }

    private fun serve(browser: Socket) {
        browser.use {
            try {
                passing += browser
                val (host, port) = wanted(browser)
                if (isShut) {
                    turnedAway.incrementAndGet()
                    return browser.getOutputStream().write(reply(NOT_ALLOWED))
                }
                val site =
                    try {
                        connect(host, port)
                    } catch (_: IOException) {
                        return browser.getOutputStream().write(reply(UNREACHABLE))
                    }
                site.use {
                    passing += site
                    // Shut while it was connecting: this one was not there yet to be ended.
                    if (isShut) return
                    browser.getOutputStream().write(reply(FINE))
                    val back = Thread.ofVirtual().start { carry(site, browser) }
                    carry(browser, site)
                    back.join()
                    passing -= site
                }
            } catch (_: IOException) {
                // The browser went away.
            } finally {
                passing -= browser
            }
        }
    }

    private fun carry(
        from: Socket,
        to: Socket,
    ) {
        try {
            from.getInputStream().transferTo(to.getOutputStream())
            to.shutdownOutput()
        } catch (_: IOException) {
            end(from)
            end(to)
        }
    }

    private fun end(socket: Socket) {
        runCatching { socket.close() }
    }

    /** The place the browser asks for (RFC 1928), by name: the name is looked up on this side. */
    private fun wanted(browser: Socket): Pair<String, Int> {
        val input = browser.getInputStream()
        input.exactly(1)
        input.exactly(
            input
                .exactly(1)
                .first()
                .toUByte()
                .toInt(),
        )
        browser.getOutputStream().write(byteArrayOf(VERSION, 0))
        val kind = input.exactly(HEAD).last()
        val host =
            when (kind) {
                NAME -> {
                    input
                        .exactly(
                            input
                                .exactly(1)
                                .first()
                                .toUByte()
                                .toInt(),
                        ).decodeToString()
                }

                IPV4 -> {
                    InetAddress.getByAddress(input.exactly(IPV4_BYTES)).hostAddress
                }

                IPV6 -> {
                    InetAddress.getByAddress(input.exactly(IPV6_BYTES)).hostAddress
                }

                else -> {
                    throw IOException("an address of an unknown kind")
                }
            }
        val (high, low) = input.exactly(2).map { it.toUByte().toInt() }
        return host to (high * BYTE + low)
    }

    private fun InputStream.exactly(count: Int): ByteArray = readNBytes(count).also { if (it.size < count) throw IOException("cut short") }

    private companion object {
        const val WAITING = 200
        const val VERSION: Byte = 5
        const val FINE: Byte = 0
        const val NOT_ALLOWED: Byte = 2
        const val UNREACHABLE: Byte = 4
        const val IPV4: Byte = 1
        const val NAME: Byte = 3
        const val IPV6: Byte = 4
        const val HEAD = 4
        const val IPV4_BYTES = 4
        const val IPV6_BYTES = 16
        const val BYTE = 256

        fun reply(code: Byte) = byteArrayOf(VERSION, code, 0, IPV4, 0, 0, 0, 0, 0, 0)
    }
}
