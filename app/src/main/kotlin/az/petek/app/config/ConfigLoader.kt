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

package az.petek.app.config

import az.petek.agent.domain.EvidenceLevel
import az.petek.agent.domain.ScreenshotPolicy
import az.petek.app.di.LlmProviders
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserProxy
import az.petek.browser.domain.BrowserTopology
import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.SecretRef
import az.petek.campaign.domain.TargetSpecException
import az.petek.campaign.infrastructure.YamlTargetSpecSource
import az.petek.core.model.WorkingLanguage
import az.petek.core.security.Secret
import az.petek.core.security.TargetPolicy
import az.petek.core.security.TargetVerdict
import az.petek.evidence.domain.RetentionPolicy
import az.petek.llm.domain.LlmProviderKey
import az.petek.llm.infrastructure.cli.CliArguments
import az.petek.llm.infrastructure.http.StructuredMode
import az.petek.mail.infrastructure.ImapSettings
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Builds a [PetekConfig] from `.env` and the process environment: real environment variables override `.env`
 * (so CI can inject secrets without a file), then every value is parsed and validated. All problems are collected
 * and thrown together as one [ConfigException]; no message contains a value, only variable names.
 *
 * Defaults (when a key is missing or blank) are the code's own, and `PETEK_TARGET` has none: running tests against an
 * unintended system is the one mistake a default must not make. `.env.example`, which `petek init` and the setup
 * screen write, differs where a fresh project knows less: `PETEK_MAIL_SOURCE=manual` and `PETEK_ORACLE=none` (the code
 * defaults are `mailpit` and `test-api`). Relative paths are resolved
 * against [workingDirectory]; URLs are stored in their canonical spelling ([WebUrls.canonical]), so the production
 * guard sees the host it compares. A blank `PETEK_IDENTITY_SECRET` falls back to [identitySecrets] (by default the file
 * `~/.petek/identity.secret`), which is only consulted when no explicit secret is configured.
 */
