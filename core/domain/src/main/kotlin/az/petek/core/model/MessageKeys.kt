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

package az.petek.core.model

/**
 * When two messages of a browser (a console error, a request that failed) are the same message, told on another page: what
 * changes from load to load does not count. The query and fragment of an address, an id in its path, the line it names, a
 * one-time token of a security policy, times and long numbers. The request, its answer, the file and an error's own number do.
 */
object MessageKeys {
    private const val ANY = "*"
    private val TOKEN = Regex("(nonce|sha\\d+)-[A-Za-z0-9+/=_-]+")

    /** An address (whole, or a path of the site), its query or fragment, and the line and column written after it. */
    private val ADDRESS =
        Regex("((?:https?|wss?)://[^\\s/\"'()<>?#]+)?(/[^\\s\"'()<>?#:,;]*)?([?#][^\\s\"'()<>:]*)?((?::\\d+){1,2})?(?![\\w/])")
    private val LINE = Regex("\\b(line|column|col)[ :]+\\d+", RegexOption.IGNORE_CASE)
    private val DURATION = Regex("\\b\\d+(?:\\.\\d+)?\\s?ms\\b")
    private val LONG_NUMBER = Regex("\\b\\d{9,}\\b")
    private val SPACES = Regex("\\s+")

    fun of(message: String): String =
        message
            .replace(TOKEN) { "${it.groupValues[1]}-$ANY" }
            .replace(ADDRESS) { found ->
                val (host, path) = found.destructured
                if (host.isEmpty() &&
                    path.isEmpty()
                ) {
                    found.value
                } else {
                    host +
                        path.takeIf(String::isNotEmpty)?.let { PathSegments.generalize(it, ANY) }.orEmpty()
                }
            }.replace(LINE) { "${it.groupValues[1]} $ANY" }
            .replace(DURATION, ANY)
            .replace(LONG_NUMBER, ANY)
            .replace(SPACES, " ")
            .trim()
}
