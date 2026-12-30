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

package az.petek.explorer.domain

import az.petek.core.model.PathSegments
import az.petek.core.model.WebAddresses
import java.net.URI
import java.net.URISyntaxException
import java.text.Normalizer

/** Scheme, host and port of a site: the boundary the explorer never leaves. */
data class SiteOrigin(
    val scheme: String,
    val host: String,
    val port: Int,
) {
    /** True when [uri] is an absolute http(s) address on exactly this origin (default ports normalised). */
    fun contains(uri: URI): Boolean {
        if (!uri.isAbsolute || uri.host == null) return false
        return runCatching { of(uri) }.getOrNull() == this
    }

    override fun toString(): String = "$scheme://$host" + if (port == defaultPort(scheme)) "" else ":$port"

    companion object {
        fun of(uri: URI): SiteOrigin {
            val scheme = requireNotNull(uri.scheme?.lowercase()) { "URL without scheme: $uri" }
            val host = requireNotNull(uri.host?.lowercase()) { "URL without host: $uri" }
            return SiteOrigin(scheme, host, if (uri.port == -1) defaultPort(scheme) else uri.port)
        }

        private fun defaultPort(scheme: String): Int =
            when (scheme) {
                "https" -> 443
                "http" -> 80
                else -> -1
            }
    }
}

/**
 * The key site model versions are counted under: origin plus path without a trailing slash, so
 * `https://Site.example/` and `https://site.example` are the same target while `https://site.example/app` is another.
 */
object TargetKey {
    fun of(target: URI): String {
        val path = (target.rawPath ?: "").trimEnd('/')
        return SiteOrigin.of(target).toString() + path
    }
}

/**
 * Generalises page addresses so one kind of page is one entry of the model: `/tickets/t17` and `/tickets/t18` are both
 * `/tickets/{id}`. A path segment counts as an id by the rule the testers' checks share ([PathSegments]): a number, a
 * UUID, a long hex string, a short prefixed
 * counter such as `t17`/`a3` (never an API version like `v2`), a date (`2026-09-25`, `2026-09`), a numbered slug
 * (`123-noutbuk-islemir`) or a long random token (letters and digits mixed). Without the dates and numbered slugs a
 * calendar or a list of slugged items would spend the whole page budget on copies of one page.
 * Query strings and anchors are dropped: they select data, not a different kind of page. Only a query that names what the page
 * is for (`/wiki?action=new`) makes a page of its own and stays, without the rest. A route a page keeps after the
 * `#` (`/#/contact`, `/#!/contact`) is a page of its own and stays, without its query.
 */
object UrlPatterns {
    const val ID = "{id}"
    private val ROUTE = Regex("^#!?/")
    private val DEED = Regex("(?:action|act|do|op|cmd)=[a-z_-]{2,30}", RegexOption.IGNORE_CASE)

    /** No comma, `>`, brace or blank: the arguments of a campaign's steps are cut at them. */
    private val PLAIN_ADDRESS = Regex("[A-Za-z0-9/_.~%=&?#!:@+-]{1,300}")
    private val SECRET = Regex("token|key|sig|session|sid|auth|passw|pwd|jwt|otp|code|secret|hash|mail", RegexOption.IGNORE_CASE)

    fun isIdSegment(segment: String): Boolean = PathSegments.isId(segment)

    /** The pattern of [url]'s path and route, e.g. `/tickets/{id}`, `/#/tickets/{id}`; the root is `/`. */
    fun of(url: URI): String {
        val path = ofPath(url.rawPath ?: "") + deedOf(url)
        val route = routeOf(url) ?: return path
        val slash = if (path != "/" && url.rawPath.endsWith("/")) "/" else ""
        val mark = if (route.startsWith("!")) "#!" else "#"
        return path + slash + mark + ofPath(route.removePrefix("!"))
    }

    /** `?action=new` of an address that says so in its query; empty for every other one. */
    private fun deedOf(url: URI): String =
        url.rawQuery
            ?.split('&')
            ?.firstOrNull { DEED.matches(it) }
            ?.let { "?$it" }
            .orEmpty()

    /** The pattern of the address a request to [url] goes to: the browser never sends the part after the `#`. */
    fun ofRequest(url: URI): String = ofPath(url.rawPath ?: "")

    /**
     * The route a page built in the browser keeps after the `#`, without its query: `/contact` of `/#/contact?from=menu`.
     * Null for an anchor (`#top`) and for the first page (`#/`), which is the page itself.
     */
    fun routeOf(url: URI): String? =
        url.rawFragment
            ?.substringBefore('?')
            ?.takeIf { it.startsWith("/") || it.startsWith("!/") }
            ?.takeIf { route -> route.any { it != '/' && it != '!' } }

    /** The pattern of a path or an absolute address. */
    fun of(pathOrUrl: String): String {
        val uri =
            try {
                URI(pathOrUrl.trim())
            } catch (_: URISyntaxException) {
                return ofPath(pathOrUrl.substringBefore('#').substringBefore('?'))
            }
        return of(uri)
    }

    private fun ofPath(rawPath: String): String = PathSegments.generalize(rawPath, ID)

    /** True when the pattern contains a generalised id segment. */
    fun hasId(pattern: String): Boolean = pattern.split('/').any { it == ID }

