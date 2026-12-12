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

package az.petek.app.runtime

import az.petek.campaign.domain.LocalCommand
import az.petek.orchestration.application.LocalCommandResult
import az.petek.orchestration.application.LocalCommands
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Runs the program as a process in the campaign file's directory. Output is capped; a hung process is stopped. */
class ProcessLocalCommands : LocalCommands {
    override suspend fun run(
        command: LocalCommand,
        directory: Path,
    ): LocalCommandResult =
        withContext(Dispatchers.IO) {
            if (command.argv.isEmpty() || command.argv.any { it.isBlank() }) {
                return@withContext LocalCommandResult(127, "the command has no program")
            }
            val process =
                ProcessBuilder(command.argv)
                    .directory(directory.toFile())
                    .redirectErrorStream(true)
                    .start()
            val output = StringBuilder()
            val pump =
                thread(isDaemon = true, name = "petek-local-command") {
                    process.inputStream.bufferedReader().use { reader ->
                        val buffer = CharArray(BUFFER)
                        while (true) {
                            val read = reader.read(buffer)
                            if (read < 0) break
                            if (output.length < MAX_OUTPUT) output.append(buffer, 0, read.coerceAtMost(MAX_OUTPUT - output.length))
                        }
                    }
                }
            val finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) process.destroyForcibly()
            pump.join(PUMP_JOIN_MS)
            val code = if (finished) process.exitValue() else TIMEOUT_EXIT
            val text = output.toString() + if (finished) "" else "\n(timed out)"
            LocalCommandResult(code, text)
        }

    private companion object {
        const val TIMEOUT_SECONDS = 60L
        const val TIMEOUT_EXIT = 124
        const val MAX_OUTPUT = 8000
        const val BUFFER = 1024
        const val PUMP_JOIN_MS = 2000L
    }
}
