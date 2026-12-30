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

package az.petek.app.di

import az.petek.agent.application.AgentLoop
import az.petek.agent.application.DefaultAgentLoop
import az.petek.agent.application.DefaultTesterAgentFactory
import az.petek.agent.application.InMemorySharedRunState
import az.petek.agent.application.PlaceholderResolver
import az.petek.agent.application.PromptBuilder
import az.petek.agent.application.RunFunctionRegistry
import az.petek.agent.application.TesterAgentFactory
import az.petek.agent.application.UploadFolder
import az.petek.agent.application.runs.RunFunctionSettings
import az.petek.agent.application.runs.RunFunctions
import az.petek.agent.domain.JsonDecisionProtocol
import az.petek.agent.domain.RepeatedStateLoopDetector
import az.petek.agent.domain.UploadFiles
import az.petek.app.campaign.IdentitySpecs
import az.petek.app.config.MailSource
import az.petek.app.config.PetekConfig
import az.petek.app.diagnostics.CliVersion
import az.petek.app.diagnostics.HttpProbe
import az.petek.app.diagnostics.HttpTargetReachability
import az.petek.app.diagnostics.RobotsFile
import az.petek.app.diagnostics.TargetReachability
import az.petek.app.logging.MdcDiagnosticContext
import az.petek.app.runs.EvidenceCleanup
import az.petek.app.runs.NearlyFullDisk
import az.petek.app.runs.RunLock
import az.petek.app.runtime.ProcessLocalCommands
import az.petek.app.telemetry.CountingCampaignRunner
import az.petek.app.telemetry.LocalFileUsageSink
import az.petek.browser.domain.BrowserEngine
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.infrastructure.PlaywrightBrowserEngine
import az.petek.browser.infrastructure.PlaywrightPdfPrinter
import az.petek.campaign.application.LoadCampaignUseCase
import az.petek.campaign.domain.Campaign
import az.petek.campaign.domain.CampaignSettings
import az.petek.campaign.domain.DefaultCampaignValidator
import az.petek.campaign.domain.DefaultTemplateRenderer
import az.petek.campaign.domain.TemplateRenderer
import az.petek.campaign.infrastructure.YamlCampaignSource
import az.petek.capacity.application.RecommendCapacityUseCase
import az.petek.capacity.domain.CapacityRecommendation
import az.petek.capacity.domain.HostResourceProbe
import az.petek.capacity.infrastructure.SystemHostResourceProbe
import az.petek.core.ids.IdGenerator
import az.petek.core.ids.RunId
import az.petek.core.ids.RunTags
import az.petek.core.ids.UuidV7IdGenerator
import az.petek.core.model.Role
import az.petek.core.security.Secret
import az.petek.core.security.TargetPolicy
import az.petek.core.sqlite.SqliteDatabase
import az.petek.core.telemetry.UsageSink
import az.petek.core.time.HarnessClock
import az.petek.core.time.SystemHarnessClock
import az.petek.evidence.domain.ArtifactStore
import az.petek.evidence.domain.EvidenceFolders
import az.petek.evidence.domain.EvidenceQuery
import az.petek.evidence.domain.EvidenceRecorder
import az.petek.evidence.domain.RunRepository
import az.petek.evidence.infrastructure.FileSystemArtifactStore
import az.petek.evidence.infrastructure.FileSystemEvidenceFolders
import az.petek.evidence.infrastructure.SqliteEvidenceStore
import az.petek.explorer.application.CompareExplorationsUseCase
import az.petek.explorer.application.GenerateScenarioUseCase
import az.petek.explorer.application.ScenarioSettings
import az.petek.explorer.domain.ExplorationRepository
import az.petek.explorer.domain.RobotsRules
import az.petek.explorer.infrastructure.SqliteExplorationRepository
import az.petek.identity.application.PlanIdentitiesUseCase
import az.petek.identity.domain.AzerbaijaniNameCatalog
import az.petek.identity.domain.DefaultIdentityRegistryGenerator
import az.petek.identity.domain.GivenAccount
import az.petek.identity.domain.HmacPasswordDeriver
import az.petek.identity.domain.Identity
import az.petek.identity.domain.IdentityRegistryGenerator
import az.petek.identity.domain.IdentityRepository
import az.petek.identity.domain.IdentitySpec
import az.petek.identity.infrastructure.SqliteIdentityRepository
import az.petek.llm.application.ConcurrencyLimitedLlmClient
import az.petek.llm.application.MeteredLlmClient
import az.petek.llm.application.RetryingLlmClient
import az.petek.llm.application.UsageMeter
import az.petek.llm.domain.LlmClient
import az.petek.mail.application.AwaitVerificationUseCase
import az.petek.mail.application.DefaultAwaitVerificationUseCase
import az.petek.mail.application.ManualCodeDesk
import az.petek.mail.application.ManualCodeMailbox
import az.petek.mail.application.PatientVerification
import az.petek.mail.domain.DefaultVerificationExtractor
import az.petek.mail.domain.Mailbox
import az.petek.mail.infrastructure.ImapMailbox
import az.petek.mail.infrastructure.MailpitMailbox
import az.petek.mail.infrastructure.TestApiMailbox
import az.petek.oracle.domain.DefaultJsonFieldSelector
import az.petek.oracle.domain.JsonFieldSelector
import az.petek.oracle.domain.OraclePaths
import az.petek.oracle.domain.TargetOracle
import az.petek.oracle.infrastructure.HttpTargetOracle
import az.petek.orchestration.application.CampaignRunner
import az.petek.orchestration.application.DefaultCampaignRunner
import az.petek.orchestration.application.DefaultRepeatRunner
import az.petek.orchestration.application.InactivityWatchdog
import az.petek.orchestration.application.OracleTeardownUseCase
import az.petek.orchestration.application.ProgressTrackingRecorder
import az.petek.orchestration.application.RepeatRunner
import az.petek.orchestration.application.RunFinalizer
import az.petek.orchestration.application.RunnerSettings
import az.petek.orchestration.application.TeardownUseCase
import az.petek.orchestration.domain.ClosedPaths
import az.petek.orchestration.domain.DefaultActorResolver
import az.petek.orchestration.domain.MonitorView
import az.petek.orchestration.infrastructure.CompositeMonitorView
import az.petek.orchestration.infrastructure.LoggingMonitorView
import az.petek.orchestration.infrastructure.MordantMonitorView
import az.petek.ownership.application.FirstFoundOpenTesting
import az.petek.ownership.application.FirstFoundOwnershipProbe
import az.petek.ownership.application.SiteOwnership
import az.petek.ownership.domain.HmacOwnershipTokens
import az.petek.ownership.domain.OpenTestingPermission
import az.petek.ownership.infrastructure.DnsProofRecord
import az.petek.ownership.infrastructure.HttpOpenTestingFile
import az.petek.ownership.infrastructure.HttpOpenTestingList
import az.petek.ownership.infrastructure.HttpProofFile
import az.petek.ownership.infrastructure.InetHostLocality
import az.petek.ownership.infrastructure.SqliteOwnershipLedger
import az.petek.reporting.application.BuildFindingBundlesUseCase
import az.petek.reporting.application.BuildReportUseCase
import az.petek.reporting.application.CompareLooks
import az.petek.reporting.application.CompareRunsUseCase
import az.petek.reporting.application.ExportReportPdfUseCase
import az.petek.reporting.application.FinalizeRunUseCase
import az.petek.reporting.application.JoinReportsUseCase
import az.petek.reporting.application.ReportLayout
import az.petek.reporting.domain.ReportModel
import az.petek.reporting.domain.ReportWriter
import az.petek.reporting.domain.ThreeSourceJudge
import az.petek.reporting.domain.TraceSource
import az.petek.reporting.infrastructure.ComparisonHtmlWriter
import az.petek.reporting.infrastructure.ComparisonMarkdownWriter
import az.petek.reporting.infrastructure.CustomerSummaryWriter
import az.petek.reporting.infrastructure.HtmlReportWriter
import az.petek.reporting.infrastructure.ImageIoRasterCodec
import az.petek.reporting.infrastructure.JUnitReportWriter
import az.petek.reporting.infrastructure.JoinedReportHtmlWriter
import az.petek.reporting.infrastructure.JoinedReportMarkdownWriter
import az.petek.reporting.infrastructure.LogFileTraceSource
import az.petek.reporting.infrastructure.MarkdownReportWriter
import az.petek.reporting.infrastructure.SarifReportWriter
import az.petek.reporting.infrastructure.SelfContainedPdfPrinter
import az.petek.reporting.infrastructure.ShareableHtmlReportWriter
import az.petek.scenarios.application.ScenarioCatalog
import az.petek.scenarios.application.TriageOptions
import az.petek.scenarios.application.TriageResults
import az.petek.scenarios.application.TriageRunUseCase
import az.petek.scenarios.domain.ScenarioIdGenerator
import az.petek.scenarios.domain.ScenarioRepository
import az.petek.scenarios.domain.ScenarioValidator
import az.petek.scenarios.domain.SecretRedactor
import az.petek.scenarios.domain.TriageRepository
import az.petek.scenarios.domain.UuidV7ScenarioIdGenerator
import az.petek.scenarios.infrastructure.CampaignScenarioValidator
import az.petek.scenarios.infrastructure.FileSystemScenarioFiles
import az.petek.scenarios.infrastructure.SqliteScenarioRepository
import az.petek.scenarios.infrastructure.SqliteTriageRepository
import az.petek.verification.application.RecordingVerifyStepUseCase
import az.petek.verification.application.VerifyStepUseCase
import az.petek.verification.domain.DbProbe
import az.petek.verification.domain.DefaultAssertionEvaluator
import az.petek.verification.domain.SqlProbe
import az.petek.verification.domain.UnavailableSqlProbe
import az.petek.verification.infrastructure.JdbcDatabases
import az.petek.verification.infrastructure.JdbcSqlProbe
import com.github.ajalt.mordant.terminal.Terminal
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean

