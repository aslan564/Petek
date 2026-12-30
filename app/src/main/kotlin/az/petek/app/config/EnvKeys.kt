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

import az.petek.campaign.domain.TargetSpec

/**
 * The `PETEK_` names of a `.env` file that nothing reads. A misspelt one (`PETEK_SCREENSHOTTS`) would otherwise leave
 * its owner believing the setting is on. Only a warning: the file may serve another version of Pətək too. Names a
 * target profile refers to (its test token, its accounts' passwords) are the owner's own and known.
 */
internal object EnvKeys {
    /** Every name Pətək or its launcher reads; `ConfigLoaderTest` holds `.env.example` against it. */
    val KNOWN: Set<String> =
        setOf(
            "PETEK_ALLOWED_HOSTS",
            "PETEK_ALLOW_PRODUCTION",
            "PETEK_BROWSER_HEADLESS",
            "PETEK_BUNDLE_SHA256",
            "PETEK_BROWSER_LOCALE",
            "PETEK_BROWSER_IGNORE_TLS_ERRORS",
            "PETEK_BROWSER_TOPOLOGY",
            "PETEK_CORRELATION_HEADER",
            "PETEK_DB",
            "PETEK_DOWNLOAD_BASE",
            "PETEK_EVIDENCE",
            "PETEK_EVIDENCE_DIR",
            "PETEK_EVIDENCE_MAX_GB",
            "PETEK_HOME",
            "PETEK_IDENTITY_SECRET",
            "PETEK_IGNORE_KEYS",
            "PETEK_IMAP_FOLDER",
            "PETEK_IMAP_HOST",
            "PETEK_IMAP_PASSWORD",
            "PETEK_IMAP_PORT",
            "PETEK_IMAP_TLS",
            "PETEK_IMAP_USER",
            "PETEK_KEEP_DATA",
            "PETEK_KEEP_DAYS",
            "PETEK_KEEP_FAILED_DAYS",
            "PETEK_KEEP_RUNS",
            "PETEK_LANGUAGE",
            "PETEK_LAUNCHER",
            "PETEK_LLM_API_KEY",
            "PETEK_LLM_ARGS",
            "PETEK_LLM_BASE_URL",
            "PETEK_LLM_BIN",
            "PETEK_LLM_CONCURRENCY",
            "PETEK_LLM_EFFORT",
            "PETEK_LLM_ENV_UNSET",
            "PETEK_LLM_MODEL",
            "PETEK_LLM_PROVIDER",
            "PETEK_LLM_STRUCTURED",
            "PETEK_LLM_TIMEOUT",
            "PETEK_MAILPIT_URL",
            "PETEK_MAIL_DOMAIN",
            "PETEK_MAIL_INBOX",
            "PETEK_MAIL_SOURCE",
            "PETEK_ORACLE",
            "PETEK_OVER_CAPACITY",
            "PETEK_PANEL_TOKEN",
            "PETEK_PRODUCTION_HOSTS",
            "PETEK_PROXIES",
            "PETEK_SCREENSHOTS",
            "PETEK_SQL_URL",
            "PETEK_TARGET",
            "PETEK_TARGETS_DIR",
            "PETEK_TELEMETRY",
            "PETEK_TEST_API_URL",
            "PETEK_TEST_TOKEN",
            "PETEK_TRACE_LOG",
            "PETEK_UPLOADS_DIR",
            "PETEK_VERSION",
            "PETEK_WS_ENDPOINT",
        )

    /**
     * The warnings for [names], leaving out a target profile's own names and those [ignored] lists
     * (`PETEK_IGNORE_KEYS`: comma-separated names, `*` standing for any ending, e.g. `PETEK_OWN_*`), which are the
     * owner's own values kept in the same file.
     */
    fun warnings(
        names: Collection<String>,
        targets: List<TargetSpec>,
        ignored: String? = null,
    ): List<String> {
        val skip = patterns(ignored)
        val own =
            targets
                .flatMap { spec ->
                    listOfNotNull(spec.testToken) + spec.accounts.mapNotNull { it.password }
                }.map { it.variable }
                .toSet()
        return names
            .filter { it.startsWith(PREFIX) && it !in KNOWN && it !in own && skip.none { pattern -> pattern.matches(it) } }
            .filterNot { it.startsWith(NAMED_SQL_URL) }
            .map { name ->
                val meant = nearest(name)?.let { "; did you mean $it?" } ?: "."
                "$name in the configuration file is not a setting of Pətək and no target profile uses it, so it has no effect$meant" +
                    " (your own value? list it in $IGNORE_KEYS, e.g. $IGNORE_KEYS=${name.substringBeforeLast('_')}_*)"
            }
    }

    private fun patterns(ignored: String?): List<Regex> =
        ignored
            .orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { pattern -> Regex(pattern.split('*').joinToString(".*") { Regex.escape(it) }) }

    private fun nearest(name: String): String? =
        KNOWN.filter { name.startsWith(it + "_") }.maxByOrNull { it.length }
            ?: KNOWN
                .map { it to distance(name, it) }
                .filter { it.second <= MAX_TYPOS }
                .minByOrNull { it.second }
                ?.first

    /** How many single letters have to be added, removed or changed to turn [a] into [b]. */
    private fun distance(
        a: String,
        b: String,
    ): Int {
        var previous = IntArray(b.length + 1) { it }
        a.forEachIndexed { i, letter ->
            val row = IntArray(b.length + 1)
            row[0] = i + 1
            b.forEachIndexed { j, other ->
                row[j + 1] = minOf(row[j] + 1, previous[j + 1] + 1, previous[j] + if (letter == other) 0 else 1)
            }
            previous = row
        }
        return previous[b.length]
    }

    private const val PREFIX = "PETEK_"

    /** `PETEK_SQL_URL_<NAME>`: a database a `db` check names; any name is a setting. */
    private const val NAMED_SQL_URL = "PETEK_SQL_URL_"
    const val IGNORE_KEYS = "PETEK_IGNORE_KEYS"
    private const val MAX_TYPOS = 3
}
