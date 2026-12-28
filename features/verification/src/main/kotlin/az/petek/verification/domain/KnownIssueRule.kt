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

package az.petek.verification.domain

import az.petek.campaign.domain.AssertionSpec
import az.petek.core.model.KnownIssue
import az.petek.evidence.domain.Verdict
import java.time.LocalDate

/**
 * What a check's `known_issue` note changes in its verdict, decided by code (AGENTS.md rule 2):
 *
 * - FAILED becomes KNOWN_ISSUE while the note holds on the run's day and the check really saw the site differ
 *   ([AssertionResult.observed]); a check that could not look (no session, a template error) is not what the note
 *   describes and stays FAILED.
 * - FAILED after the note's last day stays FAILED and says that the note expired.
 * - PASSED stays PASSED and says that the note can go.
 *
 * A `latency_max` right after a known failing `visible_text` has no sighting to time: it is SKIPPED, because a second
 * failure for the same cause would turn the run red despite the note.
 */
internal object KnownIssueRule {
    fun apply(
        results: List<AssertionResult>,
        today: LocalDate?,
    ): List<AssertionResult> {
        var visibleText: Verdict? = null
        return results.map { result ->
            val spec = result.spec
            val judged =
                if (spec is AssertionSpec.LatencyMax && visibleText == Verdict.KNOWN_ISSUE && result.observed == null) {
                    result.copy(verdict = Verdict.SKIPPED, note = "no latency measured: the preceding visible_text is a known issue")
                } else {
                    spec.knownIssue?.let { judge(result, it, today) } ?: result
                }
            if (spec is AssertionSpec.VisibleText) visibleText = judged.verdict
            judged
        }
    }

    private fun judge(
        result: AssertionResult,
        issue: KnownIssue,
        today: LocalDate?,
    ): AssertionResult =
        when (result.verdict) {
            Verdict.PASSED -> {
                result.noted("known issue ${issue.id} no longer shows: remove its known_issue note")
            }

            Verdict.FAILED -> {
                when {
                    !issue.holdsOn(today) -> {
                        result.noted("the known_issue note ${issue.id} expired on ${issue.until}")
                    }

                    result.observed == null -> {
                        result.noted("not the known issue ${issue.id}: the check could not look at the site")
                    }

                    else -> {
                        result
                            .copy(
                                verdict = Verdict.KNOWN_ISSUE,
                            ).noted("known issue ${issue.id} until ${issue.until}: ${issue.reason}")
                    }
                }
            }

            else -> {
                result
            }
        }

    private fun AssertionResult.noted(text: String): AssertionResult = copy(note = listOfNotNull(text, note).joinToString("; "))
}
