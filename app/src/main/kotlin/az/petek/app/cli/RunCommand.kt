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

package az.petek.app.cli

import az.petek.app.campaign.CoverageWarnings
import az.petek.app.campaign.UploadWarnings
import az.petek.app.config.MailSource
import az.petek.app.config.PetekConfig
import az.petek.app.di.AppContainer
import az.petek.app.runs.DiskGuard
import az.petek.app.runs.EvidenceCleanup
import az.petek.app.runs.MachineLimitException
import az.petek.campaign.domain.Campaign
import az.petek.campaign.domain.CampaignValidationException
import az.petek.campaign.domain.DefaultCampaignValidator
import az.petek.campaign.domain.OpenSiteRun
import az.petek.campaign.domain.Suite
import az.petek.campaign.domain.SuiteScenario
import az.petek.campaign.domain.ValidationIssue
import az.petek.campaign.domain.VisitorRun
import az.petek.campaign.domain.apiOriginInUse
import az.petek.campaign.infrastructure.YamlSuiteSource
import az.petek.capacity.application.RecommendCapacityUseCase
import az.petek.evidence.domain.ReleaseNames
import az.petek.identity.domain.Identity
import az.petek.orchestration.domain.ClosedPaths
import az.petek.orchestration.domain.DefaultActorResolver
import az.petek.orchestration.domain.NotedIssue
import az.petek.orchestration.domain.RunOptions
import az.petek.orchestration.domain.RunOutcome
import az.petek.orchestration.domain.RunSummary
import az.petek.orchestration.domain.Waves
import az.petek.ownership.domain.OpenTestingPermission
import az.petek.ownership.domain.OwnershipRequiredException
import az.petek.ownership.domain.OwnershipStatus
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.options.check
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.int
import com.github.ajalt.clikt.parameters.types.path
import com.github.ajalt.clikt.parameters.types.restrictTo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Locale

/**
 * `petek run <campaign.yaml>`: one run (or `--repeat N` runs as one stability group) end to end, then the summary and
 * the report path. Exit code 0 when every run PASSED, 1 when one FAILED, 2 when one was ABORTED or nothing could
 * start (configuration, refused target, invalid campaign), 3 when a run did not pass only because some of its checks
 * could not be decided (nothing failed), 4 when this machine could not carry a run and no other run failed.
 */
class RunCommand : PetekSubcommand("run") {
    private val file by argument("campaign", help = "campaign YAML file, e.g. docs/examples/company-portal.yaml").path()
    private val from by option(
        "--from",
        help = "start a suite at this scenario (its file name), e.g. where an earlier run of the suite stopped",
        metavar = "SCENARIO",
    )
    private val repeat by option("--repeat", help = "run the campaign N times and report stability").int().restrictTo(min = 1).default(1)
    private val keepData by option(
        "--keep-data",
        help = "keep the test company on the target (debugging); PETEK_KEEP_DATA=true keeps it always",
    ).flag()
    private val release by option(
        "--release",
        help = "the site's release this run tests, e.g. v1.4.2; petek compare --baseline <release> compares with it",
    ).check(
        "a release is 1-${ReleaseNames.MAX} letters, digits and . _ - +, and neither '${ReleaseNames.PREVIOUS}' nor a run id (run_...)",
    ) { ReleaseNames.isValid(it.trim()) }
    private val headful by option("--headful", help = "show the browser windows").flag()
    private val overCapacity by option(
        "--over-capacity",
        help =
            "start even with more testers at once than this machine is advised to carry (petek capacity); " +
                "PETEK_OVER_CAPACITY=true allows it always",
    ).flag()
    private val swapAccounts by option(
        "--swap-accounts",
        help = "after the main steps, let the testers that finished hand their accounts on and run the main steps again",
    ).flag()
    private val ci by option(
        "--ci",
        help =
            "CI mode: never interactive, print the JUnit XML, SARIF and HTML report paths, and add the Markdown report to " +
                "the GitHub Actions job summary when GITHUB_STEP_SUMMARY is set",
    ).flag()
    private val agents by option(
        "--testers",
        "--agents",
        help = "use N testers instead of the campaign's count, fewer or more (1 admin, role and registration ratios kept)",
        metavar = "N",
    ).int().restrictTo(min = 1)

    override fun help(context: Context): String = "Run a campaign with its tester agents and write the report."

