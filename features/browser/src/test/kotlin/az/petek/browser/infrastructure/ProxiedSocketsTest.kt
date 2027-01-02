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
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Path
import java.security.KeyStore
import java.util.concurrent.CompletableFuture
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlin.time.Duration.Companion.milliseconds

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
            OnlyWayOut(connect = ProxiedSockets(null, environment = { _, _ -> null })::connect).use { way ->
                val at = BrowserProxy(way.address)
                ProxiedSockets(at).connect("127.0.0.1", site.port).use { open ->
                    open.getInputStream().readNBytes(5).decodeToString() shouldBe "hello"
                    way.shut()
                    // Ended: nothing comes and nothing is waited for.
                    runCatching { open.getInputStream().read() }.getOrDefault(-1) shouldBe -1
                }
                shouldThrow<IOException> { ProxiedSockets(at).connect("127.0.0.1", site.port) }
                way.isClosed shouldBe false
            }
        }
    }

    @Test
    fun `a name nothing can be made of is no way out, and the next one is served`() {
        val names = mutableListOf<String>()
        OnlyWayOut { host, _ ->
            names += host
            error("no address for $host")
        }.use { way ->
            repeat(2) {
                shouldThrow<IOException> { ProxiedSockets(BrowserProxy(way.address)).connect("my_files.example", 443) }
            }
            names shouldBe listOf("my_files.example", "my_files.example")
        }
        EnvironmentProxy.forHost(true, "my_files.example", mapOf("HTTPS_PROXY" to "http://proxy.test:3128"))?.proxy?.server shouldBe
            "http://proxy.test:3128"
    }

    @Test
    fun `who is no SOCKS5 client is not served`() {
        OnlyWayOut { _, _ -> error("nobody goes anywhere") }.use { way ->
            Socket(InetAddress.getLoopbackAddress(), way.address.substringAfterLast(':').toInt()).use { other ->
                other.getOutputStream().write(byteArrayOf(4, 1, 0, 80, 127, 0, 0, 1, 0))
                runCatching { other.getInputStream().read() }.getOrDefault(-1) shouldBe -1
            }
        }
    }

    @Test
    fun `who says nothing is not waited for`() {
        OnlyWayOut(greeting = 200.milliseconds) { _, _ -> error("nobody goes anywhere") }.use { way ->
            Socket(InetAddress.getLoopbackAddress(), way.address.substringAfterLast(':').toInt()).use { other ->
                other.soTimeout = 5_000
                other.getInputStream().read() shouldBe -1
            }
        }
    }

    /** A SOCKS5 proxy that wants a password; what it was told, byte by byte. */
    private fun socksThatAsks(ask: Byte): Pair<ServerSocket, CompletableFuture<List<Byte>>> {
        val door = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        val told = CompletableFuture<List<Byte>>()
        Thread.ofVirtual().start {
            door.accept().use { socket ->
                val input = socket.getInputStream()
                val offered = input.exactly(2).let { input.exactly(it[1].toInt()) }.toList()
                socket.getOutputStream().write(byteArrayOf(5, ask))
                if (ask !in offered) {
                    told.complete(offered + input.readAllBytes().toList())
                    return@use
                }
                input.exactly(1)
                val said = input.exactly(input.number()) + input.exactly(input.number())
                socket.getOutputStream().write(byteArrayOf(1, 0))
                input.exactly(4)
                input.exactly(input.number() + 2)
                socket.getOutputStream().write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0) + "hello".toByteArray())
                told.complete(said.toList())
            }
        }
        return door to told
    }

    @Test
    fun `a SOCKS proxy hears the tester's own words, and without any nothing about this machine`() {
        socksThatAsks(2).let { (door, told) ->
            val own = BrowserProxy("socks5://127.0.0.1:${door.localPort}", "tester", Secret("word"))
            ProxiedSockets(own).connect("site.test", 443).use { it.getInputStream().readNBytes(5).decodeToString() shouldBe "hello" }
            told.get().toByteArray().decodeToString() shouldBe "testerword"
            door.close()
        }
        socksThatAsks(2).let { (door, told) ->
            shouldThrow<IOException> { ProxiedSockets(BrowserProxy("socks5://127.0.0.1:${door.localPort}")).connect("site.test", 443) }
            told.get() shouldBe listOf<Byte>(0)
            door.close()
        }
    }

    @Test
    fun `a proxy with papers for another name hears no password`(
        @TempDir folder: Path,
    ) {
        val store = folder.resolve("papers.p12")
        val made =
            ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                *"-genkeypair -alias it -keyalg EC -dname CN=other.test -ext san=dns:other.test -storetype PKCS12 -storepass papers1"
                    .split(
                        ' ',
                    ).toTypedArray(),
                "-keystore",
                store.toString(),
            ).redirectErrorStream(true).start()
        made.waitFor() shouldBe 0
        val keys = KeyStore.getInstance(store.toFile(), "papers1".toCharArray())
        val papers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, "papers1".toCharArray()) }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(keys) }
        val context = SSLContext.getInstance("TLS").apply { init(papers.keyManagers, trust.trustManagers, null) }
        context.serverSocketFactory.createServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { door ->
            val heard = CompletableFuture<Int>()
            Thread.ofVirtual().start { door.accept().use { heard.complete(runCatching { it.getInputStream().read() }.getOrDefault(-1)) } }
            val own = BrowserProxy("https://localhost:${door.localPort}", "tester", Secret("word"))
            shouldThrow<IOException> { ProxiedSockets(own, tls = { context.socketFactory }).connect("site.test", 443) }
            heard.get() shouldBe -1
        }
    }
}
