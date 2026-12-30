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

package az.petek.campaign.infrastructure

import az.petek.campaign.domain.ActorExpression
import az.petek.campaign.domain.ActorExpressionParser
import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.Budget
import az.petek.campaign.domain.Campaign
import az.petek.campaign.domain.CampaignSettings
import az.petek.campaign.domain.CampaignValidationException
import az.petek.campaign.domain.DbCheck
import az.petek.campaign.domain.EmitSpec
import az.petek.campaign.domain.IdSource
import az.petek.campaign.domain.LocalCommand
import az.petek.campaign.domain.OnFail
import az.petek.campaign.domain.OracleCondition
import az.petek.campaign.domain.Pacing
import az.petek.campaign.domain.RegistrationQuota
import az.petek.campaign.domain.RequestPattern
import az.petek.campaign.domain.RoleQuota
import az.petek.campaign.domain.ScenarioStep
import az.petek.campaign.domain.ScreenSize
import az.petek.campaign.domain.SourceLines
import az.petek.campaign.domain.StepAction
import az.petek.campaign.domain.StepPhase
import az.petek.campaign.domain.TargetProfile
import az.petek.campaign.domain.Tenant
import az.petek.campaign.domain.VisualProfile
import az.petek.campaign.domain.WaitForSpec
import az.petek.campaign.domain.expandApiPrefix
import az.petek.core.model.KnownIssue
import az.petek.core.model.Role
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlScalar
import java.net.URI
import java.net.URISyntaxException
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Maps a parsed campaign YAML tree onto the domain model, following the schema of `docs/examples/company-portal.yaml` and
 * docs/PLAN.md "Ssenari formatı". Structural problems (unknown keys, wrong types, missing keys) are collected with
 * lines and thrown together as one [CampaignValidationException]; cross-field rules are left to the validator.
 * `{api}` is replaced by `target_profile.api_prefix` once the whole file is mapped (see [expandApiPrefix]).
 */
