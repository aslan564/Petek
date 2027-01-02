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

package az.petek.explorer.application

import az.petek.core.ids.ArtifactId
import az.petek.core.ids.IdGenerator
import az.petek.core.model.MessageKeys
import az.petek.core.time.HarnessClock
import az.petek.core.time.HarnessTimestamp
import az.petek.explorer.domain.AskedArea
import az.petek.explorer.domain.ExplorationBudget
import az.petek.explorer.domain.ExplorationEvent
import az.petek.explorer.domain.ExplorationFinding
import az.petek.explorer.domain.ExplorationFindings
import az.petek.explorer.domain.ExplorationId
import az.petek.explorer.domain.ExplorationPhase
import az.petek.explorer.domain.ExplorationRequest
import az.petek.explorer.domain.ExplorationStatus
import az.petek.explorer.domain.ExplorationSummary
import az.petek.explorer.domain.FindingKind
import az.petek.explorer.domain.LinkPolicy
import az.petek.explorer.domain.Provenance
import az.petek.explorer.domain.RobotsRules
import az.petek.explorer.domain.Severity
import az.petek.explorer.domain.SiteModelAccumulator
import az.petek.explorer.domain.SiteOrigin
import az.petek.explorer.domain.UrlPatterns
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Records findings once each (per kind and page, or per broken address), stores them and announces them. Storing and
 * remembering a finding happen together or not at all, also when the exploration is cancelled meanwhile, so the
 * result's findings always equal the stored ones.
 */
internal class FindingRecorder(
    private val explorationId: ExplorationId,
    private val store: ExplorationFindings,
    private val emitter: ExplorationEmitter,
    private val ids: IdGenerator,
) {
    private val recorded = mutableListOf<ExplorationFinding>()
    private val keys = HashSet<String>()

    /** Where each message stands in [recorded], by what makes it the same message ([recordMessage]). */
    private val messages = HashMap<String, Int>()
    private val spread = LinkedHashSet<Int>()

    val all: List<ExplorationFinding> get() = recorded.toList()

    val count: Int get() = recorded.size

    suspend fun record(
        kind: FindingKind,
        severity: Severity,
        pageUrl: String,
        detail: String,
        role: String,
        evidence: List<ArtifactId>,
        key: String = "$kind|$pageUrl|$role",
    ): ExplorationFinding? {
        if (!keys.add(key)) return null
        val finding = ExplorationFinding(ids.findingId(), kind, severity, pageUrl, detail, role, evidence.distinct())
        withContext(NonCancellable) {
            store.saveFinding(explorationId, finding)
            recorded += finding
        }
        emitter.emit { ExplorationEvent.FindingRecorded(it, finding) }
        return finding
    }

    /**
     * Records the [message] of the browser as one finding, however many pages repeat it and whoever looks: the first page
     * makes the finding, every other one is added to it, stored and announced by [settleMessages].
     */
    suspend fun recordMessage(
        kind: FindingKind,
        severity: Severity,
        pageUrl: String,
        message: String,
        detail: String,
        role: String,
        evidence: List<ArtifactId>,
    ) {
        val key = "$kind|${MessageKeys.of(message)}"
        val at = messages[key]
        if (at == null) {
            if (record(kind, severity, pageUrl, detail, role, evidence, key) != null) messages[key] = recorded.lastIndex
            return
        }
        val known = recorded[at]
        if (pageUrl in known.pages) return
        recorded[at] = known.copy(otherPages = known.otherPages + pageUrl)
        spread += at
    }

    /** Stores and announces on which pages the messages were in the end; before the exploration ends, however it does. */
    suspend fun settleMessages() {
        spread.map(recorded::get).forEach { finding ->
            store.updateFinding(explorationId, finding)
            emitter.emit { ExplorationEvent.FindingRecorded(it, finding) }
        }
        spread.clear()
    }
}