    /** The pattern up to (without) its first id segment: `/tickets/{id}/edit` -> `/tickets`; `/` when nothing is left. */
    fun beforeFirstId(pattern: String): String {
        val kept = pattern.split('/').filter { it.isNotEmpty() }.takeWhile { it != ID }
        return if (kept.isEmpty()) "/" else kept.joinToString("/", prefix = "/")
    }

    /** First static segment, e.g. `tickets` for `/tickets/{id}`; null for `/`. */
    fun resource(pattern: String): String? = pattern.substringAfter('#').split('/').firstOrNull { it.isNotEmpty() && it != ID && it != "!" }

    /** Stable, readable page id derived from a pattern: `/` -> `home`, `/tickets/{id}` -> `tickets-id`. */
    fun pageId(pattern: String): String = Slugs.of(pattern.replace(ID, "id")).ifEmpty { "home" }

    /** [url] without query, anchor and user info, for events and findings (those parts may carry tokens). */
    fun display(url: URI): String {
        val origin = runCatching { SiteOrigin.of(url).toString() }.getOrNull() ?: return url.rawPath ?: ""
        return origin + pathOf(url)
    }

    /** The path of [url] with its route ([routeOf]), as a tester types it: `/`, `/tickets/t17`, `/#/contact`. */
    fun pathOf(url: URI): String = (url.rawPath?.ifEmpty { "/" } ?: "/") + deedOf(url) + routeOf(url)?.let { "#$it" }.orEmpty()

    /**
     * The address of [url] with its query, as a tester types it (`/product?item=1`, `/#/basket?id=7`). Null when it has
     * none, when the query may hold something secret, or when a campaign could not write the address down.
     */
    fun withQuery(url: URI): String? {
        val path = url.rawPath?.ifEmpty { "/" } ?: "/"
        val query = url.rawQuery?.takeIf { it.isNotBlank() }
        val route = url.rawFragment?.takeIf { routeOf(url) != null }
        val asked = listOfNotNull(query, route?.substringAfter('?', "")).filter { it.isNotBlank() }
        val address = path + query?.let { "?$it" }.orEmpty() + route?.let { "#$it" }.orEmpty()
        val secret = asked.any { part -> part.split('&').any { SECRET.containsMatchIn(it.substringBefore('=')) } }
        return address.takeIf { asked.isNotEmpty() && !secret && !hasId(of(url)) && PLAIN_ADDRESS.matches(it) }
    }

    /**
     * Resolves a link's `href` against the page address. Returns null for anything that is not an http(s) address
     * (`mailto:`, `javascript:`, anchors of the same page) or cannot be parsed. The anchor and any user info
     * (`user:password@`) are removed, a route after the `#` ([routeOf]) stays, dot segments are resolved and an empty path becomes `/`.
     */
    fun resolve(
        base: URI,
        href: String,
    ): URI? {
        val trimmed = href.trim()
        if (trimmed.isEmpty() || (trimmed.startsWith("#") && !ROUTE.containsMatchIn(trimmed))) return null
        val candidate =
            try {
                WebAddresses.resolve(base, URI(trimmed.replace(" ", "%20")))
            } catch (_: URISyntaxException) {
                return null
            } catch (_: IllegalArgumentException) {
                return null
            }
        val scheme = candidate.scheme?.lowercase()
        val host = candidate.host
        if ((scheme != "http" && scheme != "https") || host == null) return null
        val port = if (candidate.port == -1) "" else ":${candidate.port}"
        val path = candidate.rawPath?.ifEmpty { "/" } ?: "/"
        val query = candidate.rawQuery?.let { "?$it" } ?: ""
        val route = routeOf(candidate)?.let { "#" + candidate.rawFragment }.orEmpty()
        return try {
            URI("$scheme://$host$port$path$query$route").normalize()
        } catch (_: URISyntaxException) {
            null
        }
    }
}

/** ASCII slugs for ids derived from site text: Azerbaijani letters are transliterated, everything else dropped. */
object Slugs {
    private val TRANSLITERATION =
        mapOf('ə' to "e", 'ı' to "i", 'ö' to "o", 'ü' to "u", 'ç' to "c", 'ş' to "s", 'ğ' to "g", 'ß' to "ss")
    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val MARKS = Regex("\\p{M}+")

    fun of(
        text: String,
        maxLength: Int = 60,
    ): String {
        val lower = text.lowercase().map { TRANSLITERATION[it] ?: it.toString() }.joinToString("")
        val ascii = MARKS.replace(Normalizer.normalize(lower, Normalizer.Form.NFD), "")
        return NON_ALNUM
            .replace(ascii, "-")
            .trim('-')
            .take(maxLength)
            .trim('-')
    }

    /** [base] when [isFree] accepts it, else the first of `base-2`, `base-3`, … (joined by [separator]) that it accepts. */
    fun firstFree(
        base: String,
        separator: String = "-",
        isFree: (String) -> Boolean,
    ): String = (sequenceOf(base) + generateSequence(2) { it + 1 }.map { "$base$separator$it" }).first(isFree)

    /** Like [of] but with `_` separators and a leading letter, as event names and placeholders need. */
    fun identifier(
        text: String,
        fallback: String,
    ): String {
        val slug = of(text).replace('-', '_')
        return when {
            slug.isEmpty() -> fallback
            slug.first().isLetter() -> slug
            else -> "${fallback}_$slug"
        }
    }
}
