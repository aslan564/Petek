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

package az.petek.dashboard.testing

import az.petek.dashboard.application.LiveDashboard
import az.petek.dashboard.application.UnavailablePanelBackend
import az.petek.dashboard.domain.PanelBackend
import az.petek.dashboard.infrastructure.DashboardServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.runBlocking
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Socket
import java.net.URI
import java.nio.file.Path

/**
 * A started [DashboardServer] on a free loopback port with a Ktor client, for endpoint tests. Close it after the test.
 * [raw] sends a request byte for byte (no client-side path normalisation), for traversal and Host-header checks.
 */
class ServerHarness(
    val dashboard: LiveDashboard,
    root: Path,
    backend: PanelBackend = UnavailablePanelBackend(),
    reportDirectory: (() -> Path?)? = null,
) : AutoCloseable {
    val artifacts = TempDirArtifactStore(root)
    val server =
        if (reportDirectory == null) {
            DashboardServer(dashboard, artifacts, port = 0, backend = backend)
        } else {
            DashboardServer(dashboard, artifacts, reportDirectory, port = 0, backend = backend)
        }
    val uri: URI = server.start()
    val base: String = uri.toString().removeSuffix("/")

    /** The per-process secret, as the page's own link ([DashboardServer.openUri]) carries it. */
    val secret: String = server.openUri.query.substringAfter("token=")

    /** A client signed in like the owner's browser: it opened the page's own link and keeps the cookie it got. */
    val client = client(signedIn = true)

    /** A client that sends no secret (and keeps no cookie), as another account on the machine would. */
    val anonymous = client(signedIn = false)

    /** The per-process token the page carries in its `<meta name="petek-token">`. */
    suspend fun token(): String {
        val html = client.get("$base/").bodyAsText()
        return checkNotNull(TOKEN.find(html)) { "the page has no token" }.groupValues[1]
    }

    suspend fun get(path: String): HttpResponse = client.get(base + path)

    suspend fun post(
        path: String,
        json: String = "{}",
        token: String? = null,
    ): HttpResponse =
        client.post(base + path) {
            contentType(ContentType.Application.Json)
            if (token != null) header("X-Petek-Token", token)
            setBody(json)
        }

    /** Status code and body of a GET sent exactly as written, with an optional Host header and, unless not [signedIn], the cookie. */
    fun raw(
        path: String,
        host: String? = "127.0.0.1:${uri.port}",
        extraHeaders: List<String> = emptyList(),
        signedIn: Boolean = true,
    ): Pair<Int, String> =
        Socket(uri.host, uri.port).use { socket ->
            val request =
                buildString {
                    append("GET $path HTTP/1.1\r\n")
                    if (host != null) append("Host: $host\r\n")
                    if (signedIn) append("Cookie: petek_${uri.port}=$secret\r\n")
                    extraHeaders.forEach { append(it).append("\r\n") }
                    append("Connection: close\r\n\r\n")
                }
            socket.getOutputStream().write(request.toByteArray(Charsets.UTF_8))
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val status = reader.readLine().split(' ')[1].toInt()
            val body = reader.readText().substringAfter("\r\n\r\n")
            status to body
        }

    override fun close() {
        client.close()
        anonymous.close()
        server.stop()
    }

    private fun client(signedIn: Boolean) =
        HttpClient(CIO) {
            install(SSE)
            install(HttpCookies)
            expectSuccess = false
            followRedirects = false
        }.also { if (signedIn) runBlocking { it.get(server.openUri.toString()) } }

    private companion object {
        val TOKEN = Regex("""<meta name="petek-token" content="([A-Za-z0-9_-]+)">""")
    }
}
