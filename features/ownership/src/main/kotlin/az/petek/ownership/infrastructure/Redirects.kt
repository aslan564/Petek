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

import java.net.URI

/**
 * Where a redirect from this address to [location] leads, for every reader of small files: null when there is no web
 * address there, or when it leaves an encrypted connection for one anybody on the way can rewrite.
 */
fun URI.redirectedTo(location: String?): URI? {
    val to =
        try {
            location?.let { resolve(it.trim()) }
        } catch (_: IllegalArgumentException) {
            null
        }
    val scheme = to?.scheme?.lowercase()
    val usable = to?.host != null && (scheme == HTTPS || (scheme == HTTP && !this.scheme.equals(HTTPS, ignoreCase = true)))
    return to.takeIf { usable }
}

private const val HTTP = "http"
private const val HTTPS = "https"
