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

package az.petek.dashboard.domain

import az.petek.core.error.PetekException
import az.petek.core.ids.ArtifactId
import az.petek.core.ids.RunId
import az.petek.evidence.domain.ArtifactRecord
import az.petek.evidence.domain.RunResult
import kotlinx.coroutines.flow.Flow
import java.nio.file.Path

/**
 * Everything the web panel asks of the rest of Pətək, besides the live board it gets from `LiveDashboard`.
 *
 * The composition root (`app`) implements it by adapting the capacity, explorer, scenarios, orchestration and
 * reporting use cases, so this module depends on none of them. It is split into four small ports, one per area, so an
 * implementation can be assembled from separate adapters with delegation
 * (`class AppPanel(...) : PanelBackend, PanelCapacity by capacity, PanelExplorer by explorer, ...`).
 *
 * Contract for every implementation:
 * - Safe to call from many coroutines at once. Reads are fast (no LLM, no browser); long work (explorations, runs,
 *   triage with an LLM) runs as a background job the backend owns and returns at once; progress arrives through
 *   [PanelExplorer.explorationUpdates] and the live board.
 * - One exploration and one run at a time: starting a second one fails with [PanelConflictException].
 * - Failures the owner should read are [PanelException]s with an Azerbaijani message and never carry secrets.
 * - Views never contain secrets or tester contact data.
 */
interface PanelBackend :
    PanelCapacity,
    PanelExplorer,
    PanelScenarios,
    PanelRuns,
    PanelManualCodes,
    PanelAccounts,
    PanelReadiness,
    PanelTestFlow,
    PanelSites

/**
 * Accounts the owner gives the explorer on the instruction screen ("Hesablar", bring-your-own accounts, Faza 10): a
 * role, an e-mail and a password for a site. The password goes to `.env` as a variable the site's target profile
 * references, never to the database, and is never shown again.
 */
interface PanelAccounts {
    /** The accounts known for every site (passwords never included). */
    fun accounts(): List<AccountView> = emptyList()

    /** Stores [request]; fails with [PanelRequestException] naming the field when it cannot. */
    suspend fun addAccount(request: AccountRequest): List<AccountView> =
        throw PanelRequestException(listOf(FieldProblem("target", "Hesab əlavə etmək bu paneldə mümkün deyil.")))
}

data class AccountRequest(
    val target: String,
    val role: String,
    val email: String,
    val password: String,
) {
    override fun toString(): String = "AccountRequest($target, $role, $email, password=***)"
}

/** An account as the panel shows it: the site's profile name, the role, the e-mail and the `.env` variable holding the password. */
data class AccountView(
    val site: String,
    val role: String,
    val email: String?,
    val passwordVariable: String?,
)

/**
 * Codes the owner types in by hand (`PETEK_MAIL_SOURCE=manual`, "Kodu daxil et"): a tester waiting for a code is
 * listed until the owner answers it. Without the manual mail source there is never anything to answer.
 */
interface PanelManualCodes {
    /** Testers waiting for a code, oldest first. */
    fun manualCodes(): List<ManualCodeView> = emptyList()

    /** Gives [code] to request [id]; false when no such request waits or the code is not a plain code. */
    suspend fun answerManualCode(
        id: String,
        code: String,
    ): Boolean = false
}

/** One tester waiting for a code: the address the site sent it to (the owner's own box) and since when. */
data class ManualCodeView(
    val id: String,
    val address: String,
    val askedAt: java.time.Instant,
)

/** Capacity advice for the tester count on the instruction screen ("Təlimat"). */
fun interface PanelCapacity {
    suspend fun capacity(testers: Int): CapacityView
}

/** The explorer agent ("Kəşfiyyat"). */
interface PanelExplorer {
    /** Starts exploring [instructions]' target in the background; fails with [PanelRequestException] or [PanelConflictException]. */
    suspend fun startExploration(instructions: PanelInstructions): ExplorationView

    /** The current (or last) exploration; null when there has been none. */
    fun exploration(): ExplorationView?

    /** Every change of the current exploration, the latest always last. Hot: collectors see changes from when they start. */
    val explorationUpdates: Flow<ExplorationView>

    /** Answers one of the explorer's questions; the answer joins the instructions. */
    suspend fun answerUnknown(
        unknownId: String,
        answer: String,
    ): ExplorationView

    /** Stops the running exploration, keeping what it learned. False when none was running. */
    suspend fun cancelExploration(): Boolean

    /** What changed since the previous exploration of the same target; null when there is nothing to compare with. */
    suspend fun compareWithPrevious(): SiteModelDiffView?

    /** A screenshot or capture the current exploration recorded, so the panel may serve it; null for anything else. */
    suspend fun explorationArtifact(artifactId: ArtifactId): ArtifactRecord?
}

