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

package az.petek.llm.infrastructure.cli

/**
 * What a command-line agent may see of Pətək's environment.
 *
 * Pətək's own variables (`PETEK_*`: the panel secret, an API key, a database path) never reach a child. An agent Pətək
 * knows by name gets only what any program needs to run ([isSystem]: `PATH`, `HOME`, locale, temporary directories,
 * proxies and certificates) plus its own login, so a page that talks the model into reading its environment finds no
 * unrelated secret there. A tool Pətək does not know by name keeps the rest, because nobody can tell what it needs.
 */
internal object CliEnvironment {
    private const val PETEK_PREFIX = "PETEK_"

    private val SYSTEM_NAMES =
        setOf(
            "PATH",
            "HOME",
            "USER",
            "USERNAME",
            "LOGNAME",
            "SHELL",
            "LANG",
            "LANGUAGE",
            "TERM",
            "TZ",
            "TMPDIR",
            "TMP",
            "TEMP",
            "HTTP_PROXY",
            "HTTPS_PROXY",
            "NO_PROXY",
            "ALL_PROXY",
            "SSL_CERT_FILE",
            "SSL_CERT_DIR",
            "NODE_EXTRA_CA_CERTS",
            "SYSTEMROOT",
            "WINDIR",
            "COMSPEC",
            "PATHEXT",
            "APPDATA",
            "LOCALAPPDATA",
            "USERPROFILE",
            "HOMEDRIVE",
            "HOMEPATH",
            "SYSTEMDRIVE",
            "PROGRAMDATA",
            "PROGRAMFILES",
            "PROGRAMFILES(X86)",
            "PROGRAMW6432",
            "COMMONPROGRAMFILES",
            "PUBLIC",
            "OS",
            "NUMBER_OF_PROCESSORS",
            "PROCESSOR_ARCHITECTURE",
        )

    private val SYSTEM_PREFIXES = listOf("LC_", "XDG_")

    /** Every inherited variable except Pətək's own. */
    fun withoutPetek(inherited: Map<String, String>): Map<String, String> = inherited.filterKeys { !isPetek(it) }

    /** The system variables and those [ownLogin] accepts (both compared upper-case, as Windows does), never Pətək's. */
    fun minimal(
        inherited: Map<String, String>,
        ownLogin: (String) -> Boolean,
    ): Map<String, String> =
        inherited.filterKeys { name ->
            val upper = name.uppercase()
            !isPetek(name) && (isSystem(upper) || ownLogin(upper))
        }

    /** [environment] without the variables [patterns] name, each `NAME` or `PREFIX*` (`PETEK_LLM_ENV_UNSET`). */
    fun unset(
        environment: Map<String, String>,
        patterns: List<String>,
    ): Map<String, String> =
        environment.filterKeys { name ->
            patterns.none { pattern -> if (pattern.endsWith("*")) name.startsWith(pattern.dropLast(1)) else name == pattern }
        }

    private fun isPetek(name: String) = name.uppercase().startsWith(PETEK_PREFIX)

    private fun isSystem(upper: String) = upper in SYSTEM_NAMES || SYSTEM_PREFIXES.any { upper.startsWith(it) }
}
