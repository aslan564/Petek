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

package az.petek.evidence.domain

/**
 * How a check of the site's pages writes what it found, and how the reports read it back: `2 problem(s): a; b`, in a step's
 * record after its failure key ([FailureKeyGroups.UNHEALTHY_PAGE]).
 */
class PageProblems private constructor(
    /** How many there are; [listed] may name fewer. */
    val count: Int,
    /** The problems as they were written, one after another with [SEPARATOR] between them. */
    val listed: String,
) {
    companion object {
        const val SEPARATOR = "; "
        private val DETAIL =
            Regex("${FailureKeyGroups.UNHEALTHY_PAGE}: (\\d+) problem\\(s\\): (.*)", RegexOption.DOT_MATCHES_ALL)

        /** The outcome of a check that found [count] problems and names [listed] of them. */
        fun said(
            count: Int,
            listed: List<String>,
        ): String = "$count problem(s): ${listed.joinToString(SEPARATOR)}"

        /** [said] as a step's record holds it. */
        fun detail(
            count: Int,
            listed: List<String>,
        ): String = "${FailureKeyGroups.UNHEALTHY_PAGE}: ${said(count, listed)}"

        /** What [detail] wrote; null for any other text. */
        fun read(detail: String?): PageProblems? {
            val (count, listed) = DETAIL.matchEntire(detail.orEmpty())?.destructured ?: return null
            return count.toIntOrNull()?.let { PageProblems(it, listed) }
        }
    }
}
