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

import java.net.URI
import java.net.URISyntaxException

/**
 * Which requests of a page went to the site under test: those to [target]'s origin and, when the site's API is on its
 * own host, those to [api]'s. Origins are compared as the browser does: scheme and host whatever their case, the
 * default port made explicit. Paths keep no query string and no fragment, which may carry tokens.
 */
internal class SiteOrigins(
    target: URI,
    api: URI? = null,
) {
    private val targetOrigin: String? = originOf(target)
    private val apiOrigin: String? = api?.let(::originOf)

    /** As the campaign wrote it, so a request reads like the `{api}` paths of its checks. */
    private val apiName: String? = api?.toString()

    /** A request on the site: [origin] is the API's (`https://api.example.com`), or null on the target itself. */
    data class Place(
        val origin: String?,
        val path: String,
    ) {
        /** `/tickets` on the target, `https://api.example.com/tickets` on the API. */
        val address: String get() = origin.orEmpty() + path
    }

    /** Where on the site [url] is; null for another origin and for what is no web address. */
    fun place(url: String): Place? {
        val address = parse(url) ?: return null
        return when (originOf(address) ?: return null) {
            targetOrigin -> Place(null, pathOf(address))
            apiOrigin -> Place(apiName, pathOf(address))
            else -> null
        }
    }

    companion object {
        private val DEFAULT_PORTS = mapOf("http" to 80, "https" to 443)

        /** Scheme, host and path of [url] (`https://api.example.com/login`); null when it is no web address. */
        fun addressOf(url: String): String? = parse(url)?.let { address -> nameOf(address)?.plus(pathOf(address)) }

        /** The origin of [url] as people write it, without a default port; null when it is no web address. */
        fun nameOf(url: String): String? = parse(url)?.let(::nameOf)

        private fun nameOf(address: URI): String? {
            val scheme = address.scheme?.lowercase() ?: return null
            val host = address.host?.lowercase() ?: return null
            val port = address.port.takeUnless { it == -1 || it == DEFAULT_PORTS[scheme] }
            return "$scheme://$host" + port?.let { ":$it" }.orEmpty()
        }

        private fun originOf(address: URI): String? {
            val scheme = address.scheme?.lowercase() ?: return null
            val host = address.host?.lowercase() ?: return null
            val port = if (address.port >= 0) address.port else DEFAULT_PORTS[scheme] ?: return null
            return "$scheme://$host:$port"
        }

        private fun pathOf(address: URI): String = address.rawPath.orEmpty().ifEmpty { "/" }

        private fun parse(url: String): URI? =
            try {
                URI(url)
            } catch (_: URISyntaxException) {
                null
            }
    }
}
