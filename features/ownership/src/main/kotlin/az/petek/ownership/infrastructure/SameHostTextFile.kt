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

package az.petek.ownership.infrastructure

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/**
 * Reads a small text file with one anonymous GET (the JDK client, HTTP/1.1, bounded time). Redirects are followed only
 * while they stay on the same host (`http` → `https`, a trailing slash), so what is read was said by that host. A file
 * over [maxBytes] is refused. TLS certificates are verified like a browser would.
 */
internal class SameHostTextFile(
    private val maxBytes: Int,
    private val timeout: Duration = DEFAULT_TIMEOUT,
) : AutoCloseable {
    sealed interface Read {
        /** The text of a `200` answer, from [url] (after redirects). */
        data class Text(
            val url: URI,
            val text: String,
        ) : Read {
            fun hasLine(line: String): Boolean = text.lineSequence().any { it.trim() == line }
        }

        /** [why] names the address and what was there instead. */
        data class Failed(
            val why: String,
        ) : Read
    }

    private val client: HttpClient =
        HttpClient
            .newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(minOf(timeout, CONNECT_TIMEOUT).toJavaDuration())
            .build()

    suspend fun read(from: URI): Read {
        var url = from
        repeat(MAX_REDIRECTS + 1) {
            val answer =
                try {
                    get(url)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return failed(url, describe(e))
                }
            answer.body.use { body ->
                when {
                    answer.status in REDIRECTS -> {
                        val next =
                            answer.location?.let { resolve(url, it) }
                                ?: return failed(url, "HTTP ${answer.status} without a usable Location")
                        if (!next.host.equals(from.host, ignoreCase = true)) {
                            return failed(url, "HTTP ${answer.status} to another host (${next.host}), which cannot prove this one")
                        }
                        url = next
                    }

                    answer.status != OK -> {
                        return failed(url, "HTTP ${answer.status}")
                    }

                    else -> {
                        val bytes =
                            try {
                                withContext(Dispatchers.IO) { body.readNBytes(maxBytes + 1) }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                return failed(url, describe(e))
                            }
                        if (bytes.size > maxBytes) return failed(url, "the file is larger than $maxBytes bytes")
                        return Read.Text(url, bytes.toString(Charsets.UTF_8))
                    }
                }
            }
        }
        return failed(from, "more than $MAX_REDIRECTS redirects")
    }

    override fun close() {
        client.close()
    }

    private suspend fun get(url: URI): Answer {
        val request =
            HttpRequest
                .newBuilder(url)
                .GET()
                .timeout(timeout.toJavaDuration())
                .header("Accept", "text/plain")
                .build()
        val response = client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream()).await()
        return Answer(response.statusCode(), response.headers().firstValue("Location").orElse(null), response.body())
    }

    private class Answer(
        val status: Int,
        val location: String?,
        val body: InputStream,
    )

    companion object {
        val DEFAULT_TIMEOUT = 10.seconds
        private val CONNECT_TIMEOUT = 5.seconds
        private const val MAX_REDIRECTS = 3
        private const val OK = 200
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)

        private fun failed(
            url: URI,
            what: String,
        ) = Read.Failed("$url: $what")

        private fun resolve(
            base: URI,
            location: String,
        ): URI? =
            try {
                base.resolve(location.trim()).takeIf { it.scheme?.lowercase() in setOf("http", "https") && it.host != null }
            } catch (_: IllegalArgumentException) {
                null
            }

        /** The exception chain as the user must see it (DNS, firewall, TLS, timeout). */
        private fun describe(error: Throwable): String =
            generateSequence(error) { it.cause }
                .take(3)
                .joinToString(": ") { it.message?.takeIf(String::isNotBlank) ?: it::class.simpleName ?: "error" }
    }
}