private val logger = KotlinLogging.logger {}

/**
 * The composition root: builds Pətək's object graph from a [PetekConfig] by hand (constructor injection, no DI
 * framework). Commands take what they need; every expensive or stateful part (database, HTTP clients, browser engine,
 * LLM provider, live board) is created on first use, so `petek plan` never starts a browser and `petek doctor` never
 * creates a database.
 *
 * Wiring decisions:
 * - one SQLite database and one [SqliteEvidenceStore] (recorder + query + runs) per process; the explorer's
 *   repository, the scenario catalog and triage live in the same database (a container built with
 *   [AppOverrides.database] shares its caller's instead of opening its own);
 * - explorations get their own browser engine ([explorerBrowserEngine]), so a run stopping its browsers never closes
 *   an exploration's pages;
 * - the LLM is `Metered(Retrying(ConcurrencyLimited(provider, slots)))`, the slots of [LlmProviders.mostSlots]: one covers one attempt,
 *   and metering counts one call per agent decision; the [usageMeter] is flushed into the evidence store per run by
 *   the [finalizer] ([UsageFlushingFinalizer]) before the report is written;
 * - the recorder handed to the agent loop and the run functions reports progress to the runner's watchdog;
 * - log lines of a run carry `run_id`/`agent_id` ([MdcDiagnosticContext]);
 * - the monitor is the live Mordant board on an interactive terminal (plus a log-file copy), else log lines.
 *
 * Not thread-safe for [close] racing with use; everything else may be used from any coroutine. [close] releases
 * what was created (monitor, browser engine, HTTP clients, LLM client, database), in reverse order of creation.
 */
