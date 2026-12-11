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

package az.petek.browser.domain

import java.net.URI

/**
 * Binds a path to the target's own path. A leading `/` is the host root for [URI.resolve], so
 * `http://host/myapp/` plus `/Account/Login` would open `http://host/Account/Login` and drop `/myapp/`.
 * Here that path stays under the target: `http://host/myapp/Account/Login`. A target whose path is `/`
 * is unchanged. A path that already starts with the target's path is not doubled, also when a query or a
 * fragment follows it at once (`/myapp?tab=2`, `/myapp#top`). A web address and a scheme-relative `//host`
 * are left for the caller to judge.
 */
object TargetPaths {
    fun bind(
        base: URI,
        pathOrUrl: String,
    ): String {
        val raw = pathOrUrl.trim()
        if (raw.isEmpty() || raw.startsWith("//") || !raw.startsWith("/")) return raw
        val directory = directoryOf(base.path)
        if (directory == "/") return raw
        val prefix = directory.removeSuffix("/")
        if (raw == prefix || (raw.startsWith(prefix) && raw[prefix.length] in OWN_PATH_ENDS)) return raw
        return prefix + raw
    }

    /** What may follow the target's own path for a path to be that path already: a segment, a query or a fragment. */
    private val OWN_PATH_ENDS = setOf('/', '?', '#')

    /** The target's directory, always ending in `/`, so a file-like last segment is not treated as the root. */
    private fun directoryOf(path: String): String =
        when {
            path.isEmpty() || path == "/" -> "/"
            path.endsWith("/") -> path
            else -> path.substringBeforeLast('/') + "/"
        }
}
