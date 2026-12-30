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

import com.microsoft.playwright.BrowserContext
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.options.Cookie
import java.util.function.Consumer

/**
 * What a site keeps in the browser (localStorage, sessionStorage and the cookies a script can read) at one moment, to be
 * put back after a button was pressed only for a look: a guide opened or a language chosen that way would otherwise stay
 * for every page after it. Cookies only the server reads are left alone, they carry the sign-in and may have been renewed.
 * Session thread only.
 */
internal class KeptState private constructor(
    private val origin: String,
    private val storage: Map<String, List<List<String>>>,
    private val cookies: List<Cookie>,
) {
    /**
     * Puts everything back through an empty page of the origin that the session answers itself: the site never sees the
     * request and none of its scripts runs in between. The page stays on that empty page.
     */
    fun putBack(page: Page) {
        val blank = "$origin/"
        val answer =
            Consumer<Route> { route ->
                route.fulfill(
                    Route
                        .FulfillOptions()
                        .setStatus(HTTP_OK)
                        .setContentType("text/html")
                        .setBody(SessionStorageState.BLANK_PAGE),
                )
            }
        page.route(blank, answer)
        try {
            page.navigate(blank)
            page.evaluate(WRITE, storage)
        } finally {
            page.unroute(blank, answer)
        }
        putCookiesBack(page.context())
    }

    private fun putCookiesBack(context: BrowserContext) {
        val now = readable(context)
        now.filter { cookie -> cookies.none { it.sameAs(cookie) } }.forEach {
            val one = BrowserContext.ClearCookiesOptions().setName(it.name)
            it.domain?.let(one::setDomain)
            it.path?.let(one::setPath)
            context.clearCookies(one)
        }
        val gone = cookies.filter { cookie -> now.none { it.sameAs(cookie) } }
        if (gone.isNotEmpty()) context.addCookies(gone)
    }

    companion object {
        private const val HTTP_OK = 200
        private const val READ =
            "() => { try { if (!/^https?:$/.test(location.protocol)) return null; " +
                "const all = (kept) => Object.keys(kept).map((name) => [name, kept.getItem(name)]); " +
                "return { origin: location.origin, local: all(localStorage), session: all(sessionStorage) }; } catch (e) { return null; } }"
        private const val WRITE =
            "({ local, session }) => { for (const [kept, entries] of [[localStorage, local], [sessionStorage, session]]) { " +
                "kept.clear(); for (const [name, value] of entries) kept.setItem(name, value); } }"

        /** The state of the site [page] shows now, or null when the page has none to read. */
        fun of(page: Page): KeptState? {
            val read = page.evaluate(READ) as? Map<*, *> ?: return null
            val origin = read["origin"] as? String ?: return null
            return KeptState(
                origin,
                mapOf("local" to entries(read["local"]), "session" to entries(read["session"])),
                readable(page.context()),
            )
        }

        private fun entries(read: Any?): List<List<String>> =
            (read as? List<*>).orEmpty().map { entry -> (entry as List<*>).map { it.toString() } }

        private fun readable(context: BrowserContext): List<Cookie> = context.cookies().filter { it.httpOnly != true }

        private fun Cookie.sameAs(other: Cookie): Boolean =
            name == other.name && domain == other.domain && path == other.path && value == other.value
    }
}
