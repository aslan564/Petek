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

package az.petek.evidence.infrastructure

import az.petek.core.ids.RunId
import az.petek.core.security.SensitiveText
import az.petek.evidence.domain.AssertionRecord
import az.petek.evidence.domain.EvidenceQuery
import az.petek.evidence.domain.EvidenceRecorder
import az.petek.evidence.domain.FindingRecord
import az.petek.evidence.domain.StepRecord

/**
 * The texts of evidence records with [SensitiveText] applied: a link's token never reaches the database, and a run
 * recorded before this rule existed loses it on the way out, so its report, findings and panel views are clean too.
 */
internal object SensitiveEvidence {
    fun step(record: StepRecord): StepRecord =
        record.copy(
            action = SensitiveText.scrub(record.action),
            llmReason = record.llmReason?.let(SensitiveText::scrub),
            detail = record.detail?.let(SensitiveText::scrub),
        )

    fun assertion(record: AssertionRecord): AssertionRecord =
        record.copy(
            expected = SensitiveText.scrub(record.expected),
            observed = record.observed?.let(SensitiveText::scrub),
            note = record.note?.let(SensitiveText::scrub),
            knownIssue = record.knownIssue?.let { it.copy(id = SensitiveText.scrub(it.id), reason = SensitiveText.scrub(it.reason)) },
        )

    fun finding(record: FindingRecord): FindingRecord =
        record.copy(
            a = record.a?.let(SensitiveText::scrub),
            b = record.b?.let(SensitiveText::scrub),
            c = record.c?.let(SensitiveText::scrub),
            note = SensitiveText.scrub(record.note),
        )
}

/** Masks a record's texts before [delegate] stores them. */
internal class SensitiveEvidenceRecorder(
    private val delegate: EvidenceRecorder,
) : EvidenceRecorder by delegate {
    override suspend fun step(record: StepRecord) = delegate.step(SensitiveEvidence.step(record))

    override suspend fun assertion(record: AssertionRecord) = delegate.assertion(SensitiveEvidence.assertion(record))

    override suspend fun finding(record: FindingRecord) = delegate.finding(SensitiveEvidence.finding(record))
}

/** Masks the texts [delegate] reads, for runs stored before they were masked on the way in. */
internal class SensitiveEvidenceQuery(
    private val delegate: EvidenceQuery,
) : EvidenceQuery by delegate {
    override suspend fun steps(runId: RunId): List<StepRecord> = delegate.steps(runId).map(SensitiveEvidence::step)

    override suspend fun assertions(runId: RunId): List<AssertionRecord> = delegate.assertions(runId).map(SensitiveEvidence::assertion)

    override suspend fun findings(runId: RunId): List<FindingRecord> = delegate.findings(runId).map(SensitiveEvidence::finding)
}
