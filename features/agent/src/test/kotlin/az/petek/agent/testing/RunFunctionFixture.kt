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

package az.petek.agent.testing

import az.petek.agent.application.AgentLoop
import az.petek.agent.application.InMemorySharedRunState
import az.petek.agent.application.runs.RunFunctionSettings
import az.petek.agent.application.runs.RunFunctions
import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActorShare
import az.petek.browser.domain.BrowserSession
import az.petek.browser.testing.FakeBrowserSession
import az.petek.campaign.domain.TargetProfile
import az.petek.core.testing.FakeHarnessClock
import az.petek.core.testing.SequentialIdGenerator
import az.petek.core.time.HarnessClock
import az.petek.evidence.domain.ArtifactStore
import az.petek.evidence.domain.ArtifactType
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepRecord
import az.petek.evidence.testing.InMemoryArtifactStore
import az.petek.evidence.testing.InMemoryEvidence
import az.petek.identity.domain.Identity
import az.petek.oracle.domain.TargetOracle
import az.petek.oracle.testing.FakeTargetOracle
import io.kotest.matchers.string.shouldNotContain
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** What opening a page of a simulated site takes on the test clock: its snapshots show nothing, so it is waited for. */
const val OPENED_EMPTY_MS = 1_000L

/**
 * One agent, the simulated site and every collaborator of the standard run functions. With [contractSite] the agent's
 * browser is [SimulatedPortal] (docs/TARGET_CONTRACT.md); without it the plain [browser], which a test scripts itself
 * (see [ScriptedSite]) for sites described by a custom [target] profile.
 */
class RunFunctionFixture(
    val identity: Identity,
    oracleAvailable: Boolean = true,
    roster: List<Identity> = AgentTestData.roster,
    oracleOverride: ((FakeTargetOracle) -> TargetOracle)? = null,
    settings: RunFunctionSettings = RunFunctionSettings(),
    target: TargetProfile = TargetProfile.DEFAULT,
    contractSite: Boolean = true,
    /** The agent's session around the plain [browser] (without [contractSite]), e.g. one that answers some calls itself. */
    session: (FakeBrowserSession) -> BrowserSession = { it },
    /** The store the run functions write artifacts to, around [artifacts], e.g. one that refuses some writes. */
    artifactStore: (InMemoryArtifactStore) -> ArtifactStore = { it },
    /** Where the session is saved; a file there says that the agent signed in. */
    savedSession: Path? = null,
    /** The tester that looks for mistakes on its own, made of this fixture's collaborators. */
    hunter: (RunFunctionFixture) -> AgentLoop? = { null },
    /** The hosts the agent may be on; null for those of [AgentTestData]. */
    siteHosts: Set<String>? = null,
    /** What times the run functions: a real browser's own times are compared with it. */
    timedBy: HarnessClock? = null,
) {
    val clock = FakeHarnessClock()
    val verification = FakeVerification()
    val oracle = FakeTargetOracle(isAvailable = oracleAvailable)
    val browser = FakeBrowserSession(identity.agentId.value, clock)
    val site = SimulatedPortal(verification, oracle, browser)
    val shared = InMemorySharedRunState()
    val evidence = InMemoryEvidence()
    val artifacts = InMemoryArtifactStore()
    val runtime =
        AgentTestData.runtime(if (contractSite) site else session(browser), identity, roster, shared, target = target).let {
            it.copy(storageStatePath = savedSession ?: it.storageStatePath, siteHosts = siteHosts ?: it.siteHosts)
        }
    val registry =
        RunFunctions.standard(
            oracle = oracleOverride?.invoke(oracle) ?: oracle,
            verification = verification,
            recorder = evidence,
            artifacts = artifactStore(artifacts),
            clock = timedBy ?: clock,
            ids = SequentialIdGenerator(),
            settings = settings,
            hunter = hunter(this),
        )

    suspend fun run(
        name: String,
        args: Map<String, String> = emptyMap(),
        timeout: Duration = 30.minutes,
        share: ActorShare = ActorShare.ALONE,
    ): ActionOutcome =
        registry.find(name, runtime.target)!!.execute(
            runtime,
            args,
            AgentTestData.step(scenarioStep = "setup-$name", timeout = timeout, share = share),
        )

    /** RUN steps recorded so far, in order. */
    val steps: List<StepRecord> get() = evidence.stepList.filter { it.kind == StepKind.RUN }

    fun actions(function: String): List<String> = steps.map { it.action }.filter { it.startsWith("$function: ") }

    fun artifactsOf(type: ArtifactType) = evidence.artifactList.filter { it.type == type }

    /** The password was typed into the browser, but is nowhere in the evidence. */
    fun assertPasswordNotRecorded() {
        val password = identity.password.reveal()
        evidence.stepList.forEach { step ->
            listOfNotNull(step.action, step.detail, step.llmReason).forEach { it shouldNotContain password }
        }
    }

    fun storageStateSaved(): Boolean = browser.actions.any { it == "saveStorageState ${runtime.storageStatePath}" }
}
