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

import az.petek.ownership.infrastructure.readWithin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.future.await
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/** What one GET observed: an HTTP answer or the exact reason there was none. */
sealed interface HttpCheck {
    data class Answered(
        val status: Int,
        /** `Location` of a redirect, as sent. */
        val location: String?,
        /** Response headers, lower-case names, first value each (for recognising a CDN's error page). */
        val headers: Map<String, String> = emptyMap(),
        /** The start of the body ([HttpProbe.BODY_BYTES] unless asked otherwise) as text. */
        val bodyStart: String = "",
        /** False when the body was still coming when its time was up; [bodyStart] is empty then. */
        val bodyComplete: Boolean = true,
    ) : HttpCheck {
        val isRedirect: Boolean get() = status / 100 == 3

        override fun toString(): String = "HTTP $status" + (location?.let { " → $it" } ?: "")
    }

    /** No answer: [error] is the exception chain verbatim (firewall, DNS, TLS, timeout), as the user must see it. */
    data class Unreachable(
        val error: String,
    ) : HttpCheck {
        override fun toString(): String = error
    }
}

/**
 * Anonymous GET requests for `doctor` and `probe`, with the JDK's own client: HTTP/1.1, no redirects followed (a
 * redirect to `/login` is a finding worth showing) and bounded time. Headers passed in are sent as given and never
 * appear in results, so a token can be checked without being printed.
 */
class HttpProbe(
    private val timeout: Duration = 10.seconds,
    private val bodyBytes: Int = BODY_BYTES,
) : AutoCloseable {
    private val client: HttpClient =
        HttpClient
            .newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(minOf(timeout, 5.seconds).toJavaDuration())
            .build()

    suspend fun get(
        url: URI,
        headers: Map<String, String> = emptyMap(),
    ): HttpCheck {
        val request =
            try {
                HttpRequest
                    .newBuilder(url)
                    .timeout(timeout.toJavaDuration())
                    .GET()
                    .apply { headers.forEach { (name, value) -> header(name, value) } }
                    .build()
            } catch (e: IllegalArgumentException) {
                return HttpCheck.Unreachable(describe(e))
            }
        return try {
            val response = client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream()).await()
            val body =
                try {
                    response.body().readWithin(bodyBytes, timeout)
                } catch (_: HttpTimeoutException) {
                    null
                }
            HttpCheck.Answered(
                status = response.statusCode(),
                location = response.headers().firstValue("Location").orElse(null),
                headers =
                    response.headers().map().entries.associate { (name, values) ->
                        name.lowercase() to values.firstOrNull().orEmpty()
                    },
                bodyStart = body?.decodeToString().orEmpty(),
                bodyComplete = body != null,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            HttpCheck.Unreachable(describe(e))
        }
    }

    override fun close() = client.close()

    companion object {
        /**
         * `SSLHandshakeException: PKIX path building failed (caused by …)`: every distinct message of the chain, since
         * the outer exception of the JDK client often has none and the useful reason sits in a cause.
         */
        fun describe(error: Throwable): String {
            val chain = generateSequence(error) { it.cause }.take(MAX_CHAIN).toList()
            val parts =
                chain
                    .map { cause -> cause::class.java.simpleName + (cause.message?.let { ": $it" } ?: "") }
                    .distinct()
            return parts.first() + parts.drop(1).joinToString("") { " (caused by $it)" }
        }

        private const val MAX_CHAIN = 5

        /** How much of a body is kept: enough for a CDN's error page title and code. */
        const val BODY_BYTES = 8192
    }
}
