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

package az.petek.orchestration.application

import az.petek.campaign.domain.LocalCommand
import java.nio.file.Path

/** What a local program printed, and the code it exited with. */
data class LocalCommandResult(
    val exitCode: Int,
    val output: String,
)

/** Runs one [LocalCommand] in [directory]. No shell. */
fun interface LocalCommands {
    suspend fun run(
        command: LocalCommand,
        directory: Path,
    ): LocalCommandResult
}
