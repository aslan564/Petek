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

package az.petek.campaign.domain

import az.petek.core.model.KnownIssue
import az.petek.core.model.RegistrationMode
import az.petek.core.model.Role
import az.petek.core.security.LocalHosts
import java.net.URI
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException
import kotlin.time.Duration

/**
 * Checks every rule listed on [CampaignValidator] and the following, reporting all issues at once (never just the first):
 *
 * - settings: with `tenant: none` the roles are the campaign's own and the gates (`self`, `login`, `guest`) add up to
 *   the testers, departments are optional; with companies, `testers > 0`, role and registration quotas are non-negative and add up, `registration.invite` covers
 *   every manager (managers always join by invitation: a company-code sign-up makes an employee), departments are
 *   non-empty, unique and addressable by the actor grammar, names are unique, the budget is positive, the target is
 *   an absolute http(s) URL without credentials (messages mask them);
 * - actors: named departments exist and every expression can match at least one tester under the quotas (a manager
 *   is never a company-code joiner, employees get the invitations left after the managers, and a department holds
 *   only the testers the registry deals to it in turn, [DepartmentDealing]);
 * - steps: ids are unique, `do` is not blank, a step without `do`/`run` waits or asserts, `wait_for` names an event
 *   emitted by an earlier step, timeouts are positive and finite, `latency_max` follows a `visible_text` of the same
 *   step that waits for an event (t0), `only_one_succeeds` (once per step) needs a `do`/`run`, `parallel: true` and
 *   actors that can match two or more testers; its `request` is required and names a mutating method (or `*`) and a
 *   regex that compiles, and its `oracle` (checked once for the group) uses no `{self.*}` placeholder; an `emits`
 *   `request` (the write its receivers' latency is measured from) follows the same form;
 * - paths: oracle (also the `only_one_succeeds` oracle), `http_status` and `target_profile.paths` values are `/...`
 *   paths on the target, never other hosts;
 * - id sources: every `target_profile.id_sources` event is emitted by some step, `url_regex` compiles and has a group;
 * - templates use only [Placeholder.SUPPORTED_FORMS]; `{tester.<role>.<n>.<field>}` names a tester the quotas have. In `do`/`run` text and a step's own id source,
 *   `{event.<e>.id}` needs an event emitted by an earlier step; assertions run after the step, so its own `emits` counts.
 *   `{last_id}` is the step's own event only (Faza 24.6): the one it waits for, and in its checks also the one it emits;
 *   a step without either names another step's object with `{event.<e>.id}` (a target profile's id sources too);
 *   `{pass}` and `{date.*}` are allowed in every campaign template (see [Placeholder.Pass], [Placeholder.Date]);
 * - an event other steps wait for or name, emitted by a step up to several testers run, needs one emitter or a race;
 * - flows, `local_storage`, `dismiss`, `api_prefix` and `campaign.pacing` follow [TargetProfileRules].
 *
 * [warnings] (never blocking): a `parallel` step with more actors than `campaign.pacing.max_parallel_actors`, and
 * `{last_id}` in the checks of a step several testers emit whose id source can read a colleague's object (`dom`, or an
 * oracle path that does not name the tester).
 *
 * Issue lines come from [Campaign.sourceLines], falling back to [ScenarioStep.line].
 */
