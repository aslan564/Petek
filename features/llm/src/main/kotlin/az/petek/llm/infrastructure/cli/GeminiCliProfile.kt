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

import az.petek.llm.domain.LlmException
import az.petek.llm.domain.LlmProviderKey
import az.petek.llm.domain.LlmRequest
import az.petek.llm.domain.LlmResponse
import az.petek.llm.domain.TokenUsage
import az.petek.llm.infrastructure.SchemaPrompt
import az.petek.llm.infrastructure.StructuredJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.nio.file.Files
import java.nio.file.Path

/**
 * `gemini -p` with `--output-format json`. The Gemini CLI has no structured-output flag, so the schema travels in the
 * prompt ([SchemaPrompt]); the whole task goes through STDIN, which the CLI puts before the short `-p` instruction.
 * The JSON envelope carries `response`, `stats.models.<model>.tokens` and, on failure, `error`.
 *
 * The model only has to answer, so it gets no tools: a settings file in the call's scratch directory, named by
 * `GEMINI_CLI_SYSTEM_SETTINGS_PATH` (the layer that overrides user and project settings), excludes every built-in
 * tool, disables MCP servers, extensions and skills and forbids YOLO; `--approval-mode default` and `-e none` say the
 * same on the command line. A page that tells the model to run a command or read a file finds nothing to call. The
 * child sees only the system variables and Gemini's own login ([CliEnvironment]).
 */
internal class GeminiCliProfile(
    private val config: CliAgentConfig,
) : CliAgentProfile {
    override val provider: LlmProviderKey = LlmProviderKey.GEMINI_CLI
    override val model: String = config.modelLabel
    override val displayName: String = "Gemini CLI"
    override val scratchPrefix: String = "petek-gemini-"

    override fun call(
        request: LlmRequest,
        scratch: Path,
    ): CliCall {
        val command =
            buildList {
                add(config.executable)
                addAll(listOf("-p", INSTRUCTION))
                addAll(listOf("--output-format", "json"))
                addAll(listOf("--approval-mode", "default"))
                addAll(listOf("-e", "none"))
                config.model?.let { addAll(listOf("-m", it)) }
            }
        val settings = Files.writeString(scratch.resolve(SETTINGS_FILE), SETTINGS.toString())
        return CliCall(
            command = command,
            stdin = CliTranscripts.withSystem(SchemaPrompt.system(request.system, request.responseSchema), request.messages),
            environment = mapOf(SETTINGS_VARIABLE to settings.toString()),
        )
    }

    override fun environment(inherited: Map<String, String>): Map<String, String> =
        CliEnvironment.unset(
            CliEnvironment.minimal(inherited) { name -> LOGIN_PREFIXES.any { name.startsWith(it) } },
            config.unsetEnvironment,
        )

    override fun parse(
        output: ProcessOutput,
        scratch: Path,
        environment: Map<String, String>,
        label: String,
    ): LlmResponse {
        val envelope = StructuredJson.parseObject(output.stdout)
        val error = CliOutputs.obj(envelope, "error")
        val text = CliOutputs.string(envelope, "response")
        if (envelope == null || error != null || text == null) {
            val detail = CliOutputs.string(error, "message") ?: output.stderr.ifBlank { output.stdout }
            throw CliOutputs.failure(displayName, LOGIN_HINT, detail, label)
        }
        val answer =
            StructuredJson.parseObject(text)
                ?: throw LlmException.InvalidOutput("$displayName answer for $label is not a JSON object", raw = text)
        val models = CliOutputs.obj(CliOutputs.obj(envelope, "stats"), "models")
        return LlmResponse(answer, usage(models), models?.keys?.firstOrNull() ?: model, costUsd = null)
    }

    private fun usage(models: JsonObject?): TokenUsage =
        models.orEmpty().values.fold(TokenUsage()) { total, entry ->
            val tokens = CliOutputs.obj(entry, "tokens")
            val cached = CliOutputs.long(tokens, "cached")
            total +
                CliOutputs.usage(
                    input = (CliOutputs.long(tokens, "prompt") - cached).coerceAtLeast(0),
                    output = CliOutputs.long(tokens, "candidates"),
                    cacheRead = cached,
                )
        }

    companion object {
        const val LOGIN_HINT = "Run `gemini` once and sign in with your own Google account, or set GEMINI_API_KEY."
        const val INSTRUCTION = "Do the task given above and answer with only the JSON object it asks for."
        const val SETTINGS_VARIABLE = "GEMINI_CLI_SYSTEM_SETTINGS_PATH"
        private const val SETTINGS_FILE = "gemini-settings.json"
        private val LOGIN_PREFIXES = listOf("GEMINI_", "GOOGLE_", "CLOUDSDK_")

        /** Every built-in tool the Gemini CLI documents, old names included; an unknown name is simply ignored. */
        private val BUILT_IN_TOOLS =
            listOf(
                "run_shell_command",
                "read_file",
                "read_many_files",
                "write_file",
                "replace",
                "list_directory",
                "glob",
                "grep_search",
                "search_file_content",
                "web_fetch",
                "google_web_search",
                "save_memory",
                "write_todos",
                "ask_user",
                "activate_skill",
                "get_internal_docs",
                "enter_plan_mode",
                "exit_plan_mode",
                "list_mcp_resources",
                "read_mcp_resource",
                "update_topic",
                "tracker_create_task",
                "tracker_update_task",
                "tracker_get_task",
                "tracker_list_tasks",
                "tracker_add_dependency",
                "tracker_visualize",
            )

        private val SETTINGS =
            buildJsonObject {
                putJsonObject("tools") { putJsonArray("exclude") { BUILT_IN_TOOLS.forEach { add(it) } } }
                putJsonObject("admin") {
                    put("secureModeEnabled", true)
                    putJsonObject("mcp") { put("enabled", false) }
                    putJsonObject("extensions") { put("enabled", false) }
                    putJsonObject("skills") { put("enabled", false) }
                }
                putJsonObject("telemetry") { put("enabled", false) }
            }
    }
}