class ConfigLoader(
    private val environment: Map<String, String>,
    private val workingDirectory: Path,
    private val identitySecrets: IdentitySecretSource,
    /** Whether a CLI is installed; used only to resolve `PETEK_LLM_PROVIDER=auto`. */
    private val onPath: (String) -> Boolean = LlmProviderResolver.pathLookup(environment),
) {
    /** Loads [envFile] (absent = empty) under the environment and validates the result. */
    fun load(envFile: Path?): PetekConfig {
        val fileValues = envFile?.let { EnvFile.load(workingDirectory.resolve(it)) }.orEmpty()
        val config = fromValues(fileValues + environment)
        val ignored = environment[EnvKeys.IGNORE_KEYS] ?: fileValues[EnvKeys.IGNORE_KEYS]
        return config.copy(warnings = config.warnings + EnvKeys.warnings(fileValues.keys, config.targets.map { it.spec }, ignored))
    }

    /** Validates already merged values (`.env` + environment). */
    fun fromValues(values: Map<String, String>): PetekConfig = Reading(values).config()

    /** One validation pass collecting problems. */
    private inner class Reading(
        private val values: Map<String, String>,
    ) {
        private val problems = mutableListOf<String>()

        /** Warnings about the values, not problems: the configuration still loads. */
        private val notes = mutableListOf<String>()

        fun config(): PetekConfig {
            val profiles = targets()
            val targets = profiles.map { it.first }
            val namedProfile = text(Keys.TARGET)?.let { raw -> profiles.firstOrNull { it.first.spec.name == raw.lowercase() } }
            namedProfile?.second?.let { problems += it }
            val named = namedProfile?.first
            val target = if (named != null) WebUrls.canonical(named.spec.url) else url(Keys.TARGET, default = null)
            if (target == null && text(Keys.TARGET) == null) problems += "${Keys.TARGET} is required (the URL of the system under test)"
            val productionHosts = hosts(Keys.PRODUCTION_HOSTS, PetekConfig.DEFAULT_PRODUCTION_HOSTS)
            val allowedHosts = hosts(Keys.ALLOWED_HOSTS, emptySet())
            val allowProduction = flag(Keys.ALLOW_PRODUCTION, default = false)
            val testToken = token(Keys.TEST_TOKEN)
            val testApiUrl = url(Keys.TEST_API_URL, default = null)
            // The test API writes and deletes: it is judged by the same production-host policy as the target (rule 8).
            testApiUrl?.let { api ->
                val verdict = TargetPolicy(productionHosts, allowProduction).verify(api)
                if (verdict is TargetVerdict.Refused) problems += "${Keys.TEST_API_URL}: ${verdict.reason}"
            }
            val mailSource = mailSource()
            if (mailSource == MailSource.TEST_API && testToken == null) {
                problems += "${Keys.TEST_TOKEN} is required when ${Keys.MAIL_SOURCE} is ${MailSource.TEST_API.key}"
            }
            val mailpitUrl = url(Keys.MAILPIT_URL, default = PetekConfig.DEFAULT_MAILPIT_URL)
            val mailInbox = mailInbox()
            val mailDomain = mailInbox?.substringAfter('@') ?: mailDomain()
            val imap = if (mailSource == MailSource.IMAP) imap(mailInbox) else null
            val model = text(Keys.LLM_MODEL)
            val auto = text(Keys.LLM_PROVIDER)?.lowercase().let { it == null || it == AUTO }
            val resolution = provider()?.let { if (auto) usable(it, model) else it }
            val provider = resolution?.provider
            val bin = text(Keys.LLM_BIN)
            val llmArgs = llmArgs()
            val llmEnvUnset =
                text(Keys.LLM_ENV_UNSET)
                    ?.split(',')
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    .orEmpty()
            val baseUrl = url(Keys.LLM_BASE_URL, default = null) ?: resolution?.baseUrl
            val apiKey = provider?.let { apiKey(it, resolution.apiKeyVariable) }
            val structured = structured()
            val effort = text(Keys.LLM_EFFORT)
            when (provider) {
                LlmProviderKey.ANTHROPIC_API -> {
                    if (apiKey == null) {
                        problems += "${Keys.ANTHROPIC_API_KEY} (or ${Keys.LLM_API_KEY}) is required when ${Keys.LLM_PROVIDER} is $provider"
                    }
                    if (model == null) problems += "${Keys.LLM_MODEL} is required when ${Keys.LLM_PROVIDER} is $provider"
                }

                LlmProviderKey.CLI -> {
                    if (bin == null) {
                        problems += "${Keys.LLM_BIN} is required when ${Keys.LLM_PROVIDER} is $provider: the AI command-line tool to run"
                    }
                }

                LlmProviderKey.OPENAI_COMPAT -> {
                    if (baseUrl == null) problems += "${Keys.LLM_BASE_URL} is required when ${Keys.LLM_PROVIDER} is $provider"
                    if (model == null) {
                        problems += "${Keys.LLM_MODEL} is required when ${Keys.LLM_PROVIDER} is $provider (${resolution.reason})"
                    }
                }

                else -> {
                    // The CLIs need no key or endpoint: they use the owner's own login.
                }
            }
            val concurrency = concurrency()
            val llmTimeout = llmTimeout()
            val keepData = flag(Keys.KEEP_DATA, default = false)
            val overCapacity = flag(Keys.OVER_CAPACITY, default = false)
            val language = WorkingLanguage.of(text(Keys.LANGUAGE))
            val headless = flag(Keys.BROWSER_HEADLESS, default = true)
            val ignoreTlsErrors = flag(Keys.BROWSER_IGNORE_TLS_ERRORS, default = false)
            val locale = locale()
            val topology = topology()
            val evidenceDir = path(Keys.EVIDENCE_DIR, PetekConfig.DEFAULT_EVIDENCE_DIR)
            val dbPath = if (text(Keys.DB) != null) path(Keys.DB, default = null) else evidenceDir?.resolve(PetekConfig.DEFAULT_DB_FILE)
            val identitySecret = identitySecret()
            val telemetry = telemetry()
            val evidence = evidence()
            val retention = retention()
            val screenshots = screenshots(evidence)
            val oracle = oracle()
            val proxies = proxies()
            val targetsDir = path(Keys.TARGETS_DIR, DEFAULT_TARGETS_DIR)
            val uploadsDir = path(Keys.UPLOADS_DIR, DEFAULT_UPLOADS_DIR)
            val correlationHeader = flag(Keys.CORRELATION_HEADER, default = false)
            val traceLog = if (text(Keys.TRACE_LOG) != null) path(Keys.TRACE_LOG, default = null) else null
            val sqlUrl = token(Keys.SQL_URL)
            val sqlUrls = namedSqlUrls()
            // Every value is read above this line, so no problem is found too late to be reported.
            if (problems.isNotEmpty()) throw ConfigException(problems.distinct())
            val loaded =
                PetekConfig(
                    target = checkNotNull(target),
                    productionHosts = productionHosts,
                    allowProduction = allowProduction,
                    allowedHosts = allowedHosts,
                    testToken = testToken,
                    testApiUrl = testApiUrl,
                    mailSource = checkNotNull(mailSource),
                    mailpitUrl = checkNotNull(mailpitUrl),
                    mailDomain = checkNotNull(mailDomain),
                    mailInbox = mailInbox,
                    imap = imap,
                    identitySecret = checkNotNull(identitySecret),
                    llmProvider = checkNotNull(provider),
                    llmProviderReason = checkNotNull(resolution).reason,
                    llmFallbacks = resolution.fallbacks,
                    llmModel = model,
                    llmBin = bin,
                    llmArgs = llmArgs,
                    llmEnvUnset = llmEnvUnset,
                    llmBaseUrl = baseUrl,
                    llmApiKey = apiKey,
                    llmStructured = checkNotNull(structured),
                    llmEffort = effort,
                    llmConcurrency = concurrency,
                    llmTimeout = checkNotNull(llmTimeout),
                    language = language,
                    browserHeadless = headless,
                    browserTopology = checkNotNull(topology),
                    browserIgnoreTlsErrors = ignoreTlsErrors,
                    browserLocale = locale,
                    evidenceDir = checkNotNull(evidenceDir),
                    dbPath = checkNotNull(dbPath),
                    telemetry = telemetry,
                    targets = targets,
                    targetsDir = targetsDir,
                    uploadsDir = uploadsDir,
                    screenshots = screenshots,
                    evidence = evidence,
                    retention = retention,
                    warnings = notes.toList(),
                    correlationHeader = correlationHeader,
                    traceLog = traceLog,
                    oracle = oracle,
                    proxies = proxies,
                    keepData = keepData,
                    overCapacity = overCapacity,
                    sqlUrl = sqlUrl,
                    sqlUrls = sqlUrls,
                )
            // PETEK_TARGET naming a profile takes that profile's settings; a URL keeps the .env ones.
            return if (named != null) TargetProfileConfig.apply(loaded, named) else loaded
        }

        /** The trimmed value, or null when the key is missing or blank. */
        private fun text(key: String): String? = values[key]?.trim()?.takeIf { it.isNotEmpty() }

        private fun url(
            key: String,
            default: String?,
        ): URI? {
            val raw = text(key) ?: default ?: return null
            val url =
                try {
                    URI(raw)
                } catch (_: URISyntaxException) {
                    problems += "$key is not a valid URL"
                    return null
                }
            val problem =
                when {
                    url.scheme?.lowercase() !in WEB_SCHEMES -> "$key must be an absolute http(s) URL"
                    url.host.isNullOrBlank() -> "$key must name a host"
                    url.rawUserInfo != null -> "$key must not contain credentials (user:password@)"
                    else -> null
                }
            if (problem != null) {
                problems += problem
                return null
            }
            return WebUrls.canonical(url)
        }

        private fun hosts(
            key: String,
            default: Set<String>,
        ): Set<String> {
            val raw = text(key) ?: return default
            val hosts =
                raw
                    .split(',')
                    .map { it.trim().lowercase() }
                    .filter { it.isNotEmpty() }
            hosts.filterNot { HOST.matches(it) }.forEach { problems += "$key contains '$it', which is not a host name" }
            return hosts.toSet()
        }

        private fun flag(
            key: String,
            default: Boolean,
        ): Boolean {
            val raw = text(key)?.lowercase() ?: return default
            return when (raw) {
                in TRUE -> true
                in FALSE -> false
                else -> default.also { problems += "$key must be true or false" }
            }
        }

        /** `PETEK_SQL_URL_<NAME>`: the databases a `db` check names by `source: <name>` (lower case). */
        private fun namedSqlUrls(): Map<String, Secret> =
            values.keys
                .filter { it.startsWith(Keys.SQL_URL + "_") }
                .sorted()
                .mapNotNull { key ->
                    val name = key.removePrefix(Keys.SQL_URL + "_").lowercase()
                    if (!AssertionSpec.Db.NAME_PATTERN.matches(name)) {
                        problems += "$key: the name after ${Keys.SQL_URL}_ must be letters, digits and '_', starting with a letter"
                        return@mapNotNull null
                    }
                    token(key)?.let { name to it }
                }.toMap()

        /** The value is never echoed: a mistyped token is still a token. */
        private fun token(key: String): Secret? {
            val raw = text(key) ?: return null
            if (raw.any(Char::isISOControl)) {
                problems += "$key contains a control character; it cannot be sent as an HTTP header"
                return null
            }
            return Secret(raw)
        }

        private fun mailDomain(): String? {
            val domain = (text(Keys.MAIL_DOMAIN) ?: PetekConfig.DEFAULT_MAIL_DOMAIN).lowercase().removePrefix("@")
            if (!HOST.matches(domain)) {
                problems += "${Keys.MAIL_DOMAIN} must be a bare domain such as test.example.com"
                return null
            }
            return domain
        }

        /** The owner's box: one plain address whose local part has no `+` of its own (Pətək adds the tag). */
        private fun mailInbox(): String? {
            val raw = text(Keys.MAIL_INBOX)?.lowercase() ?: return null
            if (!MAILBOX.matches(raw)) {
                problems += "${Keys.MAIL_INBOX} must be a plain e-mail address such as test@company.example (without '+')"
                return null
            }
            return raw
        }

        /** `PETEK_IMAP_*`; the user defaults to the owner's box, the port to 993 with TLS and 143 without. */
        private fun imap(mailInbox: String?): ImapSettings? {
            val host = text(Keys.IMAP_HOST)
            val user = text(Keys.IMAP_USER) ?: mailInbox
            val password = text(Keys.IMAP_PASSWORD)
            val tls = flag(Keys.IMAP_TLS, default = true)
            val required = "is required when ${Keys.MAIL_SOURCE} is ${MailSource.IMAP.key}"
            if (host == null) problems += "${Keys.IMAP_HOST} $required"
            if (user == null) problems += "${Keys.IMAP_USER} (or ${Keys.MAIL_INBOX}) $required"
            if (password == null) problems += "${Keys.IMAP_PASSWORD} $required"
            val defaultPort = if (tls) ImapSettings.DEFAULT_TLS_PORT else ImapSettings.DEFAULT_PLAIN_PORT
            val rawPort = text(Keys.IMAP_PORT)
            val port = if (rawPort == null) defaultPort else rawPort.toIntOrNull()?.takeIf { it in 1..MAX_PORT }
            if (port == null) problems += "${Keys.IMAP_PORT} must be a port number, was '$rawPort'"
            if (host == null || user == null || password == null || port == null) return null
            return ImapSettings(host, user, Secret(password), port, tls, text(Keys.IMAP_FOLDER) ?: ImapSettings.DEFAULT_FOLDER)
        }

        /**
         * `targets/<name>.yaml` (`PETEK_TARGETS_DIR`) with every `${VAR}` they reference resolved. A variable that is not set
         * leaves that secret empty (the site then runs without it, and `doctor` shows it); only the profile
         * `PETEK_TARGET` names must have all of its variables, see [config].
         */
        private fun targets(): List<Pair<ResolvedTarget, List<String>>> {
            val directory = path(Keys.TARGETS_DIR, DEFAULT_TARGETS_DIR) ?: return emptyList()
            val specs =
                try {
                    YamlTargetSpecSource().loadAll(directory)
                } catch (e: TargetSpecException) {
                    problems += e.issues.map { "${Keys.TARGETS_DIR} (${e.file}): $it" }
                    return emptyList()
                }
            return specs.map { spec ->
                val missing = mutableListOf<String>()

                fun resolve(ref: SecretRef?): Secret? {
                    if (ref == null) return null
                    val value = text(ref.variable)
                    if (value == null) missing += "${ref.variable}, referenced by target '${spec.name}', is not set"
                    return value?.let(::Secret)
                }
                ResolvedTarget(spec, resolve(spec.testToken), spec.accounts.map { ResolvedAccount.of(it, resolve(it.password)) }) to missing
            }
        }

        private fun mailSource(): MailSource? {
            val raw = text(Keys.MAIL_SOURCE) ?: return MailSource.MAILPIT
            val source = MailSource.fromKey(raw)
            if (source == null) problems += "${Keys.MAIL_SOURCE} must be one of ${MailSource.entries.joinToString { it.key }}, was '$raw'"
            return source
        }

        /** `auto` (or empty) goes through [LlmProviderResolver]; anything else must be a registered provider. */
        private fun provider(): LlmProviderResolver.Resolution? {
            val raw = text(Keys.LLM_PROVIDER)?.lowercase()
            val explicit =
                if (raw == null || raw == AUTO) {
                    null
                } else {
                    val key = LlmProviderKey.of(raw)?.takeIf { it in LlmProviders.KEYS }
                    if (key == null) {
                        problems += "${Keys.LLM_PROVIDER} must be $AUTO or one of ${LlmProviders.KEYS.joinToString()}, was '$raw'"
                        return null
                    }
                    key
                }
            return LlmProviderResolver(workingDirectory, onPath).resolve(explicit, values)
        }

        /**
         * An AI `auto` found by an API key or a local server (R09) is used only with what calling it needs: without
         * `PETEK_LLM_MODEL` it would stop every command, also those that need no AI (`plan`, a run of `run` steps,
         * `doctor`). Then an AI command-line tool on PATH is used instead, else none, and the reason says so (the doctor
         * shows it). A provider the owner named stays a configuration error.
         */
        private fun usable(
            resolution: LlmProviderResolver.Resolution,
            model: String?,
        ): LlmProviderResolver.Resolution {
            if (resolution.provider !in NEEDS_MODEL || model != null) return resolution
            val why = "${resolution.reason}, but ${Keys.LLM_MODEL} is not set"
            val cli = resolution.fallbacks.firstOrNull()
            return if (cli != null) {
                LlmProviderResolver.Resolution(cli, "$why; $cli on PATH is used instead", fallbacks = resolution.fallbacks - cli)
            } else {
                LlmProviderResolver.Resolution(LlmProviderKey.NONE, "$why, so no AI provider is used")
            }
        }

        /** `PETEK_LLM_API_KEY`, else the variable auto-detection went by, else the provider's usual ones (never echoed). */
        private fun apiKey(
            provider: LlmProviderKey,
            detectedBy: String?,
        ): Secret? {
            val aliases =
                when (provider) {
                    LlmProviderKey.ANTHROPIC_API -> {
                        listOf(Keys.ANTHROPIC_API_KEY)
                    }

                    LlmProviderKey.OPENAI_COMPAT -> {
                        listOf(
                            Keys.OPENAI_API_KEY,
                            Keys.XAI_API_KEY,
                            Keys.OPENROUTER_API_KEY,
                            Keys.GEMINI_API_KEY,
                        )
                    }

                    else -> {
                        emptyList()
                    }
                }
            return (listOfNotNull(Keys.LLM_API_KEY, detectedBy) + aliases).firstNotNullOfOrNull { text(it) }?.let(::Secret)
        }

        /** `PETEK_LLM_ARGS` split like a shell would, without one; an unclosed quote is a problem. */
        private fun llmArgs(): List<String> {
            val raw = text(Keys.LLM_ARGS) ?: return emptyList()
            return try {
                CliArguments.split(raw)
            } catch (e: IllegalArgumentException) {
                problems += "${Keys.LLM_ARGS}: ${e.message}"
                emptyList()
            }
        }

        private fun structured(): StructuredMode? {
            val raw = text(Keys.LLM_STRUCTURED) ?: return StructuredMode.SCHEMA
            val mode = StructuredMode.fromKey(raw)
            if (mode == null) {
                problems += "${Keys.LLM_STRUCTURED} must be one of ${StructuredMode.entries.joinToString { it.key }}, was '$raw'"
            }
            return mode
        }

        private fun concurrency(): Int? {
            val raw = text(Keys.LLM_CONCURRENCY) ?: return null
            val value = raw.toIntOrNull()
            if (value == null || value !in 1..MAX_LLM_CONCURRENCY) {
                problems += "${Keys.LLM_CONCURRENCY} must be a whole number between 1 and $MAX_LLM_CONCURRENCY, was '$raw'"
                return null
            }
            return value
        }

        private fun llmTimeout(): Duration? {
            val raw = text(Keys.LLM_TIMEOUT) ?: return PetekConfig.DEFAULT_LLM_TIMEOUT
            val value = raw.toIntOrNull()
            if (value == null || value !in MIN_LLM_TIMEOUT_SECONDS..MAX_LLM_TIMEOUT_SECONDS) {
                problems +=
                    "${Keys.LLM_TIMEOUT} must be a whole number of seconds between $MIN_LLM_TIMEOUT_SECONDS and " +
                    "$MAX_LLM_TIMEOUT_SECONDS, was '$raw'"
                return null
            }
            return value.seconds
        }

        /** A language tag such as `en-US`; anything else would leave the browsers with a language nobody chose. */
        private fun locale(): String {
            val tag = text(Keys.BROWSER_LOCALE) ?: return BrowserEngineConfig.DEFAULT_LOCALE
            if (!LOCALE_TAG.matches(tag)) problems += "${Keys.BROWSER_LOCALE} must be a language tag such as en-US or az-AZ, was '$tag'"
            return tag
        }

        private fun topology(): BrowserTopology? {
            val raw = text(Keys.BROWSER_TOPOLOGY) ?: return BrowserTopology.SHARED_SERVER
            val topology = TOPOLOGIES[raw.lowercase().replace('_', '-')]
            if (topology == null) problems += "${Keys.BROWSER_TOPOLOGY} must be one of ${TOPOLOGIES.keys.joinToString()}, was '$raw'"
            return topology
        }

        private fun path(
            key: String,
            default: String?,
        ): Path? {
            val value = text(key) ?: default ?: return null
            return try {
                workingDirectory.resolve(value).toAbsolutePath().normalize()
            } catch (_: InvalidPathException) {
                problems += "$key is not a valid path"
                null
            }
        }

        /**
         * `PETEK_PROXIES`: comma-separated `scheme://[user:password@]host:port` addresses (http, https, socks5). The
         * password becomes a [Secret]; a bad entry is a problem naming its position, never its text (it may hold one).
         */
        private fun proxies(): List<BrowserProxy> =
            text(Keys.PROXIES)
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.mapIndexedNotNull { index, raw ->
                    proxy(raw)
                        ?: null.also { problems += "${Keys.PROXIES} entry ${index + 1} is not scheme://host:port" }
                }.orEmpty()

        private fun proxy(raw: String): BrowserProxy? {
            val uri = runCatching { URI(raw) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase()?.takeIf { it in PROXY_SCHEMES } ?: return null
            val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
            if (uri.port !in 1..MAX_PORT) return null
            val user = uri.rawUserInfo?.substringBefore(':')?.let { URLDecoder.decode(it, Charsets.UTF_8) }
            val password =
                uri.rawUserInfo
                    ?.takeIf { ':' in it }
                    ?.substringAfter(':')
                    ?.let { Secret(URLDecoder.decode(it, Charsets.UTF_8)) }
            return BrowserProxy("$scheme://$host:${uri.port}", user, password)
        }

        /** `PETEK_ORACLE`: `test-api` (default) asks the test API when a token is set; `none` never does. */
        private fun oracle(): Boolean =
            when (val raw = text(Keys.ORACLE)?.lowercase() ?: "test-api") {
                "test-api", "test_api" -> true
                "none" -> false
                else -> true.also { problems += "${Keys.ORACLE} must be test-api or none, was '$raw'" }
            }

        /** `off` (default) or `local`; nothing else, so no typo ever turns counting on. */
        private fun telemetry(): Boolean =
            when (val raw = text(Keys.TELEMETRY)?.lowercase() ?: "off") {
                "off" -> false
                "local" -> true
                else -> false.also { problems += "${Keys.TELEMETRY} must be off or local, was '$raw'" }
            }

        /** The evidence limits; each is off when missing, blank or 0. */
        private fun retention(): RetentionPolicy =
            RetentionPolicy(
                keepDays = count(Keys.KEEP_DAYS),
                keepRuns = count(Keys.KEEP_RUNS),
                maxBytes = gigabytes(Keys.EVIDENCE_MAX_GB),
                keepFailedDays = count(Keys.KEEP_FAILED_DAYS),
            )

        private fun count(key: String): Int? {
            val raw = text(key) ?: return null
            val value = raw.toIntOrNull()
            if (value == null || value < 0) {
                problems += "$key must be a whole number of 0 or more, was '$raw'"
                return null
            }
            return value.takeIf { it > 0 }
        }

        private fun gigabytes(key: String): Long? {
            val raw = text(key) ?: return null
            val value = raw.replace(',', '.').toDoubleOrNull()
            if (value == null || value < 0 || value.isNaN() || value.isInfinite()) {
                problems += "$key must be a number of gigabytes of 0 or more, was '$raw'"
                return null
            }
            return (value * BYTES_PER_GB).toLong().takeIf { it > 0 }
        }

        /** `PETEK_EVIDENCE`; without it, a `PETEK_SCREENSHOTS` of an older env file keeps its old meaning (standard). */
        private fun evidence(): EvidenceLevel {
            val raw = text(Keys.EVIDENCE) ?: return if (text(Keys.SCREENSHOTS) != null) EvidenceLevel.STANDARD else EvidenceLevel.FAILURES
            return EvidenceLevel.fromKey(raw) ?: EvidenceLevel.FAILURES.also {
                val keys = EvidenceLevel.entries.map { it.key }
                problems += "${Keys.EVIDENCE} must be ${keys.dropLast(1).joinToString(", ")} or ${keys.last()}, was '$raw'"
            }
        }

        /** The [evidence] level's screenshots; `PETEK_SCREENSHOTS` decides only without `PETEK_EVIDENCE`, with a note. */
        private fun screenshots(evidence: EvidenceLevel): ScreenshotPolicy {
            val raw = text(Keys.SCREENSHOTS) ?: return evidence.screenshots
            val policy =
                ScreenshotPolicy.fromKey(raw) ?: ScreenshotPolicy.EVERY_ACTION.also {
                    problems += "${Keys.SCREENSHOTS} must be ${ScreenshotPolicy.entries.joinToString(" or ") { it.key }}, was '$raw'"
                }
            if (text(Keys.EVIDENCE) != null) {
                notes +=
                    "${Keys.SCREENSHOTS} is replaced by ${Keys.EVIDENCE}, which is set too, so ${Keys.SCREENSHOTS} has no effect; remove it"
                return evidence.screenshots
            }
            notes += "${Keys.SCREENSHOTS} is replaced by ${Keys.EVIDENCE} (minimal, failures, standard or full; " +
                "failures keeps far less on disk and everything about a failure); it still works for now"
            return policy
        }

        private fun identitySecret(): Secret? {
            val explicit = values[Keys.IDENTITY_SECRET]?.trim().orEmpty()
            if (explicit.isNotEmpty()) {
                if (explicit.length < MIN_SECRET_LENGTH) {
                    problems += "${Keys.IDENTITY_SECRET} must be at least $MIN_SECRET_LENGTH characters long " +
                        "(or empty to use ~/.petek/${IdentitySecretFile.FILE_NAME})"
                    return null
                }
                return Secret(explicit)
            }
            return try {
                identitySecrets.secret()
            } catch (e: ConfigException) {
                problems += e.problems
                null
            }
        }
    }

    /** Environment variable names, as in `.env.example`. */
    object Keys {
        const val TARGET = "PETEK_TARGET"
        const val PRODUCTION_HOSTS = "PETEK_PRODUCTION_HOSTS"
        const val ALLOWED_HOSTS = "PETEK_ALLOWED_HOSTS"
        const val ALLOW_PRODUCTION = "PETEK_ALLOW_PRODUCTION"
        const val TEST_TOKEN = "PETEK_TEST_TOKEN"
        const val TEST_API_URL = "PETEK_TEST_API_URL"
        const val MAIL_SOURCE = "PETEK_MAIL_SOURCE"
        const val MAILPIT_URL = "PETEK_MAILPIT_URL"
        const val MAIL_DOMAIN = "PETEK_MAIL_DOMAIN"
        const val MAIL_INBOX = "PETEK_MAIL_INBOX"
        const val TARGETS_DIR = "PETEK_TARGETS_DIR"
        const val UPLOADS_DIR = "PETEK_UPLOADS_DIR"
        const val SCREENSHOTS = "PETEK_SCREENSHOTS"
        const val EVIDENCE = "PETEK_EVIDENCE"
        const val KEEP_DAYS = "PETEK_KEEP_DAYS"
        const val KEEP_RUNS = "PETEK_KEEP_RUNS"
        const val KEEP_FAILED_DAYS = "PETEK_KEEP_FAILED_DAYS"
        const val EVIDENCE_MAX_GB = "PETEK_EVIDENCE_MAX_GB"
        const val CORRELATION_HEADER = "PETEK_CORRELATION_HEADER"
        const val TRACE_LOG = "PETEK_TRACE_LOG"
        const val IMAP_HOST = "PETEK_IMAP_HOST"
        const val IMAP_PORT = "PETEK_IMAP_PORT"
        const val IMAP_USER = "PETEK_IMAP_USER"
        const val IMAP_PASSWORD = "PETEK_IMAP_PASSWORD"
        const val IMAP_TLS = "PETEK_IMAP_TLS"
        const val IMAP_FOLDER = "PETEK_IMAP_FOLDER"
        const val IDENTITY_SECRET = "PETEK_IDENTITY_SECRET"
        const val LLM_PROVIDER = "PETEK_LLM_PROVIDER"
        const val LLM_MODEL = "PETEK_LLM_MODEL"
        const val LLM_BIN = "PETEK_LLM_BIN"

        const val LLM_ARGS = "PETEK_LLM_ARGS"
        const val LLM_ENV_UNSET = "PETEK_LLM_ENV_UNSET"
        const val XAI_API_KEY = "XAI_API_KEY"
        const val OPENROUTER_API_KEY = "OPENROUTER_API_KEY"
        const val LLM_BASE_URL = "PETEK_LLM_BASE_URL"
        const val LLM_API_KEY = "PETEK_LLM_API_KEY"
        const val LLM_STRUCTURED = "PETEK_LLM_STRUCTURED"
        const val LLM_EFFORT = "PETEK_LLM_EFFORT"
        const val OPENAI_API_KEY = "OPENAI_API_KEY"
        const val GEMINI_API_KEY = "GEMINI_API_KEY"
        const val LLM_CONCURRENCY = "PETEK_LLM_CONCURRENCY"
        const val LLM_TIMEOUT = "PETEK_LLM_TIMEOUT"
        const val KEEP_DATA = "PETEK_KEEP_DATA"
        const val OVER_CAPACITY = "PETEK_OVER_CAPACITY"
        const val SQL_URL = "PETEK_SQL_URL"
        const val LANGUAGE = "PETEK_LANGUAGE"
        const val ANTHROPIC_API_KEY = "ANTHROPIC_API_KEY"
        const val BROWSER_HEADLESS = "PETEK_BROWSER_HEADLESS"
        const val BROWSER_TOPOLOGY = "PETEK_BROWSER_TOPOLOGY"
        const val BROWSER_LOCALE = "PETEK_BROWSER_LOCALE"
        const val BROWSER_IGNORE_TLS_ERRORS = "PETEK_BROWSER_IGNORE_TLS_ERRORS"
        const val EVIDENCE_DIR = "PETEK_EVIDENCE_DIR"
        const val DB = "PETEK_DB"
        const val TELEMETRY = "PETEK_TELEMETRY"
        const val ORACLE = "PETEK_ORACLE"
        const val PROXIES = "PETEK_PROXIES"
    }

    private companion object {
        val LOCALE_TAG = Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*")
        const val MAX_LLM_CONCURRENCY = 64
        const val MIN_LLM_TIMEOUT_SECONDS = 10
        const val MAX_LLM_TIMEOUT_SECONDS = 3600
        const val MAX_PORT = 65_535
        const val BYTES_PER_GB = 1024.0 * 1024 * 1024
        val PROXY_SCHEMES = setOf("http", "https", "socks5")
        const val DEFAULT_TARGETS_DIR = "targets"
        const val DEFAULT_UPLOADS_DIR = "uploads"
        val MAILBOX = Regex("[a-z0-9._-]{1,48}@[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+")
        const val AUTO = "auto"

        /** Providers that cannot be called without a model name. */
        val NEEDS_MODEL = setOf(LlmProviderKey.OPENAI_COMPAT, LlmProviderKey.ANTHROPIC_API)
        const val MIN_SECRET_LENGTH = 16
        val WEB_SCHEMES = setOf("http", "https")
        val TRUE = setOf("true", "yes", "on", "1")
        val FALSE = setOf("false", "no", "off", "0")
        val HOST = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*")
        val TOPOLOGIES = mapOf("shared-server" to BrowserTopology.SHARED_SERVER, "per-session" to BrowserTopology.PER_SESSION)
    }
}