class DefaultCampaignValidator(
    private val templates: TemplateRenderer = DefaultTemplateRenderer(),
) : CampaignValidator {
    override fun validate(
        campaign: Campaign,
        knownRunFunctions: Set<String>,
    ): List<ValidationIssue> = Rules(campaign, knownRunFunctions, templates).check()

    override fun warnings(campaign: Campaign): List<ValidationIssue> = Rules(campaign, emptySet(), templates).warnings()

    /** One validation pass; holds the issues found so far. */
    private class Rules(
        private val campaign: Campaign,
        private val knownRunFunctions: Set<String>,
        private val templates: TemplateRenderer,
    ) {
        private val settings = campaign.settings
        private val issues = mutableListOf<ValidationIssue>()

        /** The target profile's bricks: flows a `run: <name>` step executes (see [Flow]). */
        private val bricks: Map<String, Flow> = campaign.target.flows.filterKeys { it !in FlowNames.ALL }

        /** How many steps emit each event (first-seen order); `wait_for` and `{last_id}` are unambiguous only when it is one. */
        private val emittingSteps: Map<String, Int> =
            campaign.allSteps
                .mapNotNull { it.emits?.event }
                .groupingBy { it }
                .eachCount()
        private val emittedAnywhere: Set<String> get() = emittingSteps.keys

        /** Events other steps depend on: waited for, or named by `{event.<name>.id}` in any template. */
        private val consumedEvents: Set<String> by lazy {
            campaign.allSteps.mapNotNull { it.waitFor?.event }.toSet() +
                campaign.allSteps
                    .flatMap(::stepTemplates)
                    .flatMap { templates.placeholders(it) }
                    .mapNotNull { (Placeholder.parse(it) as? Placeholder.EventId)?.event }
        }

        fun check(): List<ValidationIssue> {
            checkSettings()
            checkTargetProfile()
            checkSteps()
            checkDbChecks()
            return issues.toList()
        }

        /**
         * `db_checks`: unique, short names and the rules of a `db` check. They run once for the whole run, after the
         * steps, so only placeholders that need no tester or event (`{pass}`, `{date.*}`, `{tester.*}`) may be used.
         */
        private fun checkDbChecks() {
            val seen = mutableSetOf<String>()
            campaign.dbChecks.forEachIndexed { index, check ->
                val path = "db_checks[$index]"
                val context = "db_checks '${check.name}'"
                if (check.name.isBlank() || check.name.length > DbCheck.MAX_NAME_CHARS || '\n' in check.name) {
                    report("$path.name", "$path: name must be 1 to ${DbCheck.MAX_NAME_CHARS} characters on one line", check.line)
                }
                if (!seen.add(check.name)) report("$path.name", "$context: another db check has the same name", check.line)
                (
                    DbQuery.problems(
                        check.spec,
                    ) + knownIssueProblems(check.spec.knownIssue)
                ).forEach { report(path, "$context: $it", check.line) }
                DbQuery.templates(check.spec).flatMap { templates.placeholders(it) }.distinct().forEach { name ->
                    when (Placeholder.parse(name)) {
                        is Placeholder.Pass, is Placeholder.Date, is Placeholder.Tester -> {}

                        else -> {
                            report(
                                path,
                                "$context: {$name} needs a tester or an event, but db_checks run once for the whole run " +
                                    "(use {pass}, {date.*} or {tester.<role>.<n>.<field>})",
                                check.line,
                            )
                        }
                    }
                }
            }
        }

        /** A `known_issue` note says which defect it is and what the site does, each on one short line. */
        private fun knownIssueProblems(issue: KnownIssue?): List<String> =
            listOfNotNull(issue?.let { "id" to it.id }, issue?.let { "reason" to it.reason })
                .filter { (_, text) -> text.isBlank() || text.length > KnownIssue.MAX_CHARS || '\n' in text }
                .map { (key, _) -> "known_issue.$key must be 1 to ${KnownIssue.MAX_CHARS} characters on one line" }

        /** Every step with its YAML path (`setup[0]`, `steps[3]`), in the order the run performs them. */
        private val located: List<Pair<String, ScenarioStep>> =
            campaign.setup.mapIndexed { i, step -> "setup[$i]" to step } +
                campaign.steps.mapIndexed { i, step -> "steps[$i]" to step }

        /** Valid, but likely not what the owner meant (Faza 24.15), step by step: never blocks a run. */
        fun warnings(): List<ValidationIssue> =
            located.flatMap { (path, step) ->
                listOfNotNull(pacingWarning(path, step), sharedIdSourceWarning(path, step), refusalWarning(path, step))
            } +
                unusedBrickWarnings()

        /** A site refuses a wrong password too, so a refusal without its words may pass for the wrong reason. */
        private fun refusalWarning(
            path: String,
            step: ScenarioStep,
        ): ValidationIssue? {
            val action = step.action as? StepAction.Run ?: return null
            if (!action.expectsRefusedLogin || !action.args[LoginArgs.MESSAGE].isNullOrBlank()) return null
            return ValidationIssue(
                campaign.sourceLines.lineOf("$path.run") ?: step.line,
                "step '${step.id}' passes on any sign-in error, a mistyped password's too; give ${LoginArgs.MESSAGE} with " +
                    "words only the expected refusal shows",
            )
        }

        /**
         * A brick no step runs: fine in a target profile several campaigns share, but in a single campaign often a
         * misnamed built-in flow or a step that calls it by another name.
         */
        private fun unusedBrickWarnings(): List<ValidationIssue> {
            val run = campaign.allSteps.mapNotNull { (it.action as? StepAction.Run)?.function }.toSet()
            return bricks.keys.filterNot { it in run }.map { brick ->
                val path = "target_profile.flows.$brick"
                ValidationIssue(
                    campaign.sourceLines.lineOf(path),
                    "flow '$brick' is a brick (not one of the built-in flows ${FlowNames.ALL.joinToString(", ")}) and no step runs it",
                )
            }
        }

        /**
         * A `parallel` step (every race) starts all its actors at the same instant and so ignores
         * `campaign.pacing.max_parallel_actors`: with more actors than the limit, the site may turn the extra ones away
         * (429) exactly where the race needs every racer.
         */
        private fun pacingWarning(
            path: String,
            step: ScenarioStep,
        ): ValidationIssue? {
            val limit = settings.pacing.maxParallelActors ?: return null
            val actors = maxMatches(step.actors)
            if (!step.parallel || actors <= limit) return null
            val what = if (step.assertions.any { it is AssertionSpec.OnlyOneSucceeds }) "race" else "parallel step"
            return ValidationIssue(
                campaign.sourceLines.lineOf("$path.parallel") ?: step.line,
                "$what '${step.id}' starts up to $actors testers at the same instant, more than " +
                    "campaign.pacing.max_parallel_actors ($limit): a parallel step ignores the limit so its actors start " +
                    "together, and the site may refuse the extra ones (429); give it fewer actors or raise the limit",
            )
        }

        /**
         * `{last_id}` in the checks of a step that several testers emit is meant to be each tester's own object (Faza
         * 24.6), but an id read from the tester's page (`dom`, e.g. the first item of a list) or from an oracle path
         * that does not name the tester (`/test/tickets/latest`) can be a colleague's object made at the same moment:
         * the check then tests the colleague's object twice and the tester's own never. Only a source scoped to the
         * tester is safe: the URL the tester's own write led to (`url_regex`), an oracle path with a placeholder naming
         * the tester ([Placeholder.TESTER_SCOPED_SELF_FIELDS]), which the harness fills in before it asks, or the agent's
         * own report. A `dom` selector never is: the harness reads it as written, so a placeholder in it is not filled in
         * and names nobody. A race is left out: only its winner emits. An event other steps consume from several
         * emitters is an error already.
         */
        private fun sharedIdSourceWarning(
            path: String,
            step: ScenarioStep,
        ): ValidationIssue? {
            val emits = step.emits ?: return null
            if (step.assertions.any { it is AssertionSpec.OnlyOneSucceeds }) return null
            val emitters = maxMatches(step.actors)
            if (emitters < 2 || !usesLastIdInChecks(step)) return null
            val own = emits.idSource
            val source = own ?: campaign.target.idSource(emits.event) ?: return null
            val read = sharedSourceText(source) ?: return null
            val declared = if (own != null) "emits.id_from" else "target_profile.id_sources.${emits.event}"
            val unfilled =
                (source as? IdSource.DomAttribute)
                    ?.let { templates.placeholders(it.selector) }
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { names ->
                        "; the harness reads a dom selector as written, so ${names.joinToString { "{$it}" }} in it is not " +
                            "filled in and names nobody"
                    }.orEmpty()
            return ValidationIssue(
                campaign.sourceLines.lineOf(if (own != null) "$path.emits.id_from" else "$path.emits") ?: step.line,
                "step '${step.id}': {last_id} in its checks is the id of each tester's '${emits.event}' object, read from " +
                    "$read ($declared), but up to $emitters testers emit it here, so a tester can read a colleague's object " +
                    "made at the same moment and check it instead of its own; read the id from the tester's own write: " +
                    "url_regex on the page it lands on, or an oracle path naming the tester, e.g. " +
                    "/test/<objects>/latest?by={self.email}$unfilled",
            )
        }

        private fun usesLastIdInChecks(step: ScenarioStep): Boolean =
            step.assertions
                .flatMap(::assertionTemplates)
                .flatMap { templates.placeholders(it) }
                .any { Placeholder.parse(it) == Placeholder.LastId }

        /** How [source] reads an id that need not be the tester's own (`dom '<selector>'`), or null when it is scoped to the tester. */
        private fun sharedSourceText(source: IdSource): String? =
            when (source) {
                is IdSource.DomAttribute -> {
                    "dom '${source.selector}' (${source.attribute})"
                }

                is IdSource.OracleField -> {
                    "oracle '${source.path}' (${source.field})".takeUnless { namesTester(source.path) }
                }

                is IdSource.UrlRegex, is IdSource.RowLink, IdSource.AgentReport -> {
                    null
                }
            }

        /** Whether an oracle [path] names one tester: the harness renders it for each tester before it asks. */
        private fun namesTester(path: String): Boolean =
            templates.placeholders(path).any {
                (Placeholder.parse(it) as? Placeholder.Self)?.field in Placeholder.TESTER_SCOPED_SELF_FIELDS
            }

        private fun report(
            path: String,
            message: String,
            fallbackLine: Int? = null,
        ) {
            issues += ValidationIssue(campaign.sourceLines.lineOf(path) ?: fallbackLine, message)
        }

        // ---- settings ----

        private fun checkSettings() {
            if (settings.name.isBlank()) report("campaign.name", "campaign.name must not be blank")
            checkTarget(settings.target)
            if (settings.testers <= 0) report("campaign.testers", "campaign.testers must be positive, was ${settings.testers}")
            checkRoles()
            if (settings.tenant == Tenant.COMPANY) {
                checkRegistration()
                checkDepartments()
            } else {
                checkGates()
                if (settings.departments.isNotEmpty()) checkDepartments()
            }
            checkNames()
            if (settings.budget.maxStepsPerAgent <= 0) {
                report(
                    "campaign.budget.max_steps_per_agent",
                    "campaign.budget.max_steps_per_agent must be positive, was ${settings.budget.maxStepsPerAgent}",
                )
            }
            settings.waveSize?.takeIf { it < 1 }?.let {
                report("campaign.wave_size", "campaign.wave_size must be at least 1, was $it")
            }
            if (settings.budget.maxMinutes <= 0) {
                report("campaign.budget.max_minutes", "campaign.budget.max_minutes must be positive, was ${settings.budget.maxMinutes}")
            }
            settings.budget.maxCostUsd?.takeIf { it <= 0.0 }?.let {
                report("campaign.budget.max_cost_usd", "campaign.budget.max_cost_usd must be positive, was $it")
            }
            val localOnly =
                settings.beforeRun.isNotEmpty() ||
                    settings.afterRun.isNotEmpty() ||
                    campaign.allSteps.any { step -> step.assertions.any { it is AssertionSpec.Sql || it is AssertionSpec.Db } } ||
                    campaign.dbChecks.isNotEmpty()
            if (localOnly && !LocalHosts.isLocal(settings.target.host.orEmpty())) {
                report(
                    "campaign.target",
                    "before_run, after_run, sql, db and db_checks run only when campaign.target is a loopback or private host",
                )
            }
            settings.beforeRun.forEachIndexed { index, command -> checkCommand("campaign.before_run[$index]", command) }
            settings.afterRun.forEachIndexed { index, command -> checkCommand("campaign.after_run[$index]", command) }
        }

        private fun checkCommand(
            path: String,
            command: LocalCommand,
        ) {
            if (command.argv.isEmpty() || command.argv.any { it.isBlank() }) {
                report(path, "$path needs a program and arguments that are not blank")
            }
        }

        private fun checkTarget(target: URI) {
            val scheme = target.scheme?.lowercase()
            if (!target.isAbsolute || scheme !in WEB_SCHEMES || target.host.isNullOrBlank()) {
                report("campaign.target", "campaign.target must be an absolute http(s) URL with a host, was '${redacted(target)}'")
            }
            if (target.rawAuthority?.contains('@') == true) {
                report(
                    "campaign.target",
                    "campaign.target must not contain credentials ('user:password@'); the target is copied into run records " +
                        "and reports, was '${redacted(target)}'",
                )
            }
        }

        private fun checkRoles() {
            val roles = settings.roles
            roles.counts.filterValues { it < 0 }.forEach { (role, count) ->
                report("campaign.roles.${role.key}", "campaign.roles.${role.key} must not be negative, was $count")
            }
            if (settings.tenant == Tenant.COMPANY && roles.others.isNotEmpty()) {
                report(
                    "campaign.roles",
                    "campaign.roles may only be admin, manager and employee on a site with companies " +
                        "(found ${roles.others.keys.joinToString(", ")}); set campaign.tenant: none for a site with its own roles",
                )
            }
            if (settings.testers > 0 && roles.total != settings.testers) {
                val parts = roles.counts.filter { (role, count) -> count != 0 || (role.isCompanyRole && settings.tenant == Tenant.COMPANY) }
                report(
                    "campaign.roles",
                    "roles add up to ${roles.total} (${parts.entries.joinToString(" + ") { "${it.key.key} ${it.value}" }}) " +
                        "but campaign.testers is ${settings.testers}",
                )
            }
        }

        /** `tenant: none`: the gates are non-negative and every tester passes exactly one. */
        private fun checkGates() {
            val registration = settings.registration
            RegistrationMode.GATES.filter { registration.count(it) < 0 }.forEach {
                report(
                    "campaign.registration.${it.key}",
                    "campaign.registration.${it.key} must not be negative, was ${registration.count(it)}",
                )
            }
            if (registration.invite != 0 || registration.companyCode != 0) {
                report("campaign.registration", "invite and company_code need companies; with tenant: none use self, login and guest")
            }
            if (settings.testers > 0 && registration.gates != settings.testers) {
                report(
                    "campaign.registration",
                    "registration adds up to ${registration.gates} (self ${registration.self} + login ${registration.login} + " +
                        "guest ${registration.guest}) but campaign.testers is ${settings.testers}",
                )
            }
        }

        private fun checkRegistration() {
            val registration = settings.registration
            if (registration.invite < 0) {
                report("campaign.registration.invite", "campaign.registration.invite must not be negative, was ${registration.invite}")
            }
            if (registration.companyCode < 0) {
                report(
                    "campaign.registration.company_code",
                    "campaign.registration.company_code must not be negative, was ${registration.companyCode}",
                )
            }
            val nonAdmins = settings.roles.manager + settings.roles.employee
            val joining = registration.invite + registration.companyCode
            if (joining != nonAdmins) {
                report(
                    "campaign.registration",
                    "registration adds up to $joining (invite ${registration.invite} + company_code ${registration.companyCode}) " +
                        "but there are $nonAdmins non-admin testers (manager ${settings.roles.manager} + " +
                        "employee ${settings.roles.employee})",
                )
            }
            val managers = settings.roles.manager
            if (managers >= 0 && registration.invite in 0 until managers) {
                report(
                    "campaign.registration.invite",
                    "campaign.registration.invite is ${registration.invite} but must be at least roles.manager ($managers): " +
                        "managers always join by invitation, because a company-code sign-up becomes an employee on the target",
                )
            }
        }

        private fun checkDepartments() {
            if (settings.departments.isEmpty()) {
                report("campaign.departments", "campaign.departments must list at least one department")
            }
            val seen = mutableMapOf<String, String>()
            settings.departments.forEachIndexed { index, department ->
                val path = "campaign.departments[$index]"
                when {
                    department.isBlank() -> {
                        report(path, "campaign.departments[$index] is blank")
                    }

                    department.any { it in DefaultActorExpressionParser.RESERVED_CHARS } -> {
                        report(
                            path,
                            "department '$department' contains one of ${DefaultActorExpressionParser.RESERVED_CHARS}, " +
                                "so actor expressions cannot name it",
                        )
                    }

                    else -> {
                        seen.put(department.trim().lowercase(), department)?.let { first ->
                            report(path, "department '$department' is listed twice (as '$first' before)")
                        }
                    }
                }
            }
        }

        private fun checkNames() {
            val seen = mutableSetOf<String>()
            settings.names.forEachIndexed { index, name ->
                val path = "campaign.names[$index]"
                when {
                    name.isBlank() -> report(path, "campaign.names[$index] is blank")
                    !seen.add(name.trim().lowercase()) -> report(path, "name '$name' is listed twice in campaign.names")
                }
            }
        }

        // ---- target profile ----

        private fun checkTargetProfile() {
            // The profile's templates run inside the step that uses them, so `{last_id}` is that step's own event there.
            val anyStep = EventScope(emittedAnywhere, "any step", lastIdEvent = USING_STEP)
            campaign.target.paths.forEach { (key, value) ->
                val path = "target_profile.paths.$key"
                relativePathProblem(value)?.let { report(path, "$path $it") }
                checkTemplate(value, path, path, anyStep, fallbackLine = null)
            }
            campaign.target.selectors.forEach { (key, value) ->
                val path = "target_profile.selectors.$key"
                if (value.isBlank()) report(path, "$path must not be blank")
                checkTemplate(value, path, path, anyStep, fallbackLine = null)
            }
            campaign.target.idSources.forEach { (event, source) ->
                val path = "target_profile.id_sources.$event"
                if (event !in emittedAnywhere) report(path, "$path: no step emits '$event'")
                checkIdSource(source, path, context = path, anyStep, fallbackLine = null)
            }
            TargetProfileRules(campaign.target, settings.pacing) { path, message -> report(path, message) }.check()
            bricks.keys.filter { it in knownRunFunctions }.forEach {
                report("target_profile.flows.$it", "flow '$it' has the name of a built-in run function; give the brick another name")
            }
        }

        /**
         * An oracle path that `{api}` put on the site's API host (a full `api_prefix`, 2026-09-30): only `http_status`
         * checks go there; the test API is always on the target, where the test token belongs.
         */
        private fun apiHostProblem(path: String): String? {
            val origin = campaign.target.apiOrigin ?: return null
            if (!ApiAddress.onOrigin(path, origin)) return null
            return "is on the site's API host $origin ('{api}' with a full api_prefix): only http_status checks go there; " +
                "oracle paths go to the test API on the target"
        }

        private fun checkIdSource(
            source: IdSource,
            path: String,
            context: String,
            scope: EventScope,
            fallbackLine: Int?,
        ) {
            when (source) {
                is IdSource.UrlRegex -> {
                    checkIdRegex("url_regex", source.regex, path, context, fallbackLine)
                }

                is IdSource.RowLink -> {
                    checkIdRegex("link regex", source.regex, path, context, fallbackLine)
                    if (source.text.isBlank()) report(path, "$context: link text must not be blank", fallbackLine)
                    checkTemplate(source.text, path, context, scope, fallbackLine)
                }

                is IdSource.OracleField -> {
                    (apiHostProblem(source.path) ?: relativePathProblem(source.path))?.let {
                        report(path, "$context: oracle path $it", fallbackLine)
                    }
                    if (source.field.isBlank()) report(path, "$context: oracle field must not be blank", fallbackLine)
                    checkTemplate(source.path, path, context, scope, fallbackLine)
                }

                is IdSource.DomAttribute -> {
                    if (source.selector.isBlank()) report(path, "$context: dom selector must not be blank", fallbackLine)
                    if (source.attribute.isBlank()) report(path, "$context: dom attribute must not be blank", fallbackLine)
                    checkTemplate(source.selector, path, context, scope, fallbackLine)
                }

                IdSource.AgentReport -> {
                    return
                }
            }
        }

        private fun checkIdRegex(
            kind: String,
            regex: String,
            path: String,
            context: String,
            fallbackLine: Int?,
        ) {
            val groups =
                try {
                    Pattern.compile(regex).matcher("").groupCount()
                } catch (e: PatternSyntaxException) {
                    report(path, "$context: $kind '$regex' is not a valid regular expression (${e.description})", fallbackLine)
                    return
                }
            if (groups < 1) report(path, "$context: $kind '$regex' needs a capture group for the id", fallbackLine)
        }

        // ---- steps ----

        private fun checkSteps() {
            if (campaign.allSteps.isEmpty()) report("steps", "the campaign has no setup or steps")
            val emittedBefore = LinkedHashSet<String>()
            val firstLineOfId = mutableMapOf<String, Int?>()
            located.forEach { (path, step) ->
                StepRules(path, step, emittedBefore.toSet()).check(firstLineOfId)
                step.emits?.let { emittedBefore += it.event }
            }
        }

        private inner class StepRules(
            private val path: String,
            private val step: ScenarioStep,
            emittedBefore: Set<String>,
        ) {
            private val name = "step '${step.id}'"
            private val beforeScope = EventScope(emittedBefore, "an earlier step", lastIdEvent = step.waitFor?.event)
            private val throughScope =
                EventScope(
                    emittedBefore + listOfNotNull(step.emits?.event),
                    "this or an earlier step",
                    lastIdEvent = step.emits?.event ?: step.waitFor?.event,
                )

            fun check(firstLineOfId: MutableMap<String, Int?>) {
                checkId(firstLineOfId)
                checkActors()
                checkAction()
                checkEmits()
                checkWaitFor()
                step.assertions.forEachIndexed { index, assertion -> checkAssertion(index, assertion) }
            }

            private fun report(
                subPath: String,
                message: String,
            ) = this@Rules.report(if (subPath.isEmpty()) path else "$path.$subPath", message, step.line)

            private fun checkId(firstLineOfId: MutableMap<String, Int?>) {
                val line = campaign.sourceLines.lineOf("$path.id") ?: step.line
                when {
                    step.id.isBlank() -> {
                        report("id", "step id must not be blank")
                    }

                    step.id in firstLineOfId -> {
                        val first = firstLineOfId[step.id]?.let { " (first used at line $it)" } ?: ""
                        report("id", "step id '${step.id}' is used twice$first")
                    }

                    else -> {
                        firstLineOfId[step.id] = line
                    }
                }
            }

            private fun checkActors() {
                val expression = step.actors
                if (expression.selectors.isEmpty()) {
                    report("actor", "$name: the actor expression is empty")
                    return
                }
                val unknown =
                    expression.selectors
                        .mapNotNull { it.department }
                        .filter { it !in settings.departments }
                        .distinct()
                unknown.forEach { department ->
                    report(
                        "actor",
                        "$name: actor '${expression.raw}' names department '$department', which is not in campaign.departments " +
                            "(${settings.departments.joinToString(", ")})${spellingHint(department)}",
                    )
                }
                if (unknown.isEmpty() && maxMatches(expression) == 0) {
                    report(
                        "actor",
                        "$name: actor '${expression.raw}' can never match a tester with the campaign's role quotas" +
                            dealingHint(expression),
                    )
                }
            }

            /** Departments match exactly; a case-only difference is almost always a typo worth pointing out. */
            private fun spellingHint(department: String): String =
                settings.departments
                    .firstOrNull { it.equals(department, ignoreCase = true) }
                    ?.let { " (did you mean '$it'?)" }
                    .orEmpty()

            private fun checkAction() {
                when (val action = step.action) {
                    is StepAction.Do -> {
                        if (action.instruction.isBlank()) report("do", "$name: do must not be blank")
                        checkTemplate(action.instruction, "$path.do", name, beforeScope, step.line)
                    }

                    is StepAction.Run -> {
                        checkRun(action)
                    }

                    StepAction.None -> {
                        if (step.waitFor == null && step.assertions.isEmpty()) {
                            report("", "$name has neither do nor run, so it must wait_for an event or assert something")
                        }
                    }
                }
            }

            /** A misspelt value of `expect` would quietly turn a test of the refusal into an ordinary sign-in. */
            private fun checkLoginArgs(action: StepAction.Run) {
                val expect = action.args[LoginArgs.EXPECT]
                if (expect != null && expect != LoginArgs.REFUSED) {
                    report("run.args.${LoginArgs.EXPECT}", "$name: ${LoginArgs.EXPECT} must be ${LoginArgs.REFUSED}, was '$expect'")
                }
                if (expect == null && LoginArgs.MESSAGE in action.args) {
                    report("run.args.${LoginArgs.MESSAGE}", "$name: ${LoginArgs.MESSAGE} needs ${LoginArgs.EXPECT}: ${LoginArgs.REFUSED}")
                }
            }

            private fun checkRun(action: StepAction.Run) {
                when {
                    action.function.isBlank() -> {
                        report("run", "$name: run needs a function name")
                    }

                    action.function in bricks -> {
                        checkBrickArgs(action, bricks.getValue(action.function))
                    }

                    action.function !in knownRunFunctions -> {
                        val known = (knownRunFunctions + bricks.keys).sorted().joinToString(", ").ifEmpty { "none" }
                        report("run", "$name: unknown run function '${action.function}' (known: $known)")
                    }
                }
                if (action.function == LoginArgs.FUNCTION) checkLoginArgs(action)
                action.args.forEach { (key, value) ->
                    checkTemplate(value, "$path.run.args.$key", "$name, run argument '$key'", beforeScope, step.line)
                }
                if (action.function in ADMIN_ONLY_RUN_FUNCTIONS && settings.tenant == Tenant.NONE) {
                    report("run", "$name: run ${action.function} creates a company, but campaign.tenant is none")
                } else if (action.function in ADMIN_ONLY_RUN_FUNCTIONS && step.actors.selectors.any { it.role != Role.ADMIN }) {
                    report(
                        "actor",
                        "$name: run ${action.function} may only be performed by the admin (the company owner), " +
                            "but actor '${step.actors.raw}' includes other roles",
                    )
                }
            }

            /** A brick gets exactly its params: a missing one would fail the run late, an extra one is a typo. */
            private fun checkBrickArgs(
                action: StepAction.Run,
                brick: Flow,
            ) {
                val missing = brick.params.filterNot { it in action.args }
                if (missing.isNotEmpty()) {
                    report("run", "$name: brick '${action.function}' needs args ${missing.joinToString(", ")} (its params)")
                }
                action.args.keys.filterNot { it in brick.params }.forEach {
                    val params = brick.params.joinToString(", ").ifEmpty { "none" }
                    report("run.args.$it", "$name: brick '${action.function}' has no param '$it' (params: $params)")
                }
            }

            private fun checkEmits() {
                val emits = step.emits ?: return
                if (emits.event.isBlank()) report("emits", "$name: emits needs an event name")
                if ((emittingSteps[emits.event] ?: 0) > 1) {
                    report(
                        "emits",
                        "$name: event '${emits.event}' is emitted by more than one step; give every event exactly one emitting " +
                            "step so wait_for and {last_id} cannot pick up an older step's object",
                    )
                }
                val emitters = maxMatches(step.actors)
                if (emits.event in consumedEvents && emitters > 1 && step.assertions.none { it is AssertionSpec.OnlyOneSucceeds }) {
                    report(
                        "emits",
                        "$name: '${emits.event}' is waited for or named by other steps, but up to $emitters testers emit it here, so " +
                            "which object they get would depend on who finished last; let one tester emit it (e.g. [n=1]) or " +
                            "make the step a race (only_one_succeeds)",
                    )
                }
                emits.idSource?.let {
                    checkIdSource(it, "$path.emits.id_from", "$name, emits.id_from", beforeScope, step.line)
                }
                requestProblems(emits.request, "mark when the change reached the target").forEach {
                    report("emits", "$name, emits: $it")
                }
            }

            private fun checkWaitFor() {
                val waitFor = step.waitFor ?: return
                if (waitFor.event !in beforeScope.events) {
                    val reason = if (waitFor.event in emittedAnywhere) "is emitted only by this or a later step" else "no step emits"
                    report("wait_for", "$name waits for '${waitFor.event}', which $reason")
                }
                durationProblem(waitFor.timeout)?.let { report("wait_for", "$name: wait_for timeout $it") }
            }

            private fun checkAssertion(
                index: Int,
                assertion: AssertionSpec,
            ) {
                val sub = "assert[$index]"
                val context = "$name, ${assertion.type}"
                val problems = assertionProblems(index, assertion) + knownIssueProblems(assertion.knownIssue)
                problems.forEach { report(sub, "$context: $it") }
                assertionTemplates(assertion).forEach { checkTemplate(it, "$path.$sub", context, throughScope, step.line) }
            }

            private fun assertionProblems(
                index: Int,
                assertion: AssertionSpec,
            ): List<String> =
                when (assertion) {
                    is AssertionSpec.VisibleText -> {
                        listOfNotNull(
                            "text must not be blank".takeIf { assertion.text.isBlank() },
                            durationProblem(assertion.within)?.let { "within_s $it" },
                        )
                    }

                    is AssertionSpec.SavedOnce -> {
                        listOfNotNull(
                            "text must not be blank".takeIf { assertion.text.isBlank() },
                            durationProblem(assertion.within)?.let { "within_s $it" },
                        )
                    }

                    is AssertionSpec.Download -> {
                        listOfNotNull(
                            "needs a do or run in the same step: it looks at the files that step brought"
                                .takeIf { step.action == StepAction.None },
                            assertion.nameMatches?.let { name ->
                                "name_matches is not a valid pattern: $name".takeIf {
                                    name.isBlank() ||
                                        runCatching { Regex(name) }.isFailure
                                }
                            },
                            "within_s must be at most ${AssertionSpec.Download.MAX_WITHIN.inWholeSeconds}: a file is given up after that"
                                .takeIf { assertion.within > AssertionSpec.Download.MAX_WITHIN && assertion.within.isFinite() },
                            "min_bytes must not be negative, was ${assertion.minBytes}".takeIf { assertion.minBytes < 0 },
                            durationProblem(assertion.within)?.let { "within_s $it" },
                        )
                    }

                    is AssertionSpec.InView -> {
                        val given = listOfNotNull(assertion.text, assertion.selector).count { it.isNotBlank() }
                        listOfNotNull(
                            "needs exactly one of text or selector".takeIf { given != 1 },
                            durationProblem(assertion.within)?.let { "within_s $it" },
                        )
                    }

                    is AssertionSpec.NotVisible -> {
                        val given = listOfNotNull(assertion.text, assertion.selector).count { it.isNotBlank() }
                        listOfNotNull("needs exactly one of text or selector".takeIf { given != 1 })
                    }

                    is AssertionSpec.Oracle -> {
                        listOfNotNull((apiHostProblem(assertion.path) ?: relativePathProblem(assertion.path))?.let { "path $it" })
                    }

                    is AssertionSpec.HttpStatus -> {
                        listOfNotNull(
                            httpPathProblem(assertion.path, campaign.target.apiOrigin)?.let { "path $it" },
                            "method '${assertion.method}' is not one of $HTTP_METHODS".takeIf { assertion.method !in HTTP_METHODS },
                            "equals must be an HTTP status (100-599), was ${assertion.equals}".takeIf { assertion.equals !in 100..599 },
                        )
                    }

                    is AssertionSpec.Count -> {
                        listOfNotNull(
                            "selector must not be blank".takeIf { assertion.selector.isBlank() },
                            "equals must not be negative, was ${assertion.equals}".takeIf { assertion.equals < 0 },
                        )
                    }

                    is AssertionSpec.LatencyMax -> {
                        listOfNotNull(
                            durationProblem(assertion.max)?.let { "ms $it" },
                            "must come after a visible_text assertion of the same step, which measures the latency"
                                .takeIf { step.assertions.take(index).none { it is AssertionSpec.VisibleText } },
                            "needs the step to wait_for an event, because latency is measured from the time that event was emitted"
                                .takeIf { step.waitFor == null },
                        )
                    }

                    is AssertionSpec.Sql -> {
                        listOfNotNull(
                            ReadOnlySql.problem(assertion.query),
                            "equals must not be blank".takeIf { assertion.equals.isBlank() },
                        )
                    }

                    is AssertionSpec.Db -> {
                        DbQuery.problems(assertion)
                    }

                    is AssertionSpec.OnlyOneSucceeds -> {
                        listOfNotNull(
                            (
                                "needs the request that decides the race, e.g. {request: \"POST .*/approve\"}: without it any " +
                                    "mutating request counts, and an unrelated one (a notification marked read) makes a second winner"
                            ).takeIf { assertion.request == null },
                            "needs parallel: true so the actors start at the same instant".takeUnless { step.parallel },
                            "needs a do or run whose outcomes are compared".takeIf { step.action == StepAction.None },
                            maxMatches(step.actors).takeIf { it < 2 }?.let {
                                "needs actors that can match at least 2 testers, but '${step.actors.raw}' matches at most $it"
                            },
                            "may appear only once per step".takeIf {
                                step.assertions.take(index).any { it is AssertionSpec.OnlyOneSucceeds }
                            },
                        ) + requestProblems(assertion.request, "decide a race") + raceOracleProblems(assertion.oracle)
                    }
                }

            /** What is wrong with [request]; only requests that change something can [purpose]. */
            private fun requestProblems(
                request: RequestPattern?,
                purpose: String,
            ): List<String> {
                request ?: return emptyList()
                val method =
                    request.method?.takeIf { it !in RequestPattern.MUTATING_METHODS }?.let {
                        "request method '$it' is not one of ${RequestPattern.MUTATING_METHODS.joinToString(", ")} " +
                            "(or ${RequestPattern.ANY_METHOD} for any of them): only requests that change something $purpose"
                    }
                val regex =
                    try {
                        Pattern.compile(request.pathRegex)
                        null
                    } catch (e: PatternSyntaxException) {
                        "request path '${request.pathRegex}' is not a valid regular expression (${e.description})"
                    }
                return listOfNotNull(method, regex)
            }

            private fun raceOracleProblems(oracle: OracleCondition?): List<String> {
                oracle ?: return emptyList()
                // Checked once for the whole group, after every racer: there is no actor for {self.*} to refer to.
                val actorBound =
                    listOfNotNull(oracle.path, oracle.equals)
                        .flatMap { templates.placeholders(it) }
                        .distinct()
                        // Other self fields are refused for every template already.
                        .filter { (Placeholder.parse(it) as? Placeholder.Self)?.field in Placeholder.CAMPAIGN_SELF_FIELDS }
                        .map { "oracle is checked once for all actors, so {$it} has no actor to refer to" }
                return listOfNotNull(
                    relativePathProblem(oracle.path)?.let { "oracle path $it" },
                    "oracle field must not be blank".takeIf { oracle.field?.isBlank() == true },
                ) + actorBound
            }
        }

        private fun assertionTemplates(assertion: AssertionSpec): List<String> =
            when (assertion) {
                is AssertionSpec.VisibleText -> listOf(assertion.text)
                is AssertionSpec.SavedOnce -> listOf(assertion.text)
                is AssertionSpec.InView -> listOfNotNull(assertion.text, assertion.selector)
                is AssertionSpec.NotVisible -> listOfNotNull(assertion.text, assertion.selector)
                is AssertionSpec.Oracle -> listOfNotNull(assertion.path, assertion.equals, assertion.contains)
                is AssertionSpec.HttpStatus -> listOf(assertion.path)
                is AssertionSpec.Count -> listOf(assertion.selector)
                is AssertionSpec.LatencyMax, is AssertionSpec.Download -> emptyList()
                is AssertionSpec.Sql -> listOf(assertion.query, assertion.equals)
                is AssertionSpec.Db -> DbQuery.templates(assertion)
                is AssertionSpec.OnlyOneSucceeds -> listOfNotNull(assertion.oracle?.path, assertion.oracle?.equals)
            }

        /** Every template of [step]: its `do` text, `run` arguments, own id source and checks. */
        private fun stepTemplates(step: ScenarioStep): List<String> =
            when (val action = step.action) {
                is StepAction.Do -> listOf(action.instruction)
                is StepAction.Run -> action.args.values.toList()
                StepAction.None -> emptyList()
            } + listOfNotNull((step.emits?.idSource as? IdSource.OracleField)?.path) + step.assertions.flatMap(::assertionTemplates)

        // ---- templates ----

        private fun checkTemplate(
            text: String,
            path: String,
            context: String,
            scope: EventScope,
            fallbackLine: Int?,
        ) {
            templates.placeholders(text).forEach { name ->
                placeholderProblem(name, scope)?.let { report(path, "$context: $it", fallbackLine) }
            }
            LOOKALIKE
                .findAll(Placeholder.withoutEscaped(text))
                .map {
                    it.value
                }.filterNot { Placeholder.NAME_PATTERN.matches(it.drop(1).dropLast(1)) }
                .forEach {
                    report(
                        path,
                        "$context: '$it' looks like a placeholder but would stay literal; placeholder names use only " +
                            "lower-case letters, digits, '_' and '.', without spaces",
                        fallbackLine,
                    )
                }
        }

        private fun placeholderProblem(
            name: String,
            scope: EventScope,
        ): String? =
            when (val placeholder = Placeholder.parse(name)) {
                null -> {
                    if ("{$name}" == Placeholder.API_PREFIX) {
                        "{$name} stands for target_profile.api_prefix and is replaced when the campaign file is loaded; " +
                            "a campaign built in code writes the prefix itself"
                    } else {
                        "unknown placeholder {$name}; allowed: ${Placeholder.SUPPORTED_FORMS}"
                    }
                }

                is Placeholder.Self -> {
                    "placeholder {$name} is not available to campaign files; allowed: ${Placeholder.SUPPORTED_FORMS}"
                        .takeIf { placeholder.field !in Placeholder.CAMPAIGN_SELF_FIELDS }
                }

                Placeholder.LastId -> {
                    (
                        "{$name} has no event of its own here: it stands for the event this step waits for (wait_for) and, " +
                            "in its checks, the one it emits; name another step's object with {event.<name>.id}"
                    ).takeIf { scope.lastIdEvent == null }
                }

                // Every step runs in some pass, so the harness always has one to write in.
                Placeholder.Pass -> {
                    null
                }

                // Every run starts on some day, which the dates count from.
                is Placeholder.Date -> {
                    null
                }

                is Placeholder.EventId -> {
                    when (placeholder.event) {
                        in scope.events -> null
                        in emittedAnywhere -> "{$name} refers to '${placeholder.event}', which is not emitted by ${scope.description}"
                        else -> "{$name} refers to '${placeholder.event}', which no step emits"
                    }
                }

                is Placeholder.Tester -> {
                    val role = Role.fromKey(placeholder.role)
                    when {
                        placeholder.field !in Placeholder.TESTER_FIELDS -> {
                            "{$name} may only name another tester's ${Placeholder.TESTER_FIELDS.joinToString(" or ")}"
                        }

                        role == null || settings.roles.count(role) < placeholder.index -> {
                            "{$name} names tester ${placeholder.index} of role '${placeholder.role}', but the campaign has " +
                                "${role?.let(settings.roles::count) ?: 0} of that role"
                        }

                        else -> {
                            null
                        }
                    }
                }
            }

        // ---- actor bounds ----

        /** Upper bound of distinct testers [expression] can match under the quotas (identities are not known yet). */
        private fun maxMatches(expression: ActorExpression): Int =
            expression.selectors
                .distinct()
                .groupBy { it.role }
                .entries
                .sumOf { (role, selectors) -> minOf(settings.roles.count(role).coerceAtLeast(0), selectors.sumOf(::maxSelectorMatches)) }

        private fun maxSelectorMatches(selector: ActorSelector): Int {
            val role = selector.role
            var bound = inDepartment(selector) ?: return 0
            selector.registration?.let { mode ->
                val joiners = if (settings.tenant == Tenant.NONE) settings.registration.count(mode) else joinersOf(role, mode)
                bound = minOf(bound, joiners.coerceAtLeast(0))
            }
            return selector.nth?.let { if (it <= bound) 1 else 0 } ?: bound
        }

        /**
         * Testers of the selector's role in its department as the registry deals them ([DepartmentDealing]), all of the
         * role without a department; null for a department the campaign does not list.
         */
        private fun inDepartment(selector: ActorSelector): Int? {
            val department = selector.department ?: return settings.roles.count(selector.role).coerceAtLeast(0)
            if (department !in settings.departments) return null
            return DepartmentDealing.testers(settings, selector.role, department)
        }

        /**
         * Why an expression that can never match does so when one of its selectors names a department the registry
         * deals too few of the role to, although the role alone has enough: ` (the testers are dealt ...)`; else empty.
         */
        private fun dealingHint(expression: ActorExpression): String =
            expression.selectors
                .distinct()
                .mapNotNull { selector ->
                    val department = selector.department ?: return@mapNotNull null
                    val dealt = DepartmentDealing.testers(settings, selector.role, department)
                    val needed = selector.nth ?: 1
                    val total = settings.roles.count(selector.role)
                    if (dealt >= needed || total < needed) return@mapNotNull null
                    "department '$department' gets $dealt of the $total '${selector.role.key}' testers"
                }.takeIf { it.isNotEmpty() }
                ?.joinToString("; ", prefix = " (the testers are dealt to the departments in turn, so ", postfix = ")")
                .orEmpty()

        /**
         * Upper bound of testers of [role] joining by [mode]: the admin owns the company, managers are always invited
         * and employees get the invitations left after the managers plus every company code.
         */
        private fun joinersOf(
            role: Role,
            mode: RegistrationMode,
        ): Int {
            val managers = settings.roles.manager.coerceAtLeast(0)
            val registration = settings.registration
            val bound =
                when (role) {
                    Role.ADMIN -> {
                        0
                    }

                    Role.MANAGER -> {
                        if (mode == RegistrationMode.INVITE) managers else 0
                    }

                    Role.EMPLOYEE -> {
                        when (mode) {
                            RegistrationMode.INVITE -> registration.invite - managers
                            RegistrationMode.COMPANY_CODE -> registration.companyCode
                            else -> 0
                        }
                    }

                    else -> {
                        0
                    }
                }
            return bound.coerceAtLeast(0)
        }
    }

    /** Events a template may refer to at its position, and how to describe that position in messages. */
    private data class EventScope(
        val events: Set<String>,
        val description: String,
        /** The event `{last_id}` stands for here: the step's own (awaited; in its checks also emitted); null: none. */
        val lastIdEvent: String? = null,
    )

    private companion object {
        /** `{last_id}` of a target profile template: the event of the step that uses it, known only at run time. */
        const val USING_STEP = "(the step that uses it)"
        val WEB_SCHEMES = setOf("http", "https")

        /**
         * Run functions that create or seed the company: only the owner may perform them (isolation, rule 7). They are
         * the agent feature's `RunFunctions.REGISTER_OWNER` and `SEED_COMPANY`; the campaign domain cannot see that
         * registry, so the seed function is named here (the owner sign-up is also the flow of that name).
         */
        val ADMIN_ONLY_RUN_FUNCTIONS = setOf(FlowNames.REGISTER_OWNER, "seed_company")
        val HTTP_METHODS = listOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS")

        /**
         * Brace text shaped like a placeholder that the renderer would leave literal: `{Self.Email}`,
         * `{event.ticket-created.id}`, `{ last_id }`. Such a typo would otherwise reach a URL or prompt unreplaced.
         */
        val LOOKALIKE = Regex("""\{\s*[A-Za-z_][A-Za-z0-9_.\-]*\s*}""")

        /** Timeouts must end: an infinite one (`timeout_s: 1e300` overflows to it) would hang the run instead of failing the step. */
        fun durationProblem(duration: Duration): String? =
            when {
                !duration.isPositive() -> "must be positive, was $duration"
                !duration.isFinite() -> "must be finite, was $duration"
                else -> null
            }

        /**
         * An `http_status` path: a path on the target, or an address on the site's API host when `api_prefix` gives one
         * ([apiOrigin]; that host is checked like the target before a run starts). Any other host is refused.
         */
        fun httpPathProblem(
            path: String,
            apiOrigin: URI?,
        ): String? =
            if (apiOrigin != null && ApiAddress.onOrigin(path, apiOrigin)) {
                relativePathProblem(path.substring(apiOrigin.toString().length))
            } else {
                relativePathProblem(path)
            }

        /**
         * Oracle, HTTP and page paths are resolved against the target. An absolute or scheme-relative URL would send
         * the test token, the agent's cookies or typed passwords to another host, so only `/...` paths are accepted.
         */
        fun relativePathProblem(path: String): String? =
            when {
                path.isBlank() -> {
                    "must not be blank"
                }

                !path.startsWith("/") || path.startsWith("//") || path.startsWith("/\\") -> {
                    "must be a path on the target starting with a single '/', was '$path'"
                }

                else -> {
                    null
                }
            }

        /** The target as shown in messages: credentials in the authority are masked. */
        fun redacted(target: URI): String {
            val authority = target.rawAuthority ?: return target.toString()
            val at = authority.lastIndexOf('@')
            return if (at < 0) target.toString() else target.toString().replaceFirst(authority, "***@" + authority.substring(at + 1))
        }
    }
}
