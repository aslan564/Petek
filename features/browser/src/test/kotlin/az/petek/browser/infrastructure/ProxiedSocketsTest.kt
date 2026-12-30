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
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture

/** The way a copy of a browser takes to a site: past a proxy as the tester's own browser goes, and shut at once. */
class ProxiedSocketsTest {
    /** One connection that says [answer] to the head of a request, or at once without one; what the head was. */
    private class Listening(
        answer: String,
        readsHead: Boolean = true,
    ) : AutoCloseable {
        private val door = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        val port get() = door.localPort
        val asked = CompletableFuture<String>()

        init {
            Thread.ofVirtual().start {
                door.accept().use { socket ->
                    val head = StringBuilder()
                    while (readsHead && !head.endsWith("\r\n\r\n")) head.append(socket.getInputStream().read().toChar())
                    asked.complete(head.toString())
                    socket.getOutputStream().write(answer.toByteArray())
                    socket.getInputStream().readAllBytes()
                }
            }
        }

        override fun close() = door.close()
    }

    @Test
    fun `a site behind a proxy is asked for by its name with the tester's own words, and what follows is the site's`() {
        Listening("HTTP/1.1 200 OK\r\nVia: x\r\n\r\nhello").use { proxy ->
            val own = BrowserProxy("http://127.0.0.1:${proxy.port}", "tester", Secret("a:b"))
            ProxiedSockets(own).connect("site.test", 443).use { it.getInputStream().readNBytes(5).decodeToString() shouldBe "hello" }
            proxy.asked.get() shouldStartWith "CONNECT site.test:443 HTTP/1.1\r\n"
            proxy.asked.get() shouldContain "Proxy-Authorization: Basic dGVzdGVyOmE6Yg=="
        }
        Listening("HTTP/1.1 403 Forbidden\r\n\r\n").use { proxy ->
            shouldThrow<IOException> { ProxiedSockets(BrowserProxy("http://127.0.0.1:${proxy.port}")).connect("site.test", 443) }
        }
    }

    @Test
    fun `a shut way out ends what is under way and lets nothing more through`() {
        Listening("hello", readsHead = false).use { site ->
            OnlyWayOut(ProxiedSockets(null) { _, _ -> null }::connect).use { way ->
                val at = BrowserProxy(way.address)
                ProxiedSockets(at).connect("127.0.0.1", site.port).use { open ->
                    open.getInputStream().readNBytes(5).decodeToString() shouldBe "hello"
                    way.shut()
                    // Ended: nothing comes and nothing is waited for.
                    runCatching { open.getInputStream().read() }.getOrDefault(-1) shouldBe -1
                }
                shouldThrow<IOException> { ProxiedSockets(at).connect("127.0.0.1", site.port) }
                way.turnedAway() shouldBe 1
            }
        }
    }
}