class AppContainer(
    initial: PetekConfig,
    private val overrides: AppOverrides = AppOverrides(),
) : AutoCloseable {
    private val resources = Resources()

    /**
     * The configuration the container was built with; only [refresh] changes it, and only in what may change while a
     * panel runs: the sites' target profiles and the AI.
     */
    @Volatile
    var config: PetekConfig = initial
        private set

    /** Held while [refresh] or [refreshTargets] replaces [config]. */
    private val refreshing = Any()

    val clock: HarnessClock = overrides.clock ?: SystemHarnessClock()
    val ids: IdGenerator = UuidV7IdGenerator()

    /** One run at a time over this evidence store, across the panel, the CLI and MCP, in any process ([RunLock]). */
    val runLock: RunLock by lazy { RunLock(config.evidenceDir.resolve(RunLock.FILE_NAME)) { clock.now().wall } }
    val targetPolicy: TargetPolicy get() = config.targetPolicy
    val templateRenderer: TemplateRenderer = DefaultTemplateRenderer()
    val fieldSelector: JsonFieldSelector = DefaultJsonFieldSelector()

    // --- storage ------------------------------------------------------------------------------------------------

    val database: SqliteDatabase by lazy { overrides.database ?: resources.track(SqliteDatabase.open(config.dbPath)) }

    private val evidenceStore: SqliteEvidenceStore by lazy { SqliteEvidenceStore(database) }

    val runs: RunRepository by lazy { overrides.runsDecorator?.invoke(evidenceStore) ?: evidenceStore }
    val evidenceQuery: EvidenceQuery get() = evidenceStore
    val recorder: EvidenceRecorder by lazy { overrides.recorderDecorator?.invoke(evidenceStore) ?: evidenceStore }

    val artifacts: ArtifactStore by lazy { FileSystemArtifactStore(config.evidenceDir, ids) }

    /** The run folders of the evidence directory, for `petek storage`, `petek clean`, `petek keep` and the limits. */
    val evidenceFolders: EvidenceFolders by lazy { FileSystemEvidenceFolders(config.evidenceDir, runs) }

    val evidenceCleanup: EvidenceCleanup by lazy { EvidenceCleanup(evidenceFolders) { clock.now().wall } }

    // --- campaign and identities --------------------------------------------------------------------------------

    /** Loads and validates campaign files; `PETEK_TARGET` replaces the file's target. Blocking: call on `Dispatchers.IO`. */
    val campaigns: LoadCampaignUseCase by lazy {
        LoadCampaignUseCase(YamlCampaignSource(targetOverride = config.target), DefaultCampaignValidator(templateRenderer))
    }

    /** Names the campaign validator accepts in `run:` steps. */
    val knownRunFunctions: Set<String> get() = RunFunctions.NAMES

    val identityGenerator: IdentityRegistryGenerator by lazy {
        DefaultIdentityRegistryGenerator(
            AzerbaijaniNameCatalog,
            HmacPasswordDeriver(config.identitySecret.reveal().toByteArray(Charsets.UTF_8)),
        )
    }

    val identities: IdentityRepository by lazy {
        SqliteIdentityRepository(database).let { overrides.identitiesDecorator?.invoke(it) ?: it }
    }

    val planIdentities: PlanIdentitiesUseCase by lazy { PlanIdentitiesUseCase(identityGenerator, identities) }

    /**
     * What the testers of a campaign with [settings] are planned from, as the runner plans them: its quotas, the mail
     * domain and inbox, and the owner's accounts for its target that its `login` testers sign in with, without which a
     * registry with `login` testers cannot be built at all.
     */
    fun identitySpecFor(settings: CampaignSettings): IdentitySpec =
        IdentitySpecs.of(settings, config.mailDomain, config.mailInbox, ownAccountsFor(settings.target))

    /**
     * The testers a run of [campaign] will plan, generated ahead for what is said before it starts (the warnings of
     * `petek run` and of the panel, the panel's run plan); nothing is stored. Throws what the run's own planning would
     * ([az.petek.identity.domain.IdentityConflictException] for a registry that cannot be built).
     */
    fun previewIdentities(campaign: Campaign): List<Identity> =
        identityGenerator
            .generate(identitySpecFor(campaign.settings), RunTags.forPlan(campaign.sourceHash, campaign.settings.seed))
            .identities

    // --- target, mail, LLM, browser -----------------------------------------------------------------------------

    /** Where the target's test API answers the oracle's own questions: the contract's, or the profile's `test_api.paths`. */
    val oraclePaths: OraclePaths by lazy { OraclePaths.of(config.oraclePaths) }

    /** The `/test/...` API client; on `PETEK_TEST_API_URL` when the API is not on the target's origin. */
    val oracle: TargetOracle by lazy {
        resources.track(
            HttpTargetOracle(
                config.testApiBase,
                config.testToken.takeIf { config.oracle },
                paths = oraclePaths,
            ),
        )
    }

    /** Verification mail from Mailpit or from the target's test API, as `PETEK_MAIL_SOURCE` says. */
    val mailbox: Mailbox by lazy {
        when (config.mailSource) {
            MailSource.MAILPIT -> resources.track(MailpitMailbox(config.mailpitUrl))
            MailSource.TEST_API -> resources.track(TestApiMailbox(config.testApiBase, config.testToken))
            MailSource.IMAP -> resources.track(ImapMailbox(checkNotNull(config.imap)))
            MailSource.MANUAL -> ManualCodeMailbox(manualCodes)
        }
    }

    /** Codes the owner types into the panel when `PETEK_MAIL_SOURCE=manual` (Faza 10). */
    val manualCodes: ManualCodeDesk by lazy { ManualCodeDesk { clock.now().wall } }

    val verification: AwaitVerificationUseCase by lazy {
        val base = DefaultAwaitVerificationUseCase(mailbox, DefaultVerificationExtractor())
        if (config.mailSource == MailSource.MANUAL) PatientVerification(base) else base
    }

    /** Opt-in telemetry (ADR-0011): counters only, into a local file; [UsageSink.NONE] unless `PETEK_TELEMETRY=local`. */
    val telemetry: UsageSink by lazy {
        if (config.telemetry) resources.track(LocalFileUsageSink(config.telemetryFile, clock)) else UsageSink.NONE
    }

    /** LLM usage per agent since the last flush (see [finalizer]). */
    val usageMeter: UsageMeter by lazy { UsageMeter(telemetry) }

    private val llmProvider: SwitchableLlmClient by lazy {
        SwitchableLlmClient(overrides.llm ?: resources.track(LlmProviders.create(config)))
    }

    /**
     * Takes from [fresh], a configuration read again from its file, what may change while a panel runs (Faza 23): the
     * target profiles (a site added in the panel) and the AI (chosen on the setup screen), whose client is switched
     * for the next calls; calls in flight finish with the one they started with. Everything else stays as built.
     */
    fun refresh(fresh: PetekConfig) =
        synchronized(refreshing) {
            val before = config
            val next = before.copy(targets = fresh.targets).withAiOf(fresh)
            config = next
            if (overrides.llm == null && next.withAiOf(before) != next) llmProvider.switchTo(resources.track(LlmProviders.create(next)))
        }

    /** Takes only the target profiles of [fresh] (a site or an account added in the panel, Faza 23). */
    fun refreshTargets(fresh: PetekConfig) =
        synchronized(refreshing) {
            config = config.copy(targets = fresh.targets)
        }

    /** The client agents use: metered, retried and limited to [LlmProviders.mostSlots] calls in flight. */
    val llm: LlmClient by lazy {
        val slots =
            ConcurrencyLimitedLlmClient(
                llmProvider,
                config.llmConcurrency ?: PetekConfig.FIRST_LLM_SLOTS,
            ) { LlmProviders.mostSlots(config) }
        MeteredLlmClient(RetryingLlmClient(slots), usageMeter)
    }

    /**
     * A separate client for `petek doctor`: its own short timeout, no retries, no metering, so the check shows the
     * provider's own answer or error. The caller closes it when it is [AutoCloseable].
     */
    fun diagnosticLlm(): LlmClient = overrides.llm?.let(::NonClosing) ?: LlmProviders.create(config, LlmProviders.DOCTOR_CALL_TIMEOUT)

    /** `<binary> --version` of the configured CLI provider for `petek doctor`; null for an API provider or an override. */
    fun llmBinaryVersion(): String? {
        val binary = config.effectiveLlmBin ?: return null
        return if (overrides.llm == null && config.llmProvider in LlmProviders.CLI_PROVIDERS) CliVersion.of(binary) else null
    }

    private val ownsBrowserEngine = AtomicBoolean(false)

    /** One engine per process; commands start it per run and stop it in `finally`, [close] stops it once more. */
    val browserEngine: BrowserEngine by lazy { overrides.browser ?: PlaywrightBrowserEngine(clock).also { ownsBrowserEngine.set(true) } }

    fun browserConfig(headless: Boolean = config.browserHeadless): BrowserEngineConfig =
        BrowserEngineConfig(
            headless = headless,
            topology = config.browserTopology,
            ignoreTlsErrors = config.browserIgnoreTlsErrors,
            locale = config.browserLocale,
        )

    /** This machine's memory and cores: every run records its size next to the capacity they advise (`capacity`). */
    private val hostResources: HostResourceProbe by lazy { overrides.hostResources ?: SystemHostResourceProbe() }

    /** How many testers this machine is advised to carry at once with [browserConfig]'s browsers (`petek capacity`). */
    private suspend fun capacityAdvice(headless: Boolean): Int = capacity(headless).maxTesters

    /** How many testers this machine's memory carries at once: above it a run stops unless the owner allows it. */
    private suspend fun memoryCapacity(headless: Boolean): Int = capacity(headless).memoryBound.coerceAtLeast(1)

    /** What this machine carries with [headless] browsers, as every run measures it at its start. */
    suspend fun capacity(headless: Boolean = config.browserHeadless): CapacityRecommendation =
        RecommendCapacityUseCase(hostResources).execute(contextsPerBrowser = browserConfig(headless).contextsPerBrowser)

    /**
     * The look at the site under test before a run or an exploration opens a browser (rule 12): the site that was
     * given must answer, otherwise nothing is tested and the reason is reported.
     */
    val reachability: TargetReachability by lazy { overrides.reachability ?: HttpTargetReachability(resources.track(HttpProbe())) }

    /**
     * Whether Pətək may write to a site (ADR-0012): runs and the explorer's writing phases need the owner's proof, a file
     * or a DNS TXT record carrying a token derived from the identity secret; loopback and private addresses are exempt.
     */
    val ownership: SiteOwnership by lazy {
        overrides.ownership ?: SiteOwnership(
            tokens = HmacOwnershipTokens(config.identitySecret.reveal().toByteArray(Charsets.UTF_8)),
            // Opened on the first read or write, so a check that only inspects (petek doctor) creates no database.
            ledger = DeferredOwnershipLedger { SqliteOwnershipLedger(database) },
            probe = FirstFoundOwnershipProbe(resources.track(HttpProofFile()), DnsProofRecord()),
            locality = InetHostLocality(),
            clock = clock,
            openTesting = FirstFoundOpenTesting(resources.track(HttpOpenTestingFile()), resources.track(HttpOpenTestingList())),
        )
    }

    private val robots: suspend (URI) -> RobotsRules by lazy {
        overrides.robots ?: run {
            val http = resources.track(HttpProbe(bodyBytes = RobotsFile.MAX_BYTES))
            RobotsFile({ http.get(it) }, InetHostLocality())::rules
        }
    }

    /**
     * What is closed to testers on [target], a site open for testing ([RunOptions.closedPaths]): what its `robots.txt`
     * closes, and what lies outside the part [permission] opens.
     */
    suspend fun closedPaths(
        target: URI,
        permission: OpenTestingPermission,
    ): ClosedPaths {
        val rules = robots(target)
        return ClosedPaths { path -> !permission.covers(path) || !rules.allows(path) }
    }

    // --- agents, verification, orchestration, reporting ---------------------------------------------------------

    /** A slow AI answer is the provider's to bound, never the inactivity timeout's (see [InactivityWatchdog]). */
    private val watchdog = InactivityWatchdog(aiCallTimeout = LlmProviders.agentCallGuard(config))

    /** Evidence recorded by agents also proves they are alive (see [InactivityWatchdog]). */
    private val agentRecorder: EvidenceRecorder by lazy { ProgressTrackingRecorder(recorder, watchdog::progress) }

    /** The test files testers may attach (`PETEK_UPLOADS_DIR`, default `uploads`). */
    val uploads: UploadFiles by lazy { config.uploadsDir?.let(::UploadFolder) ?: UploadFiles.NONE }

    val runFunctions: RunFunctionRegistry by lazy {
        RunFunctions.standard(
            oracle,
            verification,
            agentRecorder,
            artifacts,
            clock,
            ids,
            RunFunctionSettings(uploads = uploads),
            hunter = agentLoop(suspects = true),
        )
    }

    /** The `do` loop; with [suspects] the one of a tester that looks for mistakes on its own (`suspicions`). */
    private fun agentLoop(suspects: Boolean): AgentLoop {
        val protocol = JsonDecisionProtocol(suspects)
        return DefaultAgentLoop(
            llm = llm,
            protocol = protocol,
            loopDetectorFactory = { RepeatedStateLoopDetector() },
            recorder = agentRecorder,
            artifacts = artifacts,
            verification = verification,
            oracle = oracle,
            prompts = PromptBuilder(protocol, language = config.language),
            resolver = PlaceholderResolver(),
            clock = clock,
            ids = ids,
            uploads = uploads,
            screenshots = config.screenshots,
            level = config.evidence,
            nearlyFull = NearlyFullDisk(evidenceFolders::freeBytes),
        )
    }

    val agents: TesterAgentFactory by lazy { DefaultTesterAgentFactory(agentLoop(suspects = false), runFunctions) }

    private val sqlProbe: SqlProbe by lazy { config.sqlUrl?.let { JdbcSqlProbe(it) } ?: UnavailableSqlProbe }

    private val dbProbe: DbProbe by lazy { JdbcDatabases(config.sqlUrl, config.sqlUrls) }

    val verifyStep: VerifyStepUseCase by lazy {
        RecordingVerifyStepUseCase(
            DefaultAssertionEvaluator(oracle, templateRenderer, fieldSelector, clock, sqlProbe, dbProbe),
            recorder,
            artifacts,
            ids,
        )
    }

    /** Judges a run once and (re)writes its Markdown and HTML report; also used by `petek report`. */
    val finalizeRun: FinalizeRunUseCase by lazy {
        FinalizeRunUseCase(
            runs = runs,
            query = evidenceQuery,
            recorder = recorder,
            artifacts = artifacts,
            judge = ThreeSourceJudge(ids),
            builder = BuildReportUseCase(runs, evidenceQuery, artifacts, IdentityAgentDirectory(identities)),
            writers =
                listOf(
                    MarkdownReportWriter(),
                    HtmlReportWriter(),
                    JUnitReportWriter(),
                    SarifReportWriter(),
                    // Named at write time: the panel may have switched the AI since the container was built.
                    object : ReportWriter {
                        override val fileName: String = SHARE_REPORT

                        override fun write(
                            model: ReportModel,
                            directory: Path,
                        ): Path = ShareableHtmlReportWriter(config.llmProvider.value, config.llmModelLabel).write(model, directory)
                    },
                    CustomerSummaryWriter(english = config.language.value.startsWith("en", ignoreCase = true)),
                ),
        )
    }

    /**
     * `share.html` again with every screenshot of the run inside it (`petek report --share-full`), where the run's own
     * carries only the pictures of what went wrong. Returns the file.
     */
    suspend fun writeFullShare(runId: RunId): Path {
        val model = BuildReportUseCase(runs, evidenceQuery, artifacts, IdentityAgentDirectory(identities)).build(runId)
        val directory = ReportLayout.directory(artifacts, runId)
        return withContext(Dispatchers.IO) {
            ShareableHtmlReportWriter(config.llmProvider.value, config.llmModelLabel, allImages = true).write(model, directory)
        }
    }

    /**
     * The report as a PDF (Faza 12; the owner's decision of 2026-09-30), printed when asked for (the panel's
     * "PDF yüklə", `petek report --pdf`) from the single-file `share.html`, with every screenshot inside it, by
     * Chromium's own print; no new library.
     */
    val reportPdf: ExportReportPdfUseCase by lazy {
        val printer = overrides.pdfPrinter ?: PlaywrightPdfPrinter()
        ExportReportPdfUseCase(artifacts, SelfContainedPdfPrinter { html, pdf -> printer.print(html, pdf) }, SHARE_REPORT)
    }

    /** Runs of several evidence folders in one report: `petek report <run> --with <folder>`. */
    val joinReports: JoinReportsUseCase by lazy { JoinReportsUseCase(listOf(JoinedReportHtmlWriter(), JoinedReportMarkdownWriter())) }

    /**
     * A run against an earlier run of the same scenario (the regression baseline, Faza 14; the owner put it first on
     * 2026-09-30): `petek compare`, the panel and MCP `compare_runs`; written as `compare-<baseline run>.html` and `.md`.
     */
    val compareRuns: CompareRunsUseCase by lazy {
        CompareRunsUseCase(
            runs,
            evidenceQuery,
            artifacts,
            listOf(ComparisonHtmlWriter(), ComparisonMarkdownWriter()),
            // How the pages look, pixel by pixel with the JDK's own PNG codec (docs/adr/0014).
            looks = CompareLooks(artifacts, ImageIoRasterCodec()),
        )
    }

    /** What the runner calls after each run: flush LLM usage, then judge and write the report. */
    val finalizer: RunFinalizer by lazy {
        UsageFlushingFinalizer(usageMeter, recorder, RunFinalizer { runId -> finalizeRun.finalize(runId) })
    }

    /** Root-cause bundles of a run's findings (Faza 11): `petek findings`, the panel and MCP `get_finding_bundle`. */
    val findingBundles: BuildFindingBundlesUseCase by lazy {
        val known = listOfNotNull(config.testToken, config.llmApiKey, config.identitySecret).map { it.reveal() }
        val traces = config.traceLog?.let { LogFileTraceSource(it, secrets = known) } ?: TraceSource.NONE
        BuildFindingBundlesUseCase(runs, evidenceQuery, artifacts, traces = traces)
    }

    val monitor: MonitorView by lazy { overrides.monitor ?: defaultMonitor() }

    /**
     * The owner's accounts for [site] that `login` testers may take (Faza 18): its profile's accounts with an e-mail and
     * a password, except the explorer's own (role `explorer`), which is never given to a tester (Faza 17). The runner
     * plans its testers with them, and so does every preview of its registry ([identitySpecFor]).
     */
    private fun ownAccountsFor(site: URI): List<GivenAccount> =
        config
            .profileFor(site)
            ?.accounts
            .orEmpty()
            .filter { it.role != EXPLORER_ROLE }
            .mapNotNull { account ->
                val role = Role.fromKey(account.role) ?: return@mapNotNull null
                val email = account.email ?: return@mapNotNull null
                val password = account.password ?: return@mapNotNull null
                GivenAccount(role, email, password, account.name)
            }

    /**
     * The passwords of the owner's accounts in every target profile: a `login` tester's password is one of them, and
     * lives there only, never in the identity table ([az.petek.identity.domain.Identity.asStored]).
     */
    private fun ownerPasswords(): List<Secret> = config.targets.flatMap { it.accounts }.mapNotNull { it.password }

    /** A runner for one `petek run`; [headless] false shows the browsers (`--headful`). */
    fun campaignRunner(headless: Boolean = config.browserHeadless): CampaignRunner =
        CountingCampaignRunner(defaultCampaignRunner(headless), telemetry, config.llmProvider.value)

    private fun defaultCampaignRunner(headless: Boolean): CampaignRunner =
        DefaultCampaignRunner(
            identityGenerator = identityGenerator,
            identities = identities,
            runs = runs,
            recorder = recorder,
            artifacts = artifacts,
            browser = browserEngine,
            browserConfig = browserConfig(headless),
            agents = agents,
            verify = verifyStep,
            oracle = oracle,
            fields = fieldSelector,
            renderer = templateRenderer,
            actors = DefaultActorResolver(),
            monitor = monitor,
            finalizer = finalizer,
            clock = clock,
            ids = ids,
            settings =
                RunnerSettings(
                    mailDomain = config.mailDomain,
                    storageRoot = config.evidenceDir.resolve(STORAGE_STATE_DIRECTORY),
                    mailbox = config.mailInbox,
                    correlationHeader = config.correlationHeader,
                    accounts = { site -> ownAccountsFor(site) },
                    proxies = config.proxies,
                    allowedHosts = { site ->
                        config.allowedHosts +
                            config
                                .profileFor(site)
                                ?.spec
                                ?.allowedHosts
                                .orEmpty()
                    },
                    productionHosts = { site ->
                        config.productionHosts +
                            config
                                .profileFor(site)
                                ?.spec
                                ?.productionHosts
                                .orEmpty()
                    },
                    // Every run, from the CLI, the panel or MCP, says how its size stands to this machine's capacity.
                    capacityAdvice = { capacityAdvice(headless) },
                    // Every run stops before a browser opens when more testers would be live than memory carries.
                    memoryCapacity = { memoryCapacity(headless) },
                ),
            sharedStateFactory = ::InMemorySharedRunState,
            watchdog = watchdog,
            diagnostics = MdcDiagnosticContext,
            spentUsd = { usageMeter.total().costUsd },
            localCommands = ProcessLocalCommands(),
        )

    fun repeatRunner(runner: CampaignRunner): RepeatRunner = DefaultRepeatRunner(runner, ids)

    val teardown: TeardownUseCase by lazy { OracleTeardownUseCase(runs, oracle) }

    // --- explorer (docs/PLAN.md Faza 6) ---------------------------------------------------------------------------

    /** Explorations with their site model versions, findings, events, artifacts and drafts, in the shared database. */
    val explorations: ExplorationRepository by lazy { SqliteExplorationRepository(database) }

    private val ownsExplorerEngine = AtomicBoolean(false)

    /**
     * The explorer's own browser engine, separate from the runs' [browserEngine]: a run stops its engine when it ends,
     * which must never close the pages of an exploration going on at the same time (and vice versa).
     */
    val explorerBrowserEngine: BrowserEngine by lazy {
        overrides.explorerBrowser ?: overrides.browser ?: PlaywrightBrowserEngine(clock).also { ownsExplorerEngine.set(true) }
    }

    /** Campaign drafts from site models, validated exactly like `petek run` validates a campaign file. */
    fun scenarioGenerator(settings: ScenarioSettings = ScenarioSettings()): GenerateScenarioUseCase =
        GenerateScenarioUseCase(
            DefaultCampaignValidator(templateRenderer),
            templateRenderer,
            knownRunFunctions,
            explorations,
            clock,
            ids,
            settings,
        )

    val compareExplorations: CompareExplorationsUseCase by lazy { CompareExplorationsUseCase(explorations) }

    // --- scenario catalog and triage (docs/PLAN.md Faza 7) --------------------------------------------------------

    /** Checks scenario text with the same loader (`PETEK_TARGET` override) and validator as `petek run`. */
    val scenarioValidator: ScenarioValidator by lazy {
        CampaignScenarioValidator(
            YamlCampaignSource(targetOverride = config.target),
            DefaultCampaignValidator(templateRenderer),
            knownRunFunctions,
            config.evidenceDir.resolve(SCENARIO_CHECK_DIRECTORY),
        )
    }

    private val scenarioVersions: ScenarioRepository by lazy { SqliteScenarioRepository(database) }

    private val triageStore: TriageRepository by lazy { SqliteTriageRepository(database) }

    private val scenarioIds: ScenarioIdGenerator = UuidV7ScenarioIdGenerator()

    val scenarioCatalog: ScenarioCatalog by lazy {
        ScenarioCatalog(scenarioVersions, scenarioValidator, FileSystemScenarioFiles(), clock, scenarioIds)
    }

    /**
     * Triage of finished runs. Evidence shown to the model is redacted with every configured secret (the test token,
     * the AI key, the identity secret and the passwords of the owner's accounts in the target profiles, which the stored
     * identities never hold) plus [secrets] (the triaged run's generated test passwords, which only its stored
     * identities know): nothing secret reaches the LLM (rule 10). The owner's passwords are the profiles' as they are
     * now: one changed or removed since the triaged run is not masked here; the run's own redaction as it recorded is
     * what kept it out of the evidence (R04).
     */
    fun triage(secrets: Collection<Secret> = emptyList()): TriageRunUseCase =
        TriageRunUseCase(
            llm = llm,
            evidence = evidenceQuery,
            runs = runs,
            scenarios = scenarioVersions,
            triage = triageStore,
            validator = scenarioValidator,
            clock = clock,
            ids = scenarioIds,
            redactor =
                SecretRedactor(listOfNotNull(config.testToken, config.llmApiKey, config.identitySecret) + ownerPasswords() + secrets),
            options = TriageOptions(language = config.language),
        )

    val triageResults: TriageResults by lazy { TriageResults(triageStore) }

    /**
     * Ends the live board (it draws its final frame) so the terminal can be written to again. Call it after the last
     * run of a command: the board does not draw again afterwards. Safe to call when no board was ever shown.
     */
    fun closeMonitor() {
        resources.closeMonitors()
    }

    override fun close() {
        if (!resources.beginClose()) return
        resources.closeMonitors()
        if (ownsBrowserEngine.get()) {
            runCatching { runBlocking { browserEngine.stop() } }.onFailure { logger.warn(it) { "the browser engine did not stop cleanly" } }
        }
        if (ownsExplorerEngine.get()) {
            runCatching { runBlocking { explorerBrowserEngine.stop() } }
                .onFailure { logger.warn(it) { "the explorer's browser engine did not stop cleanly" } }
        }
        resources.closeAll()
    }

    private fun defaultMonitor(): MonitorView {
        val terminal = Terminal()
        if (!terminal.terminalInfo.outputInteractive) return LoggingMonitorView()
        val board = resources.trackMonitor(MordantMonitorView(terminal))
        return CompositeMonitorView(listOf(board, LoggingMonitorView(KotlinLogging.logger(BOARD_LOGGER))))
    }

    /** An overriding client belongs to the caller: callers may close what [diagnosticLlm] returns without harm. */
    private class NonClosing(
        delegate: LlmClient,
    ) : LlmClient by delegate

    /** Everything the container created and must release, in creation order. */
    private class Resources {
        private val lock = Any()
        private val created = mutableListOf<AutoCloseable>()
        private val monitors = mutableListOf<AutoCloseable>()
        private var closing = false

        fun <T> track(resource: T): T {
            if (resource is AutoCloseable) synchronized(lock) { created += resource }
            return resource
        }

        fun <T : AutoCloseable> trackMonitor(monitor: T): T {
            synchronized(lock) { monitors += monitor }
            return monitor
        }

        fun beginClose(): Boolean =
            synchronized(lock) {
                if (closing) return false
                closing = true
                true
            }

        fun closeMonitors() {
            val open = synchronized(lock) { monitors.toList().also { monitors.clear() } }
            open.forEach { closeQuietly(it) }
        }

        fun closeAll() {
            val open = synchronized(lock) { created.asReversed().toList().also { created.clear() } }
            open.forEach { closeQuietly(it) }
        }

        private fun closeQuietly(resource: AutoCloseable) {
            try {
                resource.close()
            } catch (e: Exception) {
                logger.warn(e) { "${resource::class.simpleName} did not close cleanly" }
            }
        }
    }

    companion object {
        /** The role of the explorer's own account in a target profile; never given to a tester (Faza 17). */
        const val EXPLORER_ROLE = "explorer"

        /** Per-agent browser storage state: `<evidence>/storage_state/<run>/<agent>.json`. */
        const val STORAGE_STATE_DIRECTORY = "storage_state"

        /** Logger of the board's log-file copy; `logback.xml` sends it to the file only. */
        const val BOARD_LOGGER = "az.petek.board"

        /** Where scenario texts are written briefly to be loaded and checked: `<evidence>/scenario-checks/`. */
        const val SCENARIO_CHECK_DIRECTORY = "scenario-checks"

        /** The single-file report to share (`ShareableHtmlReportWriter`'s own file name). */
        private const val SHARE_REPORT = "share.html"
    }
}