/** State shared by the phases of one exploration. Used from the exploring coroutine only. */
internal class ExplorationContext(
    val id: ExplorationId,
    val request: ExplorationRequest,
    val settings: ExplorerSettings,
    val accumulator: SiteModelAccumulator,
    val emitter: ExplorationEmitter,
    val analyst: PageAnalyst,
    val capture: PageCapture,
    val findings: FindingRecorder,
    private val clock: HarnessClock,
    val startedAt: HarnessTimestamp,
) {
    val origin: SiteOrigin = SiteOrigin.of(request.target)
    val area: AskedArea = AskedArea.of(request.grounding, request.target)
    var policy: LinkPolicy = policyWith(RobotsRules.NONE)
    var robotsChecked = false

    /** Which links are followed where the site's `robots.txt` says [robots]. */
    fun policyWith(robots: RobotsRules) = LinkPolicy(origin, robots, request.closed) { area.forbids(UrlPatterns.of(it)) }

    /** Nobody could tell what `robots.txt` closes, so only the first page was read. */
    var robotsUnknown = false

    /** How often a button was pressed to see what it opens, by its selector ([OpenedForms]). */
    val lookedBehind = LinkedHashMap<String, Int>()

    /** Selectors of the buttons that led to a page the instructions say to leave alone. */
    val leadAway = LinkedHashSet<String>()
    val pagesVisitedByRole = LinkedHashMap<String, Int>()

    /** Patterns of the pages that were found and that the page limit kept the exploration from. */
    val pagesUnread = HashSet<String>()

    /** Patterns of the pages that were found and that a lost browser kept the exploration from. */
    val pagesLost = HashSet<String>()

    /** Whether pages that were found stayed unread. */
    val leftOut: Boolean get() = pagesUnread.isNotEmpty() || pagesLost.isNotEmpty()

    /** Patterns of the pages read so far, whoever read them: what a limit of the whole run counts ([ExplorationBudget.wholeRun]). */
    val readPages = HashSet<String>()

    /** Patterns of the pages somebody was shown a link to; under such a limit a role first reads what nobody else was shown. */
    val offeredPages = HashSet<String>()

    /** How many more pages the whole run may read. */
    val pagesLeft: Int get() = (request.budget.maxPages - readPages.size).coerceAtLeast(0)
    var timedOut = false
        private set
    val phasesRun = mutableListOf<ExplorationPhase>()
    val phasesSkipped = LinkedHashMap<ExplorationPhase, String>()
    val notes = mutableListOf<String>()

    /** The harness clock's now, e.g. to ask the browser what a page reported since it started loading. */
    fun now(): HarnessTimestamp = clock.now()

    /** True once the time budget is used up (measured by the harness clock); remembered as a timeout. */
    fun deadlinePassed(): Boolean {
        if (!timedOut && startedAt.elapsedUntil(clock.now()) >= request.budget.timeLimit) timedOut = true
        return timedOut
    }

    suspend fun modelUpdated() {
        emitter.emit { ExplorationEvent.ModelUpdated(it, accumulator.counts(findings.count)) }
    }

    suspend fun raiseUnknown(
        question: String,
        context: String,
        pageId: String?,
        provenance: Provenance,
        evidence: List<ArtifactId>,
    ) {
        val unknown = accumulator.recordUnknown(question, context, pageId, provenance, evidence) ?: return
        emitter.emit { ExplorationEvent.UnknownRaised(it, unknown) }
    }

    fun summary(status: ExplorationStatus): ExplorationSummary =
        ExplorationSummary(
            status = status,
            counts = accumulator.counts(findings.count),
            pagesVisitedByRole = pagesVisitedByRole.toMap(),
            llmCalls = analyst.calls,
            llmAnswersRejected = analyst.answersRejected,
            durationMs = startedAt.elapsedUntil(clock.now()).inWholeMilliseconds,
            pageBudgetReached = pagesUnread.isNotEmpty(),
            phasesRun = phasesRun.toList(),
            phasesSkipped = phasesSkipped.toMap(),
            notes = (notes + listOfNotNull(analyst.disabledReason)).distinct(),
            pagesUnread = (pagesUnread - readPages).size,
            pagesLost = (pagesLost - pagesUnread - readPages).size,
        )
}
