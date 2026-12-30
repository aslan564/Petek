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

package az.petek.reporting.domain

import az.petek.evidence.domain.PAGE_CODE_FAILED

/**
 * What an error of the page's own code means for whoever uses the page. The browser only quotes the program ("... is not
 * valid JSON"), which says nothing to a reader who does not write programs; what stopped working is not known, and is
 * not claimed.
 */
internal object ScriptErrors {
    private const val MEANING =
        " The page's own program ran into an error here, so a part of the page may not work or may keep showing old data (a counter, " +
            "a list, a button) until the page is loaded again. This check did not find out which part: look at the page by hand."

    /** An error thrown by a script; a file or a request that failed to load reads otherwise. */
    private val THROWN =
        Regex(
            "\\b[Uu]ncaught\\b|\\b[A-Z][A-Za-z]*Error: |is not valid JSON|is not (?:defined|a function)",
        )

    /** The sentence to add to a finding that quotes [message]; empty when it is no error of a script. */
    fun meaning(message: String): String = if (PAGE_CODE_FAILED in message || THROWN.containsMatchIn(message)) MEANING else ""
}
