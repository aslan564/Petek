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

package az.petek.app.init

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/**
 * `petek init` (R10, R15): prepares a project directory so Pətək runs next to it and the project's AI coding agent
 * knows how to drive it. It writes
 *
 * - `.env` from the configuration template (never touched again once it exists: it holds secrets),
 * - `.petek/petek.yaml` (the project profile), `.petek/SKILL.md` (the skill pack: roles and commands) and
 *   `.petek/TESTING.md` (how to test properly; `.petek/TESTING.az.md` in Azerbaijani),
 * - for every host AI chosen or detected: a Pətək fragment in the agent's instruction file between
 *   `<!-- petek:begin -->` and `<!-- petek:end -->` (appended to the owner's text, replaced on a re-run, never
 *   overwriting anything else), a `petek` entry in the agent's project MCP configuration (merged into the JSON, other
 *   servers kept),
 * - `.env` and `evidence/` in `.gitignore`.
 *
 * Files Pətək owns (under `.petek/`) are created when absent and kept otherwise unless
 * [Request.force]; files the owner shares with
 * Pətək only ever gain or refresh the marked fragment or the one JSON entry. Every write is reported as a [Change].
 */
class ProjectInitializer(
    private val templates: InitTemplates = InitTemplates.bundled(),
) {
    /**
     * @property ais the agents to write for; null means detect them in the directory and fall back to [DEFAULT_AIS].
     * @property force rewrite the files Pətək owns (under `.petek/`) from the current templates; `.env` is
     *   never rewritten.
     */
    data class Request(
        val directory: Path,
        val target: URI? = null,
        val ais: Set<HostAi>? = null,
        val force: Boolean = false,
        /** How the agent starts `petek mcp` on this machine ([McpLaunch.of]). */
        val mcp: McpLaunch = McpLaunch.ON_PATH,
    )

    enum class Outcome { CREATED, UPDATED, KEPT, UNCHANGED }

    /** One file `init` looked at: [path] relative to the project, and what happened to it. */
    data class Change(
        val path: String,
        val outcome: Outcome,
        val note: String = "",
    )

    data class Result(
        val ais: Set<HostAi>,
        val detected: Boolean,
        val changes: List<Change>,
    ) {
        val written: List<Change> get() = changes.filter { it.outcome == Outcome.CREATED || it.outcome == Outcome.UPDATED }
    }

    fun initialize(request: Request): Result {
        val project = request.directory
        Files.createDirectories(project)
        val detected = request.ais == null
        val ais = request.ais ?: HostAi.detect(project).ifEmpty { DEFAULT_AIS }
        val changes = mutableListOf<Change>()

        changes += envFile(project, request.target)
        changes += owned(project, PROFILE, templates.profile(request.target), request.force)
        changes += owned(project, SKILL, templates.skill(), request.force)
        changes += owned(project, GUIDE, templates.guide(), request.force)
        changes += owned(project, GUIDE_AZ, templates.guideAz(), request.force)
        changes += gitignore(project)
        ais.sortedBy { it.ordinal }.forEach { ai ->
            changes += fragment(project, ai)
            ai.mcpFile?.let { changes += mcpEntry(project, it, ai.mcpServersKey, request.mcp) }
        }
        return Result(ais, detected, changes)
    }

    private fun envFile(
        project: Path,
        target: URI?,
    ): Change {
        val file = project.resolve(ENV)
        if (Files.exists(file)) return Change(ENV, Outcome.KEPT, "holds your configuration and secrets; not touched")
        Files.writeString(file, templates.env(target))
        return Change(ENV, Outcome.CREATED, if (target == null) "fill PETEK_TARGET" else "PETEK_TARGET=$target")
    }

    /** A file Pətək owns: written when absent, rewritten only with [force], reported as unchanged when equal. */
    private fun owned(
        project: Path,
        relative: String,
        content: String,
        force: Boolean,
    ): Change {
        val file = project.resolve(relative)
        if (!Files.exists(file)) {
            Files.createDirectories(file.parent)
            Files.writeString(file, content)
            return Change(relative, Outcome.CREATED)
        }
        if (Files.readString(file) == content) return Change(relative, Outcome.UNCHANGED)
        if (!force) return Change(relative, Outcome.KEPT, "differs from the current template; rewrite with --force")
        Files.writeString(file, content)
        return Change(relative, Outcome.UPDATED)
    }

    /** The Pətək fragment inside the agent's instruction file, between the markers; the owner's text stays as it is. */
    private fun fragment(
        project: Path,
        ai: HostAi,
    ): Change {
        val relative = ai.instructionFile
        val file = project.resolve(relative)
        val block = "$BEGIN\n${templates.fragment()}\n$END\n"
        val front = templates.frontMatter(ai)
        if (!Files.exists(file)) {
            Files.createDirectories(file.parent)
            Files.writeString(file, front?.let { "$it\n$block" } ?: block)
            return Change(relative, Outcome.CREATED)
        }
        val current = Files.readString(file)
        val begin = current.indexOf(BEGIN)
        val end = current.indexOf(END, startIndex = maxOf(begin, 0))
        val replaced =
            if (begin >= 0 && end >= 0) {
                current.substring(0, begin) + block + current.substring(end + END.length).trimStart('\n')
            } else {
                current.trimEnd('\n') + "\n\n" + block
            }
        // A file written before the front matter moved above the markers had it inside them: the block replaced it.
        val next = if (front == null || replaced.startsWith(front)) replaced else "$front\n$replaced"
        if (next == current) return Change(relative, Outcome.UNCHANGED)
        Files.writeString(file, next)
        return Change(relative, Outcome.UPDATED, if (begin >= 0) "fragment refreshed" else "fragment appended")
    }

    /** The `petek` server in the agent's project MCP file, started as [mcp] says; other servers and keys are kept. */
    private fun mcpEntry(
        project: Path,
        relative: String,
        serversKey: String,
        mcp: McpLaunch,
    ): Change {
        val file = project.resolve(relative)
        val existed = Files.exists(file)
        val current: JsonObject =
            if (existed) {
                runCatching { json.parseToJsonElement(Files.readString(file)).jsonObject }
                    .getOrElse { return Change(relative, Outcome.KEPT, "is not a JSON object; add the petek server by hand") }
            } else {
                JsonObject(emptyMap())
            }
        val servers = current[serversKey]?.let { runCatching { it.jsonObject }.getOrNull() } ?: JsonObject(emptyMap())
        val server = mcp.entry()
        if (servers[MCP_SERVER] == server) return Change(relative, Outcome.UNCHANGED)
        val next = JsonObject(current + (serversKey to JsonObject(servers + (MCP_SERVER to server))))
        Files.createDirectories(file.parent)
        Files.writeString(file, json.encodeToString(JsonObject.serializer(), next) + "\n")
        val how = listOf(mcp.command, *mcp.args.toTypedArray()).joinToString(" ")
        val note = listOf("server \"petek\": $how", mcp.note).filter { it.isNotEmpty() }.joinToString("; ")
        return Change(relative, if (existed) Outcome.UPDATED else Outcome.CREATED, note)
    }

    private fun gitignore(project: Path): Change {
        val file = project.resolve(GITIGNORE)
        val current = if (Files.exists(file)) Files.readString(file) else ""
        val lines = current.lines().map { it.trim() }.toSet()
        val missing = IGNORED.filter { it !in lines }
        if (missing.isEmpty()) return Change(GITIGNORE, Outcome.UNCHANGED)
        val next =
            (if (current.isEmpty()) "" else current.trimEnd('\n') + "\n\n") + "# Pətək: configuration with secrets, evidence of runs\n" +
                missing.joinToString("\n") +
                "\n"
        Files.writeString(file, next)
        return Change(GITIGNORE, if (current.isEmpty()) Outcome.CREATED else Outcome.UPDATED, missing.joinToString(", "))
    }

    companion object {
        const val ENV = ".env"
        const val PROFILE = ".petek/petek.yaml"
        const val SKILL = ".petek/SKILL.md"
        const val GUIDE = ".petek/TESTING.md"
        const val GUIDE_AZ = ".petek/TESTING.az.md"
        const val GITIGNORE = ".gitignore"
        const val BEGIN = "<!-- petek:begin -->"
        const val END = "<!-- petek:end -->"
        const val MCP_SERVER = "petek"

        /** When no agent is recognisable in the project: the cross-agent `AGENTS.md` and `.mcp.json`. */
        val DEFAULT_AIS: Set<HostAi> = setOf(HostAi.AGENTS)

        val IGNORED: List<String> = listOf(".env", "evidence/")

        private val json = Json { prettyPrint = true }
    }
}