/** Versioned scenarios and triage ("Ssenarilər"). */
interface PanelScenarios {
    /** Turns the current exploration's draft into a new DRAFT scenario version. */
    suspend fun generateScenario(): ScenarioView

    /** Every version of every scenario, newest first within a name. */
    suspend fun scenarios(): List<ScenarioVersionView>

    suspend fun scenario(id: String): ScenarioView?

    /** Fails with [PanelNotFoundException] for an unknown id. */
    suspend fun diff(
        fromId: String,
        toId: String,
    ): DiffView

    /** DRAFT → APPROVED (superseding the name's previous approved version); fails with [PanelConflictException] otherwise. */
    suspend fun approve(id: String): ScenarioVersionView

    /** APPROVED → FROZEN; a frozen version never changes again. */
    suspend fun freeze(id: String): ScenarioVersionView

    /** The plan a run of the scenario would follow (steps, actors, emits → wait_for), for a preview before running. */
    suspend fun runPlan(scenarioId: String): RunPlanView?
}

/** Runs, their reports and their triage ("Hesabatlar"; the live run itself is on the board). */
interface PanelRuns {
    /** Starts a run in the background; one at a time. */
    suspend fun startRun(request: RunRequest): RunStartView

    /** Cancels the running run (teardown still happens). False when none was running. */
    suspend fun cancelRun(): Boolean

    /** Past and current runs, newest first. */
    suspend fun runs(): List<RunSummaryView>

    /** One run's summary; null when there is no such run. A backend that can read a single run overrides this. */
    suspend fun runSummary(runId: RunId): RunSummaryView? = runs().firstOrNull { it.runId == runId }

    /**
     * Only a run's result (RUNNING while it goes), for a caller that waits for it to end and asks often; null when
     * there is no such run. A backend overrides this to skip counting the run's steps, findings and tokens.
     */
    suspend fun runResult(runId: RunId): RunResult? = runSummary(runId)?.result

    suspend fun stability(repeatGroup: String): StabilityView?

    /** The stored triage of a run; null when it was not triaged. */
    suspend fun triage(runId: RunId): TriageView?

    /** Triages a finished run's surprises (may take a while: one LLM question per surprise). */
    suspend fun runTriage(runId: RunId): TriageView

    /** Directory of a run's written report (`index.html`, `report.md`); null when there is none. */
    suspend fun reportDirectory(runId: RunId): Path?

    /**
     * A run's report as a PDF (`report.pdf`, printed now when missing or older than the report; the owner's decision of
     * 2026-09-30); null when the run has no written report. [PanelUnavailableException] when it cannot be printed.
     */
    suspend fun reportPdf(runId: RunId): Path?

    /**
     * [runId] against an earlier run of its scenario (the regression baseline, Faza 14): [baseline] is `previous` (or
     * null), a run id, or a release name; the comparison page is written beside the run's report. [visual] is `report`
     * (or null: a page that looks different is shown, not counted as worse) or `fail` (it counts as worse). A pair that
     * cannot be compared is a [PanelConflictException] saying why; an unknown run a [PanelNotFoundException]; another
     * [visual] a [PanelRequestException].
     */
    suspend fun compare(
        runId: RunId,
        baseline: String?,
        visual: String? = null,
    ): ComparisonView

    /**
     * The judged findings of a run with their three sources and evidence artifacts (which [PanelExplorer.explorationArtifact]
     * then resolves); empty for a run without findings or an unknown run.
     */
    suspend fun findings(runId: RunId): List<FindingView>

    /**
     * The root-cause bundle of a run's findings (all, or [findingId]'s): each finding with its step and its evidence,
     * text evidence inline (Faza 11). Empty for a run without findings.
     */
    suspend fun findingBundles(
        runId: RunId,
        findingId: String? = null,
    ): List<FindingBundleView> = emptyList()

    /**
     * Deletes the test data a finished run created on its target (its test companies, through the target's test
     * API, which refuses anything that is not `is_test`). Fails with [PanelNotFoundException] for an unknown run and
     * [PanelConflictException] while the run is going or when it was made against another site.
     */
    suspend fun teardown(runId: RunId): TeardownView
}

/** A failure of a panel operation the owner should read; [message] is Azerbaijani and free of secrets. */
open class PanelException(
    message: String,
    cause: Throwable? = null,
) : PetekException(message, cause)

/** The request is invalid; [problems] name the fields. */
open class PanelRequestException(
    val problems: List<FieldProblem>,
) : PanelException(problems.joinToString(" ") { it.message })

/** The request is valid but not now (a run is already going, the version is frozen, ...). */
class PanelConflictException(
    message: String,
) : PanelException(message)

class PanelNotFoundException(
    message: String,
) : PanelException(message)

/** The backend cannot do this at all (not wired in this build, or a dependency is down). */
class PanelUnavailableException(
    message: String,
) : PanelException(message)