    /**
     * Nothing a run command fails with is a test finding: a run that could not start counts as aborted, one this machine
     * has no room for as [ExitCodes.MACHINE_LIMIT].
     */
    override fun exitCodeFor(error: Exception): Int =
        if (error is MachineLimitException) ExitCodes.MACHINE_LIMIT else ExitCodes.CONFIG_OR_ABORTED

    override suspend fun execute(): Int =
        withContainer { container ->
            val path = session.resolve(file)
            if (YamlSuiteSource.isSuite(path)) {
                val suite = withContext(Dispatchers.IO) { YamlSuiteSource().load(path) }
                val first = from?.let { firstOf(suite, it) } ?: 0
                val scenarios = suite.scenarios.drop(first)
                // Every file before the first run: a mistake in the last one must not show only hours later.
                ScenarioLoader(container, agents).checkAll(scenarios)
                if (!json) {
                    val start = if (first > 0) ", from ${scenarios.first().file.fileName}" else ""
                    echo("Suite '${suite.name}': ${scenarios.size} scenarios, in order$start.")
                }
                runSuite(container, suite, first)
            } else {
                val misplaced = ValidationIssue(null, "--from is for a suite file (suite.yaml)")
                if (from != null) throw CampaignValidationException(listOf(misplaced))
                val summaries = locked(container) { runOne(container, container.config, SuiteScenario(path, path.fileName.toString())) }
                if (json) {
                    emitJson(buildJsonObject { putRuns(summaries, exitCodeOf(summaries)) })
                } else {
                    summaries.forEach { printSummary(it, container.config.logDirectory.resolve(LOG_FILE)) }
                }
                if (ci) ciOutputs(summaries)
                evidenceLimits(container)
                exitCodeOf(summaries)
            }
        }

    /** The place of the scenario `--from` names, by its file name with or without the extension. */
    private fun firstOf(
        suite: Suite,
        name: String,
    ): Int {
        val wanted = name.trim()
        val index = suite.scenarios.indexOfFirst { it.file.fileName.toString() == wanted || it.name == wanted }
        if (index >= 0) return index
        val known = suite.scenarios.joinToString { it.file.fileName.toString() }
        throw CampaignValidationException(listOf(ValidationIssue(null, "--from '$wanted' is not a scenario of the suite ($known)")))
    }

    private suspend fun <T> locked(
        container: AppContainer,
        block: suspend () -> T,
    ): T {
        val held = container.runLock.acquire("petek run")
        return try {
            block()
        } finally {
            held.close()
            container.closeMonitor()
        }
    }

    /**
     * The suite's scenarios from [first] on. It stops at an aborted run and at a scenario that cannot start (the site is
     * down, a file broken meanwhile); what ran before is reported all the same, and the report names every scenario,
     * those never reached too.
     */
    private suspend fun runSuite(
        container: AppContainer,
        suite: Suite,
        first: Int,
    ): Int {
        val config = container.config
        val ran = LinkedHashMap<Int, List<RunSummary>>()
        var stoppedAt: Int? = null
        var error: Exception? = null
        lateinit var report: Path
        locked(container) {
            // Inside the lock: a suite refused because another run holds it must not overwrite that run's report.
            try {
                for (index in first until suite.scenarios.size) {
                    try {
                        ran[index] = runOne(container, config, suite.scenarios[index])
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e
                    }
                    if (error != null || ran.getValue(index).any { it.outcome == RunOutcome.ABORTED }) {
                        stoppedAt = index
                        break
                    }
                }
            } finally {
                report = SuiteReport.write(config.evidenceDir, suite.name, sections(suite, first, ran, stoppedAt, error))
            }
        }
        val summaries = ran.values.flatten()
        val exitCode =
            when (val stop = error) {
                null -> exitCodeOf(summaries)
                is MachineLimitException -> exitCodeOf(summaries, machineLimit = true)
                else -> exitCodeFor(stop)
            }
        val stopped =
            stoppedAt?.let {
                suite.scenarios[it]
                    .file.fileName
                    .toString()
            }
        val reason = error?.let { "$stopped: ${it.message ?: it::class.simpleName}" }
        if (json) {
            emitJson(
                buildJsonObject {
                    putRuns(summaries, exitCode)
                    put("suiteReport", report.toAbsolutePath().toString())
                    stopped?.let { put("stoppedAt", it) }
                    reason?.let { put("error", it) }
                },
            )
        } else {
            summaries.forEach { printSummary(it, config.logDirectory.resolve(LOG_FILE)) }
            echo("Suite report: $report")
        }
        reason?.let { echo("Error: $it", err = true) }
        stopped?.let { echo("The suite stopped at $it; go on from there with: petek run $file --from $it", err = true) }
        if (ci) ciOutputs(summaries)
        evidenceLimits(container)
        return exitCode
    }

