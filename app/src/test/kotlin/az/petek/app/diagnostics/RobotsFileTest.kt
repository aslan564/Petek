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

package az.petek.app.diagnostics

import az.petek.core.error.PetekException
import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.net.URI

class RobotsFileTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also { it.start() }
    private val site = URI("http://127.0.0.1:${server.address.port}/shop/")
    private val http = HttpProbe()
    private val robots = RobotsFile({ http.get(it) }, { true })

    @AfterEach
    fun stop() {
        http.close()
        server.stop(0)
    }

    private fun answer(
        status: Int,
        body: String,
    ) {
        server.createContext("/robots.txt") { exchange ->
            exchange.use {
                it.sendResponseHeaders(status, body.length.toLong())
                it.responseBody.write(body.toByteArray())
            }
        }
    }

    @Test
    fun `what the file closes is closed`() =
        runTest {
            answer(200, "User-agent: *\nAllow: /\nDisallow: /checkout\n")

            val rules = robots.rules(site)

            rules.allows("/checkout/pay") shouldBe false
            rules.allows("/products") shouldBe true
        }

    @Test
    fun `a site without the file closes nothing`() =
        runTest {
            answer(404, "Disallow: /")

            robots.rules(site).allows("/anything") shouldBe true
        }

    @Test
    fun `a file that cannot be read now stops the run instead of guessing`() =
        runTest {
            answer(503, "later")

            shouldThrow<PetekException> { robots.rules(site) }.message.orEmpty() shouldContain "HTTP 503"
            server.stop(0)
            shouldThrow<PetekException> { robots.rules(site) }.message.orEmpty() shouldContain "cannot be read"
        }

    private fun redirect(
        from: String,
        to: String?,
    ) {
        server.createContext(from) { exchange ->
            exchange.use {
                if (to != null) it.responseHeaders.add("Location", to)
                it.sendResponseHeaders(301, -1)
            }
        }
    }

    @Test
    fun `a file that moved is read where it went`() =
        runTest {
            redirect("/robots.txt", "/moved.txt")
            redirect("/moved.txt", "http://127.0.0.1:${server.address.port}/r.txt")
            val rules = "User-agent: *\nDisallow: /checkout\n"
            server.createContext("/r.txt") { exchange ->
                exchange.use {
                    it.sendResponseHeaders(200, rules.length.toLong())
                    it.responseBody.write(rules.toByteArray())
                }
            }

            robots.rules(site).allows("/checkout") shouldBe false
        }

    @Test
    fun `a file that is moved in circles or to nowhere stops the run instead of closing nothing`() =
        runTest {
            redirect("/robots.txt", "/robots.txt")
            shouldThrow<PetekException> { robots.rules(site) }.message.orEmpty() shouldContain "redirects"

            server.removeContext("/robots.txt")
            redirect("/robots.txt", null)
            shouldThrow<PetekException> { robots.rules(site) }.message.orEmpty() shouldContain "HTTP 301"
        }

    /** The rules of `https://shop.example` when its file moved [to] there; hosts ending in `.internal` are local. */
    private suspend fun movedTo(to: String): String {
        val answers = mapOf(URI("https://shop.example/robots.txt") to HttpCheck.Answered(301, to))
        val asked = mutableListOf<URI>()
        val file =
            RobotsFile(
                {
                    asked += it
                    answers[it] ?: HttpCheck.Answered(200, null)
                },
                { it.endsWith(".internal") },
            )
        val refusal = runCatching { file.rules(URI("https://shop.example/")) }.exceptionOrNull()
        return "${asked.size} asked: ${refusal?.message.orEmpty()}"
    }

    @Test
    fun `a public site cannot send Petek into the local network or off an encrypted connection`() =
        runTest {
            movedTo("https://db.internal/") shouldContain "1 asked: https://shop.example/robots.txt sends to a local address"
            movedTo("http://shop.example/r.txt") shouldContain
                "1 asked: https://shop.example/robots.txt answers HTTP 301 without a usable address (http:"
            movedTo("https://www.shop.example/robots.txt") shouldBe "2 asked: "
        }

    @Test
    fun `a file that did not arrive whole stops the run`() =
        runTest {
            val half = RobotsFile({ HttpCheck.Answered(200, null, bodyComplete = false) }, { true })

            shouldThrow<PetekException> { half.rules(site) }.message.orEmpty() shouldContain "did not arrive whole"
        }
}