internal class CampaignYamlMapper(
    private val defaultName: String,
    private val targetOverride: URI?,
    private val actorParser: ActorExpressionParser,
) {
    fun map(
        root: YamlNode,
        sourceHash: String,
    ): Campaign {
        val lines = collectSourceLines(root)
        val reader = YamlReader(lines)
        val campaign = Reading(reader).campaign(root, sourceHash)
        val issues = reader.issues
        if (issues.isNotEmpty()) throw CampaignValidationException(issues)
        // Every path that yields no campaign records a problem first; reaching this without one is a mapper bug.
        return checkNotNull(campaign) { "campaign mapping produced neither a campaign nor an issue" }
            .copy(sourceLines = lines)
            .expandApiPrefix()
    }

    /** One mapping pass over one file. */
    private inner class Reading(
        private val reader: YamlReader,
    ) {
        fun campaign(
            root: YamlNode,
            sourceHash: String,
        ): Campaign? {
            if (root.plain() == null) return reader.problem(SourceLines.ROOT, "the campaign file is empty")
            val top = reader.map(root, SourceLines.ROOT, ROOT_KEYS) ?: return null
            val settings = settings(top)
            val target = top.map("target_profile", TARGET_PROFILE_KEYS)?.let(::targetProfile) ?: TargetProfile.DEFAULT
            val setup = steps(top, "setup", StepPhase.SETUP)
            val steps = steps(top, "steps", StepPhase.MAIN)
            val coverage = coverage(top)
            val dbChecks = dbChecks(top)
            return Campaign(settings ?: return null, target, setup, steps, sourceHash, coverage = coverage, dbChecks = dbChecks)
        }

        /** `db_checks:`: `{name, source, query, params, expect, within_s}` each, made once at the end of the run. */
        private fun dbChecks(top: YamlFields): List<DbCheck> {
            val items = reader.list(top.valued(DB_CHECKS), top.pathOf(DB_CHECKS)) ?: return emptyList()
            return items.mapNotNull { item ->
                val fields = reader.map(item.node, item.path, DB_CHECK_KEYS) ?: return@mapNotNull null
                val name = fields.text("name", required = true)
                val note = fields.valued(KNOWN_ISSUE)?.let { knownIssue(it, fields.pathOf(KNOWN_ISSUE)) }
                val spec = db(fields, item.path)?.copy(knownIssue = note)
                if (name != null && spec != null) DbCheck(name.trim(), spec, item.line) else null
            }
        }

        /** `coverage:`: plain lines naming what the scenario leaves unchecked. */
        private fun coverage(top: YamlFields): List<String> {
            val lines = top.textList(COVERAGE) ?: return emptyList()
            if (lines.size > Campaign.MAX_COVERAGE_LINES) {
                reader.problem(COVERAGE, "'$COVERAGE' has ${lines.size} lines; at most ${Campaign.MAX_COVERAGE_LINES}")
            }
            lines.forEachIndexed { index, line ->
                if (line.isBlank() || line.length > Campaign.MAX_COVERAGE_CHARS || '\n' in line) {
                    reader.problem("$COVERAGE[$index]", "'$COVERAGE' lines are 1 to ${Campaign.MAX_COVERAGE_CHARS} characters on one line")
                }
            }
            return lines.map { it.trim() }
        }

        // ---- campaign ----

        private fun settings(top: YamlFields): CampaignSettings? {
            val fields = top.map("campaign", SETTINGS_KEYS, required = true) ?: return null
            val target = target(fields)
            val testers = fields.int("testers", required = true)
            val seed = fields.long("seed", required = true)
            val names = fields.textList("names") ?: emptyList()
            val tenant = tenant(fields)
            val roles = if (tenant == Tenant.NONE) ownRoles(fields) else roles(fields)
            val departments = fields.textList("departments", required = tenant == Tenant.COMPANY) ?: emptyList()
            val registration = if (tenant == Tenant.NONE) gates(fields, testers) else registration(fields, roles)
            val budget = budget(fields)
            val onFail = onFail(fields) ?: OnFail.CONTINUE
            val name = fields.text("name") ?: defaultName
            val pacing = fields.map("pacing", PACING_KEYS)?.let(::pacing) ?: Pacing.NONE
            return CampaignSettings(
                target = target ?: return null,
                testers = testers ?: return null,
                seed = seed ?: return null,
                names = names,
                roles = roles ?: return null,
                departments = departments,
                registration = registration ?: return null,
                budget = budget ?: return null,
                onFail = onFail,
                name = name,
                pacing = pacing,
                tenant = tenant,
                waveSize = fields.int("wave_size", required = false),
                beforeRun = commands(fields, "before_run"),
                afterRun = commands(fields, "after_run"),
            )
        }

        private fun commands(
            fields: YamlFields,
            key: String,
        ): List<LocalCommand> {
            val node = fields.get(key) ?: return emptyList()
            if (node is YamlScalar) {
                val program = node.content.trim()
                if (program.isEmpty()) {
                    reader.problem(fields.pathOf(key), "${fields.pathOf(key)} is empty")
                    return emptyList()
                }
                return listOf(LocalCommand(listOf(program)))
            }
            val items = reader.list(node, fields.pathOf(key)) ?: return emptyList()
            return items.mapNotNull(::command)
        }

        private fun command(item: YamlItem): LocalCommand? {
            val node = item.node ?: return reader.problem(item.path, "${item.path} has no value")
            val argv =
                when (node) {
                    is YamlScalar -> {
                        listOf(node.content)
                    }

                    is YamlList -> {
                        node.items.map { element ->
                            val scalar = element.plain() as? YamlScalar
                            if (scalar == null) {
                                reader.problem(item.path, "${item.path} arguments are single values")
                                return null
                            }
                            scalar.content
                        }
                    }

                    else -> {
                        return reader.problem(item.path, "${item.path} is a program or a list of arguments")
                    }
                }
            if (argv.isEmpty() || argv.any { it.isBlank() }) {
                return reader.problem(item.path, "${item.path} needs a program")
            }
            return LocalCommand(argv)
        }

        private fun tenant(fields: YamlFields): Tenant {
            val raw = fields.text("tenant") ?: return Tenant.COMPANY
            return Tenant.fromKey(raw)
                ?: reader.problem(fields.pathOf("tenant"), "'${fields.pathOf("tenant")}' must be company or none, was '$raw'")
                ?: Tenant.COMPANY
        }

        /** `tenant: none`: the campaign names its own roles (`roles: {editor: 2, reader: 3}`), in the order written. */
        private fun ownRoles(fields: YamlFields): RoleQuota? {
            val node = fields.required("roles") ?: return null
            val path = fields.pathOf("roles")
            val written =
                (node as? YamlMap)
                    ?.entries
                    ?.keys
                    ?.map { it.content }
                    .orEmpty()
            written.filterNot(Role::isValidKey).forEach {
                reader.problem(
                    childPath(path, it),
                    "'$it' in $path is not a role name (lowercase letters, digits, '_' and '-', starting with a letter)",
                )
            }
            val valid = written.filter(Role::isValidKey)
            val roles = reader.map(node, path, valid.toSet()) ?: return null
            val counts = linkedMapOf<Role, Int>()
            valid.forEach { key -> counts[Role.fromKey(key) ?: return null] = roles.int(key, required = true) ?: return null }
            if (counts.isEmpty()) return reader.problem(path, "$path must name at least one role, e.g. {user: 3}")
            return RoleQuota.of(counts)
        }

        /** `tenant: none`: how testers pass the gate (`self`, `login`, `guest`); omitted, everyone signs up. */
        private fun gates(
            fields: YamlFields,
            testers: Int?,
        ): RegistrationQuota? {
            if (!fields.has("registration")) return RegistrationQuota.selfSignUp(testers ?: return null)
            val gates = fields.map("registration", GATE_KEYS) ?: return null
            return RegistrationQuota(
                invite = 0,
                companyCode = 0,
                self = gates.int("self", required = false) ?: 0,
                login = gates.int("login", required = false) ?: 0,
                guest = gates.int("guest", required = false) ?: 0,
            )
        }

        private fun pacing(fields: YamlFields): Pacing =
            Pacing(
                startStagger = fields.long("start_stagger_ms", required = false)?.milliseconds ?: Pacing.NONE.startStagger,
                maxParallelActors = fields.int("max_parallel_actors", required = false),
                actionGap = fields.long("action_gap_ms", required = false)?.milliseconds ?: Pacing.NONE.actionGap,
            )

        private fun target(fields: YamlFields): URI? {
            val path = fields.pathOf("target")
            val fromFile =
                fields.text("target")?.let { raw ->
                    try {
                        URI(raw.trim())
                    } catch (e: URISyntaxException) {
                        reader.problem(path, "'$path' is not a valid URL: ${e.reason}")
                    }
                }
            if (targetOverride == null && fromFile == null && !fields.has("target")) {
                reader.problem(fields.path, "missing required key 'target' in 'campaign' (or pass a target override)")
            }
            return targetOverride ?: fromFile
        }

        private fun roles(fields: YamlFields): RoleQuota? {
            val roles = fields.map("roles", ROLE_KEYS, required = true) ?: return null
            val admin = roles.int("admin", required = true)
            val manager = roles.int("manager", required = true)
            val employee = roles.int("employee", required = true)
            return RoleQuota(admin ?: return null, manager ?: return null, employee ?: return null)
        }

        /**
         * Omitted: non-admins split evenly, the invitation side taking the odd one, but every manager is invited
         * (managers always join by invitation, see [RegistrationQuota]).
         */
        private fun registration(
            fields: YamlFields,
            roles: RoleQuota?,
        ): RegistrationQuota? {
            if (!fields.has("registration")) {
                roles ?: return null
                val nonAdmins = roles.manager + roles.employee
                val invite = maxOf(roles.manager, (nonAdmins + 1) / 2)
                return RegistrationQuota(invite = invite, companyCode = nonAdmins - invite)
            }
            val registration = fields.map("registration", REGISTRATION_KEYS) ?: return null
            val invite = registration.int("invite", required = true)
            val companyCode = registration.int("company_code", required = true)
            return RegistrationQuota(invite ?: return null, companyCode ?: return null)
        }

        private fun budget(fields: YamlFields): Budget? {
            val budget = fields.map("budget", BUDGET_KEYS, required = true) ?: return null
            val maxSteps = budget.int("max_steps_per_agent", required = true)
            val maxMinutes = budget.int("max_minutes", required = true)
            val maxCost = budget.double("max_cost_usd")
            return Budget(maxSteps ?: return null, maxMinutes ?: return null, maxCost)
        }

        private fun onFail(fields: YamlFields): OnFail? {
            val raw = fields.text("on_fail") ?: return null
            return OnFail.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
                ?: reader.problem(fields.pathOf("on_fail"), "'${fields.pathOf("on_fail")}' must be continue or abort, was '$raw'")
        }

        // ---- target profile ----

        private fun targetProfile(fields: YamlFields): TargetProfile =
            TargetProfile(
                paths = textMap(fields, "paths"),
                selectors = textMap(fields, "selectors"),
                idSources = idSources(fields),
                flows = TargetProfile.DEFAULT_FLOWS + FlowYamlReading(reader).flows(fields["flows"], fields.pathOf("flows")),
                localStorage = textMap(fields, "local_storage"),
                dismiss = fields.textList("dismiss").orEmpty(),
                apiPrefix = fields.text("api_prefix")?.trim() ?: TargetProfile.DEFAULT_API_PREFIX,
                visual =
                    fields.map("visual", VISUAL_KEYS)?.let { visual -> VisualProfile(mask = visual.textList("mask").orEmpty()) }
                        ?: VisualProfile.NONE,
                namesUser = fields.bool("names_user") ?: true,
            )

        private fun textMap(
            fields: YamlFields,
            key: String,
        ): Map<String, String> {
            val node = fields[key] ?: return emptyMap()
            val path = fields.pathOf(key)
            if (node !is YamlMap) return reader.problem(path, "'$path' must be a map of names to values") ?: emptyMap()
            return node.entries.entries
                .mapNotNull { (name, value) ->
                    val valuePath = childPath(path, name.content)
                    val plain = value.plain()
                    val text = if (plain == null) reader.problem(valuePath, "'$valuePath' is empty") else reader.text(plain, valuePath)
                    text?.let { name.content to it }
                }.toMap()
        }

        private fun idSources(fields: YamlFields): Map<String, IdSource> {
            val node = fields["id_sources"] ?: return emptyMap()
            val path = fields.pathOf("id_sources")
            if (node !is YamlMap) return reader.problem(path, "'$path' must be a map of event names to id sources") ?: emptyMap()
            return node.entries.entries
                .mapNotNull { (event, value) ->
                    idSource(value.plain(), childPath(path, event.content))?.let { event.content to it }
                }.toMap()
        }

        private fun idSource(
            node: YamlNode?,
            path: String,
        ): IdSource? {
            if (node == null) return reader.problem(path, "'$path' needs an id source (${ID_SOURCE_KEYS.joinToString(", ")})")
            val fields = reader.map(node, path, ID_SOURCE_KEYS) ?: return null
            val kinds = fields.keys.filter { it in ID_SOURCE_KEYS }
            if (kinds.size != 1) {
                return reader.problem(path, "'$path' needs exactly one of ${ID_SOURCE_KEYS.joinToString(", ")}, found ${kinds.size}")
            }
            return when (val kind = kinds.single()) {
                "url_regex" -> {
                    fields.text(kind, required = true)?.let { IdSource.UrlRegex(it) }
                }

                "oracle" -> {
                    fields.map(kind, ORACLE_ID_KEYS, required = true)?.let { oracle ->
                        val oraclePath = oracle.text("path", required = true)
                        val field = oracle.text("field", required = true)
                        if (oraclePath != null && field != null) IdSource.OracleField(oraclePath, field) else null
                    }
                }

                "link" -> {
                    fields.map(kind, LINK_ID_KEYS, required = true)?.let { link ->
                        val text = link.text("text", required = true)
                        val regex = link.text("regex", required = true)
                        if (text != null && regex != null) IdSource.RowLink(text, regex) else null
                    }
                }

                "dom" -> {
                    fields.map(kind, DOM_ID_KEYS, required = true)?.let { dom ->
                        val selector = dom.text("selector", required = true)
                        val attribute = dom.text("attribute", required = true)
                        if (selector != null && attribute != null) IdSource.DomAttribute(selector, attribute) else null
                    }
                }

                else -> {
                    agentReport(fields, kind)
                }
            }
        }

        /** `agent: true` is the only accepted form; it marks the id as reported by the agent itself. */
        private fun agentReport(
            fields: YamlFields,
            key: String,
        ): IdSource? {
            val path = fields.pathOf(key)
            return when (fields.bool(key)) {
                true -> IdSource.AgentReport
                false -> reader.problem(path, "'$path' can only be true")
                null -> if (fields.has(key)) null else reader.problem(path, "'$path' needs the value true")
            }
        }

        // ---- steps ----

        private fun steps(
            top: YamlFields,
            key: String,
            phase: StepPhase,
        ): List<ScenarioStep> {
            val items = reader.list(top[key], top.pathOf(key)) ?: return emptyList()
            return items.mapIndexedNotNull { index, item ->
                if (item.node == null) {
                    reader.problem(item.path, "'${item.path}' is an empty step")
                } else {
                    step(item, phase, index + 1)
                }
            }
        }

        private fun step(
            item: YamlItem,
            phase: StepPhase,
            ordinal: Int,
        ): ScenarioStep? {
            val fields = reader.map(item.node, item.path, STEP_KEYS) ?: return null
            val id = fields.text("id") ?: "${if (phase == StepPhase.SETUP) "setup" else "step"}-$ordinal"
            val actors = actors(fields)
            val action = action(fields)
            val emits = fields.valued("emits")?.let { emits(it, fields.pathOf("emits")) }
            val waitFor = fields.valued("wait_for")?.let { waitFor(it, fields.pathOf("wait_for")) }
            val parallel = fields.bool("parallel") ?: false
            val onFail = onFail(fields)
            val assertions = assertions(fields)
            val screen = screen(fields)
            return ScenarioStep(
                id = id,
                phase = phase,
                actors = actors ?: return null,
                action = action ?: return null,
                emits = emits,
                waitFor = waitFor,
                parallel = parallel,
                assertions = assertions,
                onFail = onFail,
                line = item.line,
                screen = screen,
            )
        }

        private fun screen(fields: YamlFields): ScreenSize? {
            val written = fields.text("screen") ?: return null
            val path = fields.pathOf("screen")
            val sides = ScreenSize.SIDES
            return ScreenSize.parse(written)
                ?: reader.problem(
                    path,
                    "'$path' must be a window size such as 390x844, each side ${sides.first} to ${sides.last}, was '$written'",
                )
        }

        private fun actors(fields: YamlFields): ActorExpression? {
            val node = fields.required("actor") ?: return null
            val path = fields.pathOf("actor")
            val line = reader.lineOf(path)
            return try {
                when (node) {
                    is YamlScalar -> {
                        actorParser.parse(node.content, line)
                    }

                    is YamlList -> {
                        val items = reader.textList(node, path) ?: return null
                        actorParser.parseList(items, line)
                    }

                    else -> {
                        reader.problem(path, "'$path' must be an actor expression or a list of them")
                    }
                }
            } catch (e: CampaignValidationException) {
                reader.addAll(e.issues)
                null
            }
        }

        private fun action(fields: YamlFields): StepAction? =
            when {
                fields.declares("do") && fields.declares("run") -> {
                    reader.problem(fields.path, "'${fields.path}' has both do and run; use one of them")
                }

                fields.declares("do") -> {
                    fields.valued("do")?.let { reader.text(it, fields.pathOf("do")) }?.let { StepAction.Do(it) }
                }

                fields.declares("run") -> {
                    fields.valued("run")?.let { run(it, fields.pathOf("run")) }
                }

                else -> {
                    StepAction.None
                }
            }

        private fun run(
            node: YamlNode,
            path: String,
        ): StepAction.Run? {
            if (node is YamlScalar) return StepAction.Run(node.content)
            val fields = reader.map(node, path, RUN_KEYS) ?: return null
            val function = fields.text("function", required = true)
            val args = fields["args"]?.let { runArgs(it, fields.pathOf("args")) } ?: emptyMap()
            return function?.let { StepAction.Run(it, args) }
        }

        private fun runArgs(
            node: YamlNode,
            path: String,
        ): Map<String, String>? {
            if (node !is YamlMap) return reader.problem(path, "'$path' must be a map of argument names to values")
            return node.entries.entries
                .mapNotNull { (name, value) ->
                    val argPath = childPath(path, name.content)
                    val plain = value.plain()
                    val text = if (plain == null) reader.problem(argPath, "'$argPath' has no value") else reader.text(plain, argPath)
                    text?.let { name.content to it }
                }.toMap()
        }

        private fun emits(
            node: YamlNode,
            path: String,
        ): EmitSpec? {
            if (node is YamlScalar) return EmitSpec(node.content, null)
            val fields = reader.map(node, path, EMITS_KEYS) ?: return null
            val event = fields.text("event", required = true)
            val idSource = fields["id_from"]?.let { idSource(it, fields.pathOf("id_from")) }
            if (fields.has("id_from") && idSource == null) return null
            val request = requestPattern(fields, "POST .*/announcements")
            if (fields.declares("request") && request == null) return null
            return event?.let { EmitSpec(it, idSource, request) }
        }

        /** `request: "<METHOD> <path regex>"` of [fields], or null (reported when it is given but malformed). */
        private fun requestPattern(
            fields: YamlFields,
            example: String,
        ): RequestPattern? {
            val requestPath = fields.pathOf("request")
            return fields.valued("request")?.let { reader.text(it, requestPath) }?.let { raw ->
                RequestPattern.parse(raw)
                    ?: reader.problem(requestPath, "'$requestPath' must be \"<METHOD> <path regex>\", e.g. \"$example\", was '$raw'")
            }
        }

        private fun waitFor(
            node: YamlNode,
            path: String,
        ): WaitForSpec? {
            if (node is YamlScalar) return WaitForSpec(node.content, DEFAULT_WAIT_TIMEOUT)
            val fields = reader.map(node, path, WAIT_FOR_KEYS) ?: return null
            val event = fields.text("event", required = true)
            val timeout = fields.seconds("timeout_s") ?: DEFAULT_WAIT_TIMEOUT
            return event?.let { WaitForSpec(it, timeout) }
        }

        // ---- assertions ----

        private fun assertions(fields: YamlFields): List<AssertionSpec> {
            val items = reader.list(fields.valued("assert"), fields.pathOf("assert")) ?: return emptyList()
            return items.mapNotNull(::assertion)
        }

        private fun assertion(item: YamlItem): AssertionSpec? {
            val node = item.node
            val checks = (node as? YamlMap)?.entries?.filterKeys { it.content != KNOWN_ISSUE }
            if (checks?.size != 1) {
                return reader.problem(
                    item.path,
                    "'${item.path}' must be a single assertion such as '- visible_text: {text: ...}' " +
                        "(one of ${ASSERTION_TYPES.joinToString(", ")})",
                )
            }
            val (key, value) = checks.entries.single()
            val spec = check(key.content, value, item.path) ?: return null
            val note =
                node.entries.entries
                    .firstOrNull { it.key.content == KNOWN_ISSUE }
                    ?: return spec
            return knownIssue(note.value.plain(), childPath(item.path, KNOWN_ISSUE))?.let(spec::withKnownIssue)
        }

        /** The note beside one check, `known_issue: {id, reason, until}`: every key is required ([KnownIssue]). */
        private fun knownIssue(
            node: YamlNode?,
            path: String,
        ): KnownIssue? {
            val fields = body(node, path, KNOWN_ISSUE_KEYS) ?: return null
            val id = fields.text("id", required = true)
            val reason = fields.text("reason", required = true)
            val until = fields.text("until", required = true) ?: return null
            val day =
                try {
                    LocalDate.parse(until.trim())
                } catch (_: DateTimeParseException) {
                    return reader.problem(fields.pathOf("until"), "'$path.until' must be a day such as 2027-01-31, was '$until'")
                }
            return if (id != null && reason != null) KnownIssue(id.trim(), reason.trim(), day) else null
        }

        private fun check(
            type: String,
            value: YamlNode,
            itemPath: String,
        ): AssertionSpec? {
            val path = childPath(itemPath, type)
            val body = value.plain()
            return when (type) {
                "visible_text" -> visibleText(body, path)
                "not_visible" -> notVisible(body, path)
                "oracle" -> oracle(body, path)
                "http_status" -> httpStatus(body, path)
                "count" -> count(body, path)
                "saved_once" -> savedOnce(body, path)
                "download" -> download(body, path)
                "in_view" -> inView(body, path)
                "latency_max" -> latencyMax(body, path)
                "only_one_succeeds" -> onlyOneSucceeds(body, path)
                "sql" -> sql(body, path)
                "db" -> body(body, path, DB_KEYS)?.let { db(it, path) }
                else -> reader.problem(path, "unknown assertion '$type' (known: ${ASSERTION_TYPES.joinToString(", ")})")
            }
        }

        private fun body(
            node: YamlNode?,
            path: String,
            allowed: Set<String>,
        ): YamlFields? =
            if (node == null) {
                reader.problem(path, "'$path' needs its parameters (${allowed.joinToString(", ")})")
            } else {
                reader.map(node, path, allowed)
            }

        private fun visibleText(
            node: YamlNode?,
            path: String,
        ): AssertionSpec? {
            val fields = body(node, path, VISIBLE_TEXT_KEYS) ?: return null
            val text = fields.text("text", required = true)
            val within = fields.seconds("within_s") ?: DEFAULT_VISIBLE_WITHIN
            val exact = fields.bool("exact") ?: false
            return text?.let { AssertionSpec.VisibleText(it, within, exact = exact) }
        }

        private fun notVisible(
            node: YamlNode?,
            path: String,
        ): AssertionSpec? {
            val fields = body(node, path, NOT_VISIBLE_KEYS) ?: return null
            val text = fields.text("text")
            val selector = fields.text("selector")
            if (fields.has("text") == fields.has("selector")) {
                return reader.problem(path, "'$path' needs exactly one of text or selector")
            }
            if (fields.has("exact") && fields.has("selector")) {
                return reader.problem("$path.exact", "'$path.exact' is for a text, not for a selector")
            }
            val exact = fields.bool("exact") ?: false
            return if (text != null || selector != null) AssertionSpec.NotVisible(text, selector, exact = exact) else null
        }

        private fun oracle(
            node: YamlNode?,
            path: String,
        ): AssertionSpec? {
            val fields = body(node, path, ORACLE_KEYS) ?: return null
            val oraclePath = fields.text("path", required = true)
            val field = fields.text("field")
            val equals = fields.text("equals")
            val contains = fields.text("contains")
            return oraclePath?.let { AssertionSpec.Oracle(it, field, equals, contains) }
        }

        private fun httpStatus(
            node: YamlNode?,
            path: String,
        ): AssertionSpec? {
            val fields = body(node, path, HTTP_STATUS_KEYS) ?: return null
            val requestPath = fields.text("path", required = true)
            val method = fields.text("method")?.trim()?.uppercase() ?: "GET"
            val equals = fields.int("equals", required = true)
            return if (requestPath != null && equals != null) AssertionSpec.HttpStatus(requestPath, method, equals) else null
        }

        private fun count(
            node: YamlNode?,
            path: String,
        ): AssertionSpec? {
            val fields = body(node, path, COUNT_KEYS) ?: return null
            val selector = fields.text("selector", required = true)
            val equals = fields.int("equals", required = true)
            return if (selector != null && equals != null) AssertionSpec.Count(selector, equals) else null
        }

        private fun savedOnce(
            node: YamlNode?,
            path: String,
        ): AssertionSpec? {
            val fields = body(node, path, SAVED_ONCE_KEYS) ?: return null
            val text = fields.text("text", required = true)
            val within = fields.seconds("within_s") ?: DEFAULT_VISIBLE_WITHIN
            return text?.let { AssertionSpec.SavedOnce(it, within) }
        }

        private fun download(
            node: YamlNode?,
            path: String,
        ): AssertionSpec? {
            val fields = body(node, path, DOWNLOAD_KEYS) ?: return null
            val name = fields.text("name_matches")
            val bytes = fields.int("min_bytes", required = false) ?: 1
            return AssertionSpec.Download(name, bytes, fields.seconds("within_s") ?: DEFAULT_VISIBLE_WITHIN)
        }

        /** `in_view: "Pay"`, `in_view: "#pay"`, or the map `{text | selector, within_s}`. */
        private fun inView(
            node: YamlNode?,
            path: String,
        ): AssertionSpec? {
            if (node is YamlScalar) {
                val written = node.content.trim()
                val names = AssertionSpec.InView.isSelector(written)
                return AssertionSpec.InView(written.takeUnless { names }, written.takeIf { names }, DEFAULT_VISIBLE_WITHIN)
            }
            val fields = body(node, path, IN_VIEW_KEYS) ?: return null
            val text = fields.text("text")
            val selector = fields.text("selector")
            if (fields.has("text") == fields.has("selector")) {
                return reader.problem(path, "'$path' needs exactly one of text or selector")
            }
            val within = fields.seconds("within_s") ?: DEFAULT_VISIBLE_WITHIN
            return if (text != null || selector != null) AssertionSpec.InView(text, selector, within) else null
        }

        private fun latencyMax(
            node: YamlNode?,
            path: String,
        ): AssertionSpec? {
            val fields = body(node, path, LATENCY_KEYS) ?: return null
            return fields.int("ms", required = true)?.let { AssertionSpec.LatencyMax(it.milliseconds) }
        }

        private fun sql(
            node: YamlNode?,
            path: String,
        ): AssertionSpec? {
            val fields = body(node, path, SQL_KEYS) ?: return null
            val query = fields.text("query", required = true)
            val equals = fields.text("equals", required = true)
            return if (query != null && equals != null) AssertionSpec.Sql(query, equals) else null
        }

        /** The body of a `db` check or a `db_checks` entry: `{source, query, params, expect: {rows, equals, matches}, within_s}`. */
        private fun db(
            fields: YamlFields,
            path: String,
        ): AssertionSpec.Db? {
            val source = fields.text("source")?.trim()
            val query = fields.text("query", required = true)
            val params = reader.textMap(fields.valued("params"), fields.pathOf("params")).orEmpty()
            val expect = fields.map("expect", DB_EXPECT_KEYS)
            val rows = expect?.int("rows", required = false)
            val equals = expect?.let { reader.textMap(it.valued("equals"), it.pathOf("equals")) }.orEmpty()
            val matches = expect?.let { reader.textMap(it.valued("matches"), it.pathOf("matches")) }.orEmpty()
            val within = fields.seconds("within_s") ?: Duration.ZERO
            if (query == null) return null
            if (within.isNegative()) return reader.problem(fields.pathOf("within_s"), "'$path.within_s' cannot be negative")
            return AssertionSpec.Db(source, query, params, rows, equals, matches, within)
        }

        /** `true`, or the map `{request: "<METHOD> <path regex>", oracle: {path, field, equals}}` (both optional). */
        private fun onlyOneSucceeds(
            node: YamlNode?,
            path: String,
        ): AssertionSpec? {
            if (node is YamlMap) return raceSpec(node, path)
            return when (reader.bool(node, path)) {
                true -> AssertionSpec.OnlyOneSucceeds()
                false -> reader.problem(path, "'$path' can only be true or a map with $RACE_FORM")
                null -> if (node == null) reader.problem(path, "'$path' needs the value true or a map with $RACE_FORM") else null
            }
        }

        private fun raceSpec(
            node: YamlMap,
            path: String,
        ): AssertionSpec? {
            val fields = reader.map(node, path, ONLY_ONE_SUCCEEDS_KEYS) ?: return null
            val request = requestPattern(fields, "POST .+/approve")
            val oracle =
                fields.valued("oracle")?.let { reader.map(it, fields.pathOf("oracle"), RACE_ORACLE_KEYS) }?.let { oracle ->
                    oracle.text("path", required = true)?.let { OracleCondition(it, oracle.text("field"), oracle.text("equals")) }
                }
            if ((fields.declares("request") && request == null) || (fields.declares("oracle") && oracle == null)) return null
            return AssertionSpec.OnlyOneSucceeds(request, oracle)
        }
    }

    private companion object {
        val DEFAULT_WAIT_TIMEOUT = 30.seconds
        val DEFAULT_VISIBLE_WITHIN = 5.seconds

        const val COVERAGE = "coverage"
        const val DB_CHECKS = "db_checks"
        val ROOT_KEYS = linkedSetOf("campaign", "target_profile", "setup", "steps", COVERAGE, DB_CHECKS)
        val SETTINGS_KEYS =
            linkedSetOf(
                "name",
                "target",
                "before_run",
                "after_run",
                "testers",
                "seed",
                "names",
                "roles",
                "departments",
                "registration",
                "budget",
                "on_fail",
                "pacing",
                "tenant",
                "wave_size",
            )
        val GATE_KEYS = linkedSetOf("self", "login", "guest")
        val ROLE_KEYS = linkedSetOf("admin", "manager", "employee")
        val REGISTRATION_KEYS = linkedSetOf("invite", "company_code")
        val BUDGET_KEYS = linkedSetOf("max_steps_per_agent", "max_minutes", "max_cost_usd")
        val PACING_KEYS = linkedSetOf("start_stagger_ms", "max_parallel_actors", "action_gap_ms")
        val TARGET_PROFILE_KEYS =
            linkedSetOf("paths", "selectors", "id_sources", "flows", "local_storage", "dismiss", "api_prefix", "visual", "names_user")
        val VISUAL_KEYS = linkedSetOf("mask")
        val ID_SOURCE_KEYS = linkedSetOf("url_regex", "link", "oracle", "dom", "agent")
        val LINK_ID_KEYS = linkedSetOf("text", "regex")
        val ORACLE_ID_KEYS = linkedSetOf("path", "field")
        val DOM_ID_KEYS = linkedSetOf("selector", "attribute")
        val STEP_KEYS = linkedSetOf("id", "actor", "do", "run", "emits", "wait_for", "parallel", "on_fail", "screen", "assert")
        val RUN_KEYS = linkedSetOf("function", "args")
        val EMITS_KEYS = linkedSetOf("event", "id_from", "request")
        val WAIT_FOR_KEYS = linkedSetOf("event", "timeout_s")
        val ASSERTION_TYPES =
            listOf(
                "visible_text",
                "not_visible",
                "oracle",
                "http_status",
                "count",
                "saved_once",
                "download",
                "in_view",
                "latency_max",
                "only_one_succeeds",
                "sql",
                "db",
            )
        val VISIBLE_TEXT_KEYS = linkedSetOf("text", "within_s", "exact")
        val NOT_VISIBLE_KEYS = linkedSetOf("text", "selector", "exact")
        val ORACLE_KEYS = linkedSetOf("path", "field", "equals", "contains")
        val HTTP_STATUS_KEYS = linkedSetOf("path", "method", "equals")
        val SAVED_ONCE_KEYS = linkedSetOf("text", "within_s")
        val DOWNLOAD_KEYS = linkedSetOf("name_matches", "min_bytes", "within_s")
        val IN_VIEW_KEYS = linkedSetOf("text", "selector", "within_s")
        val COUNT_KEYS = linkedSetOf("selector", "equals")
        val LATENCY_KEYS = linkedSetOf("ms")
        val ONLY_ONE_SUCCEEDS_KEYS = linkedSetOf("request", "oracle")
        val SQL_KEYS = linkedSetOf("query", "equals")
        val DB_KEYS = linkedSetOf("source", "query", "params", "expect", "within_s")
        const val KNOWN_ISSUE = "known_issue"
        val KNOWN_ISSUE_KEYS = linkedSetOf("id", "reason", "until")
        val DB_CHECK_KEYS = linkedSetOf("name") + DB_KEYS + KNOWN_ISSUE
        val DB_EXPECT_KEYS = linkedSetOf("rows", "equals", "matches")
        val RACE_ORACLE_KEYS = linkedSetOf("path", "field", "equals")
        const val RACE_FORM = "request (\"<METHOD> <path regex>\") and/or oracle ({path, field, equals})"
    }
}
