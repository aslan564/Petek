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

package az.petek.dashboard.infrastructure

import io.ktor.http.ContentType
import io.ktor.http.Cookie
import io.ktor.http.CookieEncoding
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.withCharset
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.response.respondText

/**
 * The gate in front of every request of a loopback page (the panel, the setup page), on top of the loopback bind:
 * - the `Host` header must name a loopback host and a browser `Origin` a loopback origin ([RequestGuard]);
 * - every request, reads included, must prove it was given the per-process secret: the page's own link
 *   (`/?token=…`, printed in the console and opened in the owner's browser, like a notebook server's) answers with an
 *   `HttpOnly`, `SameSite=Strict` cookie and a redirect to `/`, so the secret leaves the address bar; after that the
 *   browser sends the cookie. A program sends the secret in [RequestGuard.TOKEN_HEADER] instead. Without either, another
 *   account on the same machine cannot read the page (and the token in it), the board, the reports or the files;
 * - every request other than GET or HEAD carries the secret in [RequestGuard.TOKEN_HEADER] as well, which only the
 *   page's own script can read (no CORS), so no other site can act through the owner's browser.
 *
 * The cookie is named after the port ([RequestGuard.cookieName]): browsers share cookies across the ports of a host,
 * and two panels (or a panel and its setup page) must not sign each other out.
 *
 * @param owner how a refusal names the page whose key is missing, in Azerbaijani ("panelin", "səhifənin").
 */
internal class PanelAccess(
    private val guard: RequestGuard,
    private val owner: String,
) {
    /** Answers [call] itself and returns false when the request may not reach the routes; true lets it through. */
    suspend fun admit(call: ApplicationCall): Boolean {
        call.response.header("X-Content-Type-Options", "nosniff")
        call.response.header("X-Frame-Options", "DENY")
        call.response.header("Referrer-Policy", "no-referrer")
        val headers = call.request.headers
        if (!guard.hostAllowed(headers[HttpHeaders.Host])) return call.refuse("Yalnız lokal ünvandan açıla bilər.")
        if (!guard.originAllowed(headers[HttpHeaders.Origin])) return call.refuse("Başqa saytdan gələn sorğu qəbul edilmir.")
        val safe = call.request.httpMethod in SAFE_METHODS
        val cookie = RequestGuard.cookieName(call.request.local.localPort)
        val offered = call.request.queryParameters[RequestGuard.TOKEN_PARAMETER]
        if (safe && offered != null && call.request.path() == "/") {
            if (!guard.tokenValid(offered)) return call.refuse(OPEN_WITH_LINK, page = true)
            call.response.cookies.append(
                Cookie(
                    name = cookie,
                    value = guard.token,
                    encoding = CookieEncoding.RAW,
                    path = "/",
                    httpOnly = true,
                    extensions = mapOf("SameSite" to "Strict"),
                ),
            )
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.response.header(HttpHeaders.Location, "/")
            call.respondText("", status = HttpStatusCode.SeeOther)
            return false
        }
        val signedIn =
            guard.tokenValid(headers[RequestGuard.TOKEN_HEADER]) || guard.tokenValid(call.request.cookies[cookie, CookieEncoding.RAW])
        if (!signedIn) return call.refuse(OPEN_WITH_LINK, page = call.request.path() == "/")
        if (!safe && !guard.tokenValid(headers[RequestGuard.TOKEN_HEADER])) return call.refuse("Sorğu $owner öz açarı olmadan göndərilib.")
        return true
    }

    private suspend fun ApplicationCall.refuse(
        message: String,
        page: Boolean = false,
    ): Boolean {
        if (page) {
            respondText(
                "<!doctype html><meta charset=\"utf-8\"><title>Pətək</title><p>$message</p>",
                ContentType.Text.Html.withCharset(Charsets.UTF_8),
                HttpStatusCode.Forbidden,
            )
        } else {
            respondText(PanelJson.error(message), ContentType.Application.Json, HttpStatusCode.Forbidden)
        }
        return false
    }

    private companion object {
        val SAFE_METHODS = setOf(HttpMethod.Get, HttpMethod.Head)
        const val OPEN_WITH_LINK =
            "Bu səhifə yalnız Pətəkin terminalda çap etdiyi linklə açılır (sonunda ?token=… olan link). " +
                "O linki açın və ya Pətəki yenidən başladın."
    }
}
