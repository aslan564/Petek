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

import az.petek.app.PetekVersion
import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.obj
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.versionOption
import com.github.ajalt.clikt.parameters.types.path

/**
 * `petek`: the root command. It only holds the global options (`--env-file`, `--verbose`, `--json`) and hands them to the
 * subcommand that runs; see [PetekSubcommand] for error handling and exit codes.
 */
class PetekCommand(
    private val runtime: CliRuntime = CliRuntime(),
) : SuspendingCliktCommand("petek") {
    private val envFile by option("--env-file", help = "configuration file (default: .env in the working directory)", metavar = "PATH")
        .path()
    private val verbose by option("--verbose", "-v", help = "debug logging and stack traces on errors").flag()
    private val json by option("--json", help = "print the command's result as one JSON document on stdout (logs stay on stderr)").flag()

    init {
        versionOption(PetekVersion.current, help = "print the installed version and exit") { versionLine(runtime.environment()) }
    }

    init {
        subcommands(
            InitCommand(),
            TestCommand(),
            PlanCommand(),
            RunCommand(),
            ReportCommand(),
            CompareCommand(),
            FindingsCommand(),
            DevCommand(),
            TeardownCommand(),
            SmokeCommand(),
            DoctorCommand(),
            CapacityCommand(),
            ProbeCommand(),
            VerifyCommand(),
            PanelCommand(),
            McpCommand(),
            StorageCommand(),
            CleanCommand(),
            KeepCommand(),
            VersionCommand(),
        )
    }

    override fun help(context: Context): String =
        "Pətək: many AI tester agents test a web application at once and report with evidence. " +
            "Configuration comes from .env and the environment (see .env.example)."

    override suspend fun run() {
        currentContext.obj = CliSession(runtime, envFile, verbose, json)
    }

    companion object {
        /**
         * `petek 0.7.0`, and with the npm launcher `petek 0.7.0 (npm@0.7.0, bundle sha256 1a2b…)`: which bundle runs,
         * for a bug report or a test log.
         */
        fun versionLine(environment: Map<String, String>): String {
            val launcher = environment["PETEK_LAUNCHER"]?.trim().orEmpty()
            val checksum = environment["PETEK_BUNDLE_SHA256"]?.trim().orEmpty()
            val origin =
                listOfNotNull(launcher.ifEmpty { null }, checksum.ifEmpty { null }?.let { "bundle sha256 $it" })
                    .joinToString(", ")
            return if (origin.isEmpty()) "petek ${PetekVersion.current}" else "petek ${PetekVersion.current} ($origin)"
        }
    }
}

/** `petek version`: the same line as `petek --version`. */
class VersionCommand : PetekSubcommand("version") {
    override fun help(context: Context): String = "Print the installed version (also: petek --version)."

    override suspend fun execute(): Int {
        echo(PetekCommand.versionLine(session.runtime.environment()))
        return ExitCodes.OK
    }
}
