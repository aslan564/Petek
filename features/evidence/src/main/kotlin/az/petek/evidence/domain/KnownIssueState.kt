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

import az.petek.core.model.KnownIssue

/**
 * How the checks with one `known_issue` note ended in a run, over every tester that made them. The run's summary and
 * the reports read the same list, so they never disagree.
 */
data class KnownIssueState(
    val scenarioStep: String,
    /** The check's type, e.g. `visible_text`. */
    val type: String,
    val issue: KnownIssue,
    val outcome: Outcome,
    /** The records that decided [outcome], in the order they were made. */
    val records: List<AssertionRecord>,
) {
    enum class Outcome {
        /** The site still differs as the note says. */
        SHOWS,

        /** The check passes now for everyone: the note should leave the scenario. */
        FIXED,

        /** The note did not hold (its day passed, or the check could not look at the site), so the check failed. */
        FAILED,
    }

    companion object {
        /** One entry per step, check type and note, in the order first seen; a check that never decided has none. */
        fun of(assertions: List<AssertionRecord>): List<KnownIssueState> =
            assertions
                .filter { it.knownIssue != null }
                .groupBy { Triple(it.scenarioStep, it.type, checkNotNull(it.knownIssue)) }
                .mapNotNull { (key, records) ->
                    val (outcome, verdict) =
                        ORDER.firstOrNull { (_, verdict) -> records.any { it.verdict == verdict } } ?: return@mapNotNull null
                    KnownIssueState(key.first, key.second, key.third, outcome, records.filter { it.verdict == verdict })
                }

        private val ORDER =
            listOf(Outcome.FAILED to Verdict.FAILED, Outcome.SHOWS to Verdict.KNOWN_ISSUE, Outcome.FIXED to Verdict.PASSED)
    }
}
