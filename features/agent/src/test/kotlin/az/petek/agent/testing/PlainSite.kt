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

package az.petek.agent.testing

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** What [PlainSite] answers. */
class PlainAnswer(
    val body: String,
    val status: Int = 200,
    val type: String = "text/html",
)

/** A site written by its server, which remembers all it was asked for: [answer] gets the path and what stands behind the `?`. */
class PlainSite(
    private val answer: (path: String, query: Map<String, String>) -> PlainAnswer?,
) : AutoCloseable {
    /** `GET /jobs?q=anna`, in order. */
    val asked = CopyOnWriteArrayList<String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val workers = Executors.newFixedThreadPool(4)
    val baseUrl: URI get() = URI("http://127.0.0.1:${server.address.port}")

    init {
        server.createContext("/") { exchange ->
            asked += "${exchange.requestMethod} ${exchange.requestURI}"
            val query =
                exchange.requestURI.query
                    .orEmpty()
                    .replace('+', ' ')
                    .split('&')
                    .associate { it.substringBefore('=') to it.substringAfter('=', "") }
            val said = answer(exchange.requestURI.path, query) ?: PlainAnswer("", 404)
            val bytes = said.body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "${said.type}; charset=utf-8")
            exchange.sendResponseHeaders(said.status, bytes.size.toLong().takeIf { it > 0 } ?: -1)
            exchange.responseBody.use { it.write(bytes) }
        }
        server.executor = workers
        server.start()
    }

    override fun close() {
        server.stop(0)
        workers.shutdownNow()
    }
}