    /**
     * After the runs: the evidence limits the owner set (`PETEK_KEEP_*`, `PETEK_EVIDENCE_MAX_GB`) delete the run folders
     * past them; with none set, a large evidence directory or a nearly full disk is only pointed out. Never fails the run.
     */
    private suspend fun evidenceLimits(container: AppContainer) {
        try {
            val policy = container.config.retention
            if (!policy.isOff) {
                val deleted = container.evidenceCleanup.let { it.apply(it.plan(policy)) }
                if (deleted.isNotEmpty() && !json) {
                    echo(
                        "Evidence limits: deleted ${deleted.size} run folder(s), ${EvidenceCleanup.size(deleted.sumOf { it.run.bytes })} " +
                            "(petek storage shows the rest).",
                    )
                }
                return
            }
            val folders = container.evidenceFolders
            val (total, free) = withContext(Dispatchers.IO) { folders.totalBytes() to folders.freeBytes() }
            if (total > LARGE_EVIDENCE || free < LOW_DISK) {
                echo(
                    "Warning: the evidence takes ${EvidenceCleanup.size(total)} and ${EvidenceCleanup.size(free)} is free on this disk; " +
                        "petek storage shows the biggest runs, petek clean frees space, and PETEK_KEEP_DAYS / PETEK_EVIDENCE_MAX_GB " +
                        "do it after every run.",
                    err = true,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            echo("Warning: the evidence limits could not be checked: ${e.message}", err = true)
        }
    }

    private fun sections(
        suite: Suite,
        first: Int,
        ran: Map<Int, List<RunSummary>>,
        stoppedAt: Int?,
        error: Exception?,
    ): List<SuiteReport.Section> =
        suite.scenarios.flatMapIndexed { index, scenario ->
            val name = scenario.file.fileName.toString()
            ran[index]?.map { summary ->
                SuiteReport.Section(
                    name,
                    summary.outcome.name,
                    summary.reportDirectory?.let { Path.of(it).resolve(HTML_REPORT).toString() },
                )
            } ?: listOf(
                SuiteReport.Section(
                    name,
                    when {
                        index < first -> "NOT RUN: left out by --from"
                        index == stoppedAt && error != null -> "NOT RUN: ${error.message ?: error::class.simpleName}"
                        else -> "NOT RUN: the suite stopped before it"
                    },
                    null,
                ),
            )
        }

    private suspend fun runOne(
        container: AppContainer,
        config: PetekConfig,
        scenario: SuiteScenario,
    ): List<RunSummary> {
        TargetGuard.requireAllowed(config.targetPolicy, config.target)
        val asked = ScenarioLoader(container, agents).load(scenario)
        TargetGuard.requireAllowed(config.targetPolicy, asked.settings.target)
        // The site that was given must answer before a single tester starts (rule 12): a site that is down or
        // blocked is reported as such, never tested against something else.
        container.reachability.require(asked.settings.target)
        // A run signs up and writes: only on a site whose owner proved it is theirs (ADR-0012), or a local one. A
        // visitor run only looks, with as many visitors as the owner chose, and needs no proof.
        val ownership = container.ownership.check(asked.settings.target)
        val open = (ownership as? OwnershipStatus.OpenForTesting)?.permission
        val campaign = if (open == null) asked else onOpenSite(container, scenario, asked, open)
        if (ownership is OwnershipStatus.Unverified) {
            val problems = VisitorRun.problems(campaign)
            if (problems.isNotEmpty()) throw OwnershipRequiredException(ownership, notAVisitorRun(problems))
            if (!json) {
                echo(
                    "${ownership.host} has not proved its ownership, so '${campaign.settings.name}' runs as a visitor run: " +
                        "${campaign.settings.testers} visitor(s) that only read; nothing is sent to the site.",
                )
            }
            // Separate IPs only for the owner's own site (Faza 21): nobody spreads load over many addresses elsewhere.
            if (config.proxies.isNotEmpty()) {
                echo("Warning: PETEK_PROXIES is not used here: every visitor goes out from this machine's IP.", err = true)
            }
        }
        // The site's API on its own host (a full api_prefix, 2026-09-30) is checked like the target: allowed, and
        // proved as the owner's, so no one's verified site can point Pətək's checks at somebody else's server.
        campaign.apiOriginInUse?.let { api ->
            TargetGuard.requireAllowed(config.targetPolicy, api)
            val apiOwnership = container.ownership.check(api)
            if (apiOwnership is OwnershipStatus.Unverified) {
                throw OwnershipRequiredException(
                    apiOwnership,
                    "Its http_status checks call the site's API at ${apiOwnership.host} (target_profile.api_prefix), " +
                        "so that host proves its ownership too.",
                )
            }
        }
        if (swapAccounts && campaign.settings.waveSize != null) {
            echo("Warning: --swap-accounts is not done in a campaign with campaign.wave_size; the run says so too.", err = true)
        }
        // The registry the run will plan, with the owner's accounts its `login` testers sign in with.
        val identities = container.previewIdentities(campaign)
        // Steps nobody would perform, waits and races the waves break: said on every run, scaled or not.
        CoverageWarnings.of(campaign, identities, testers = agents).forEach { echo("Warning: $it", err = true) }
        warnAboutCapacity(campaign, identities, container, allowsOverCapacity(config))
        checkDisk(campaign, container, allowsOverCapacity(config))
        // Every tester's code typed by hand is for the explorer's few sessions, not for a swarm (R07).
        if (config.mailSource == MailSource.MANUAL && campaign.settings.testers > MANUAL_MAIL_TESTERS) {
            echo(
                "Warning: PETEK_MAIL_SOURCE=manual: you type every tester's e-mail code in the panel, " +
                    "${campaign.settings.testers} of them; a test inbox (mailpit, test-api or imap) suits a swarm.",
                err = true,
            )
        }
        // Valid, but likely not what was meant (Faza 24.15); never blocks the run.
        DefaultCampaignValidator(container.templateRenderer).warnings(campaign).forEach { echo("Warning: $it", err = true) }
        UploadWarnings.of(campaign, container.uploads).forEach { echo("Warning: $it", err = true) }
        val runner = container.campaignRunner(headless = config.browserHeadless && !headful)
        val keepsData = keepData || config.keepData
        if (!json) {
            echo(
                "Running '${campaign.settings.name}' with ${campaign.settings.testers} agents against ${config.targetLabel}" +
                    (if (repeat > 1) ", $repeat times" else "") + (if (keepsData) ", keeping the test data" else "") + ".",
            )
        }
        val options =
            RunOptions(
                keepData = keepsData,
                swapAccounts = swapAccounts,
                ownSite = ownership is OwnershipStatus.Exempt || ownership is OwnershipStatus.Verified,
                openTesting = open?.statement?.toString(),
                closedPaths = open?.let { container.closedPaths(campaign.settings.target, it) } ?: ClosedPaths.NONE,
                release = release?.trim()?.takeIf { it.isNotEmpty() },
                overCapacity = allowsOverCapacity(config),
                campaignDirectory = scenario.file.parent,
            )
        return if (repeat == 1) {
            listOf(runner.run(campaign, options))
        } else {
            container.repeatRunner(runner).repeat(campaign, repeat, options)
        }
    }

    /** [asked] as it may run on somebody else's site that is open for testing ([OpenSiteRun]), with the owner told so. */
    private suspend fun onOpenSite(
        container: AppContainer,
        scenario: SuiteScenario,
        asked: Campaign,
        permission: OpenTestingPermission,
    ): Campaign {
        val fitting =
            if (OpenSiteRun.hasTooManyTesters(asked)) {
                try {
                    ScenarioLoader(container, OpenSiteRun.MAX_TESTERS).load(scenario)
                } catch (e: CampaignValidationException) {
                    val why =
                        "${permission.host} is not yours, only open for testing, so at most ${OpenSiteRun.MAX_TESTERS} testers may be there at once"
                    throw CampaignValidationException(e.issues + ValidationIssue(null, why))
                }
            } else {
                asked
            }
        echo(
            "Warning: ${permission.host} is not proved to be yours; it is there for anyone to test (${permission.statement}). " +
                "The full test runs with ${fitting.settings.testers} tester(s) (at most ${OpenSiteRun.MAX_TESTERS} at once there), " +
                "without proxies and without the pages its robots.txt closes.",
            err = true,
        )
        return fitting
    }

    /** What could have started without the proof, and why this campaign did not qualify. */
    private fun notAVisitorRun(problems: List<String>): String =
        "Without the proof only a visitor run may start: any number of testers, all of them visitors (tenant: none, " +
            "registration guest), `run` steps that only read (${VisitorRun.READ_ONLY_FUNCTIONS.sorted().joinToString()}) " +
            "and no `do` step. This campaign is not one: ${problems.joinToString("; ")}."

    private fun allowsOverCapacity(config: PetekConfig): Boolean = overCapacity || config.overCapacity

    /**
     * More testers live at once than this machine is advised to carry (`petek capacity`), said before the run starts.
     * The runner stops such a run before a browser opens unless the owner allows it (2026-12-07; until then it was
     * advice only).
     */
    private suspend fun warnAboutCapacity(
        campaign: Campaign,
        identities: List<Identity>,
        container: AppContainer,
        allowed: Boolean,
    ) {
        val live = Waves.plan(campaign, identities, DefaultActorResolver())?.maxLive ?: campaign.settings.testers
        val advice =
            RecommendCapacityUseCase(
                session.runtime.hostResources,
            ).execute(contextsPerBrowser = container.browserConfig().contextsPerBrowser)
        if (live <= advice.maxTesters) return
        val memory = advice.memoryBound.coerceAtLeast(1)
        val outcome =
            when {
                live <= memory -> {
                    "the run goes on, but may slow down (petek capacity)."
                }

                allowed -> {
                    "more than its memory carries ($memory); the run goes on as allowed, but may run out of memory (petek capacity)."
                }

                else -> {
                    "more than its memory carries ($memory), so the run stops before a browser opens. Set campaign.wave_size, " +
                        "use --testers, or allow it with --over-capacity (petek capacity)."
                }
            }
        echo(
            "Warning: $live testers live at once is more than this machine is advised to carry (${advice.maxTesters}, " +
                "limited by ${advice.limitingFactor.name.lowercase()}); $outcome",
            err = true,
        )
    }

    /** The run's evidence against the free disk ([DiskGuard]): said before the run, and stopped when it cannot fit. */
    private suspend fun checkDisk(
        campaign: Campaign,
        container: AppContainer,
        allowed: Boolean,
    ) {
        val need =
            DiskGuard.estimate(
                testers = campaign.settings.testers,
                scenarioSteps = campaign.setup.size + campaign.steps.size,
                maxDecisions = campaign.settings.budget.maxStepsPerAgent,
                level = container.config.evidence,
                repeat = repeat,
            )
        val free = withContext(Dispatchers.IO) { container.evidenceFolders.freeBytes() }
        val advice = DiskGuard.advise(free, need, allowed)
        if (advice.stop) throw MachineLimitException(advice.message ?: "Not enough disk for the run's evidence.")
        advice.message?.let { echo("Warning: $it", err = true) }
    }

    private fun printSummary(
        summary: RunSummary,
        logFile: Path,
    ) {
        echo(
            "Run ${summary.runId}: ${summary.outcome} in ${seconds(summary.durationMs)} " +
                "(steps passed ${summary.stepsPassed}, failed ${summary.stepsFailed}; assertions failed ${summary.assertionsFailed}" +
                (if (summary.assertionsInconclusive > 0) ", inconclusive ${summary.assertionsInconclusive}" else "") +
                (if (summary.knownIssues.isNotEmpty()) ", known issues ${summary.knownIssues.size}" else "") + "; " +
                "failed agents ${summary.failedAgents})",
        )
        summary.abort?.let { echo("  Stopped: ${it.reason}") }
        summary.knownIssues.forEach { echo("  Known issue ${it.id} still shows (step '${it.scenarioStep}').") }
        summary.fixedKnownIssues.forEach {
            echo("  Known issue ${it.id} no longer shows (step '${it.scenarioStep}'): remove its known_issue note from the scenario.")
        }
        val report = summary.reportDirectory
        if (report == null) {
            echo("  No report was written; the reason is in $logFile.", err = true)
        } else {
            echo("  Report: ${Path.of(report).resolve(HTML_REPORT)}")
        }
    }

    /** `--ci`: the machine-readable reports of every run, and the job summary on GitHub Actions. */
    private fun ciOutputs(summaries: List<RunSummary>) {
        val directories = summaries.mapNotNull { it.reportDirectory?.let(Path::of) }
        if (!json) {
            directories.forEach { directory ->
                echo("  JUnit XML: ${directory.resolve(JUNIT_REPORT)}")
                echo("  SARIF: ${directory.resolve(SARIF_REPORT)}")
            }
        }
        val stepSummary = session.runtime.environment()[GITHUB_STEP_SUMMARY]?.takeIf { it.isNotBlank() } ?: return
        directories
            .map { it.resolve(MARKDOWN_REPORT) }
            .filter { Files.isRegularFile(it) }
            .forEach { report ->
                Files.writeString(
                    Path.of(stepSummary),
                    Files.readString(report) + "\n",
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND,
                )
            }
    }

    private fun JsonObjectBuilder.putRuns(
        summaries: List<RunSummary>,
        exitCode: Int,
    ) {
        put("exitCode", exitCode)
        putJsonArray("runs") {
            summaries.forEach { summary ->
                addJsonObject {
                    put("runId", summary.runId.value)
                    put("outcome", summary.outcome.name)
                    put("abortReason", summary.abort?.reason)
                    put("durationMs", summary.durationMs)
                    put("stepsPassed", summary.stepsPassed)
                    put("stepsFailed", summary.stepsFailed)
                    put("assertionsFailed", summary.assertionsFailed)
                    put("assertionsInconclusive", summary.assertionsInconclusive)
                    putIssues("knownIssues", summary.knownIssues)
                    putIssues("fixedKnownIssues", summary.fixedKnownIssues)
                    put("failedAgents", summary.failedAgents)
                    val directory = summary.reportDirectory?.let { Path.of(it).toAbsolutePath() }
                    put("report", directory?.resolve(HTML_REPORT)?.toString())
                    put("junit", directory?.resolve(JUNIT_REPORT)?.toString())
                    put("sarif", directory?.resolve(SARIF_REPORT)?.toString())
                }
            }
        }
    }

    private fun JsonObjectBuilder.putIssues(
        key: String,
        issues: List<NotedIssue>,
    ) {
        putJsonArray(key) {
            issues.forEach { issue ->
                addJsonObject {
                    put("id", issue.id)
                    put("step", issue.scenarioStep)
                }
            }
        }
    }

    private fun seconds(millis: Long): String = String.format(Locale.ROOT, "%.1f s", millis / MILLIS_PER_SECOND)

    companion object {
        const val HTML_REPORT = "index.html"
        const val JUNIT_REPORT = "junit.xml"
        const val SARIF_REPORT = "findings.sarif"
        const val MARKDOWN_REPORT = "report.md"
        private const val GITHUB_STEP_SUMMARY = "GITHUB_STEP_SUMMARY"
        private const val LOG_FILE = "petek.log"
        private const val MILLIS_PER_SECOND = 1000.0

        /** Evidence above this, with no limit set, is pointed out after a run. */
        private const val LARGE_EVIDENCE = 10L * 1024 * 1024 * 1024

        /** Free disk below this is pointed out after a run (a run of many testers writes hundreds of MB). */
        const val LOW_DISK = 2L * 1024 * 1024 * 1024

        /** More testers than the explorer's few sessions: typing every code by hand no longer suits. */
        private const val MANUAL_MAIL_TESTERS = 3

        /**
         * The worst outcome decides: any ABORTED run is 2, any FAILED run with a failure of its own is 1, a run this
         * machine could not carry (or [machineLimit]: a scenario it had no room to start) is 4, a run that did not pass only
         * because checks could not be decided is 3, else 0. A failure goes before the machine's limit, so it is never hidden.
         */
        fun exitCodeOf(
            summaries: List<RunSummary>,
            machineLimit: Boolean = false,
        ): Int =
            when {
                summaries.any { it.outcome == RunOutcome.ABORTED && it.abort?.machineLimit != true } -> ExitCodes.CONFIG_OR_ABORTED
                summaries.any { it.outcome == RunOutcome.FAILED && !it.undecidedOnly } -> ExitCodes.FAILURE
                machineLimit || summaries.any { it.outcome == RunOutcome.ABORTED } -> ExitCodes.MACHINE_LIMIT
                summaries.any { it.outcome == RunOutcome.FAILED } -> ExitCodes.INCONCLUSIVE
                else -> ExitCodes.OK
            }
    }
}
