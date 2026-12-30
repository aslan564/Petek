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

package az.petek.explorer.application

import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.Campaign
import az.petek.campaign.domain.IdSource
import az.petek.campaign.domain.ScenarioStep
import az.petek.campaign.domain.StepAction
import az.petek.campaign.domain.TargetProfile
import az.petek.campaign.domain.Tenant
import az.petek.core.model.KnownIssue
import kotlin.time.Duration

/** YAML text of a campaign plus the line each step starts at (for validation messages). */
internal data class WrittenCampaign(
    val yaml: String,
    val stepLines: Map<String, Int>,
)

/**
 * Writes a [Campaign] in the schema of `docs/examples/company-portal.yaml` (docs/PLAN.md "Ssenari formatı"). Every text is a
 * double-quoted scalar with YAML escapes, so any site text (quotes, colons, `#`, brackets) stays data. Numbers and
 * booleans are written bare; durations as seconds or milliseconds as the schema expects.
 */
internal object CampaignYamlWriter {
    fun write(
        campaign: Campaign,
        comments: List<String> = emptyList(),
    ): WrittenCampaign {
        val out = Lines()
        comments.forEach { out.add("# $it") }
        settings(out, campaign)
        targetProfile(out, campaign)
        val stepLines = LinkedHashMap<String, Int>()
        steps(out, "setup", campaign.setup, stepLines)
        steps(out, "steps", campaign.steps, stepLines)
        coverage(out, campaign)
        return WrittenCampaign(out.text(), stepLines)
    }

    /** `coverage:`: what the scenario leaves unchecked, one quoted line each, which the run's report names. */
    private fun coverage(
        out: Lines,
        campaign: Campaign,
    ) {
        if (campaign.coverage.isEmpty()) return
        out.add("")
        out.add("coverage:")
        campaign.coverage.forEach { out.add("  - ${quote(it)}") }
    }

    private fun settings(
        out: Lines,
        campaign: Campaign,
    ) {
        val settings = campaign.settings
        out.add("campaign:")
        out.add("  name: ${quote(settings.name)}")
        out.add("  target: ${quote(settings.target.toString())}")
        out.add("  testers: ${settings.testers}")
        out.add("  seed: ${settings.seed}")
        if (settings.names.isNotEmpty()) out.add("  names: ${list(settings.names)}")
        if (settings.tenant == Tenant.NONE) {
            val registration = settings.registration
            out.add("  tenant: none")
            out.add("  roles: {${settings.roles.counts.filterValues { it != 0 }.entries.joinToString { "${it.key.key}: ${it.value}" }}}")
            if (settings.departments.isNotEmpty()) out.add("  departments: ${list(settings.departments)}")
            out.add("  registration: {self: ${registration.self}, login: ${registration.login}, guest: ${registration.guest}}")
        } else {
            out.add("  roles: {admin: ${settings.roles.admin}, manager: ${settings.roles.manager}, employee: ${settings.roles.employee}}")
            out.add("  departments: ${list(settings.departments)}")
            out.add("  registration: {invite: ${settings.registration.invite}, company_code: ${settings.registration.companyCode}}")
        }
        out.add("  budget: {max_steps_per_agent: ${settings.budget.maxStepsPerAgent}, max_minutes: ${settings.budget.maxMinutes}}")
        out.add("  on_fail: ${settings.onFail.name.lowercase()}")
    }

    private fun targetProfile(
        out: Lines,
        campaign: Campaign,
    ) {
        val profile = campaign.target
        val flows = profile.flows.filter { (name, flow) -> flow != TargetProfile.DEFAULT_FLOWS[name] }
        val own = profile.copy(flows = TargetProfile.DEFAULT_FLOWS)
        if (own == TargetProfile.DEFAULT && flows.isEmpty()) return
        out.add("")
        out.add("target_profile:")
        if (!profile.namesUser) {
            out.add("  # No element with just the signed-in user's name was seen: signed in means the sign-in form is gone.")
            out.add("  names_user: false")
        }
        if (profile.apiPrefix != TargetProfile.DEFAULT_API_PREFIX) out.add("  api_prefix: ${quote(profile.apiPrefix)}")
        if (profile.dismiss.isNotEmpty()) out.add("  dismiss: ${list(profile.dismiss)}")
        if (profile.localStorage.isNotEmpty()) {
            out.add("  local_storage:")
            profile.localStorage.forEach { (key, value) -> out.add("    ${quote(key)}: ${quote(value)}") }
        }
        if (profile.visual.mask.isNotEmpty()) out.add("  visual: {mask: ${list(profile.visual.mask)}}")
        if (profile.paths.isNotEmpty()) {
            out.add("  paths:")
            profile.paths.forEach { (key, value) -> out.add("    $key: ${quote(value)}") }
        }
        if (profile.selectors.isNotEmpty()) {
            out.add("  selectors:")
            profile.selectors.forEach { (key, value) -> out.add("    ${quote(key)}: ${quote(value)}") }
        }
        if (profile.idSources.isNotEmpty()) {
            out.add("  id_sources:")
            profile.idSources.forEach { (event, source) -> out.add("    $event: ${idSource(source)}") }
        }
        if (flows.isNotEmpty()) {
            out.add("  flows:")
            flows.forEach { (name, flow) ->
                out.add("    $name:")
                val indent = if (flow.params.isEmpty()) "      " else "        "
                if (flow.params.isNotEmpty()) {
                    out.add("      params: ${list(flow.params)}")
                    out.add("      steps:")
                }
                flow.steps.forEach { out.add("$indent- ${FlowYaml.step(it)}") }
            }
        }
    }

    private fun steps(
        out: Lines,
        key: String,
        steps: List<ScenarioStep>,
        stepLines: MutableMap<String, Int>,
    ) {
        if (steps.isEmpty()) return
        out.add("")
        out.add("$key:")
        steps.forEachIndexed { index, step ->
            if (index > 0) out.add("")
            stepLines[step.id] = out.next
            out.add("  - id: ${quote(step.id)}")
            out.add("    actor: ${quote(step.actors.raw)}")
            when (val action = step.action) {
                is StepAction.Do -> out.add("    do: ${quote(action.instruction)}")
                is StepAction.Run -> out.add("    run: ${run(action)}")
                StepAction.None -> Unit
            }
            step.emits?.let { emits ->
                val long =
                    listOfNotNull(
                        emits.idSource?.let { "id_from: ${idSource(it)}" },
                        emits.request?.let { "request: ${quote(it.describe())}" },
                    )
                val event = quote(emits.event)
                out.add("    emits: " + if (long.isEmpty()) event else "{event: $event, ${long.joinToString(", ")}}")
            }
            step.waitFor?.let { out.add("    wait_for: {event: ${quote(it.event)}, timeout_s: ${seconds(it.timeout)}}") }
            if (step.parallel) out.add("    parallel: true")
            step.screen?.let { out.add("    screen: $it") }
            step.onFail?.let { out.add("    on_fail: ${it.name.lowercase()}") }
            if (step.assertions.isNotEmpty()) {
                out.add("    assert:")
                step.assertions.forEach { spec ->
                    out.add("      - ${assertion(spec)}")
                    spec.knownIssue?.let { out.add("        known_issue: ${knownIssue(it)}") }
                }
            }
        }
    }

    private fun run(action: StepAction.Run): String =
        if (action.args.isEmpty()) {
            quote(action.function)
        } else {
            "{function: ${quote(action.function)}, args: {" +
                action.args.entries.joinToString(", ") { "${quote(it.key)}: ${quote(it.value)}" } + "}}"
        }

    private fun idSource(source: IdSource): String =
        when (source) {
            is IdSource.UrlRegex -> "{url_regex: ${quote(source.regex)}}"
            is IdSource.RowLink -> "{link: {text: ${quote(source.text)}, regex: ${quote(source.regex)}}}"
            is IdSource.OracleField -> "{oracle: {path: ${quote(source.path)}, field: ${quote(source.field)}}}"
            is IdSource.DomAttribute -> "{dom: {selector: ${quote(source.selector)}, attribute: ${quote(source.attribute)}}}"
            IdSource.AgentReport -> "{agent: true}"
        }

    private fun knownIssue(issue: KnownIssue): String =
        "{id: ${quote(issue.id)}, reason: ${quote(issue.reason)}, until: ${quote(issue.until.toString())}}"

    private fun exact(exact: Boolean): String = if (exact) ", exact: true" else ""

    private fun assertion(spec: AssertionSpec): String =
        when (spec) {
            is AssertionSpec.VisibleText -> {
                "visible_text: {text: ${quote(spec.text)}, within_s: ${seconds(spec.within)}${exact(spec.exact)}}"
            }

            is AssertionSpec.NotVisible -> {
                "not_visible: " +
                    (spec.selector?.let { "{selector: ${quote(it)}}" } ?: "{text: ${quote(spec.text.orEmpty())}${exact(spec.exact)}}")
            }

            is AssertionSpec.Oracle -> {
                val fields =
                    listOfNotNull(
                        "path: ${quote(spec.path)}",
                        spec.field?.let { "field: ${quote(it)}" },
                        spec.equals?.let { "equals: ${quote(it)}" },
                        spec.contains?.let { "contains: ${quote(it)}" },
                    )
                "oracle: {${fields.joinToString(", ")}}"
            }

            is AssertionSpec.HttpStatus -> {
                "http_status: {path: ${quote(spec.path)}, method: ${quote(spec.method)}, equals: ${spec.equals}}"
            }

            is AssertionSpec.SavedOnce -> {
                "saved_once: {text: ${quote(spec.text)}, within_s: ${seconds(spec.within)}}"
            }

            is AssertionSpec.Download -> {
                val name = spec.nameMatches?.let { "name_matches: ${quote(it)}, " }.orEmpty()
                "download: {${name}min_bytes: ${spec.minBytes}, within_s: ${seconds(spec.within)}}"
            }

            is AssertionSpec.InView -> {
                val target = spec.selector?.let { "selector: ${quote(it)}" } ?: "text: ${quote(spec.text.orEmpty())}"
                "in_view: {$target, within_s: ${seconds(spec.within)}}"
            }

            is AssertionSpec.Count -> {
                "count: {selector: ${quote(spec.selector)}, equals: ${spec.equals}}"
            }

            is AssertionSpec.LatencyMax -> {
                "latency_max: {ms: ${spec.max.inWholeMilliseconds}}"
            }

            is AssertionSpec.Sql -> {
                "sql: {query: ${quote(spec.query)}, equals: ${quote(spec.equals)}}"
            }

            is AssertionSpec.Db -> {
                fun map(values: Map<String, String>) = values.entries.joinToString(", ", "{", "}") { "${it.key}: ${quote(it.value)}" }
                val expect =
                    listOfNotNull(
                        spec.rows?.let { "rows: $it" },
                        spec.equals.takeIf { it.isNotEmpty() }?.let { "equals: ${map(it)}" },
                        spec.matches.takeIf { it.isNotEmpty() }?.let { "matches: ${map(it)}" },
                    )
                listOfNotNull(
                    spec.source?.let { "source: ${quote(it)}" },
                    "query: ${quote(spec.query)}",
                    spec.params.takeIf { it.isNotEmpty() }?.let { "params: ${map(it)}" },
                    expect.takeIf { it.isNotEmpty() }?.joinToString(", ", "expect: {", "}"),
                    spec.within.takeIf { it.isPositive() }?.let { "within_s: ${it.inWholeMilliseconds / 1000.0}" },
                ).joinToString(", ", "db: {", "}")
            }

            is AssertionSpec.OnlyOneSucceeds -> {
                val fields =
                    listOfNotNull(
                        spec.request?.let { "request: ${quote(it.describe())}" },
                        spec.oracle?.let { oracle ->
                            listOfNotNull(
                                "path: ${quote(oracle.path)}",
                                oracle.field?.let { "field: ${quote(it)}" },
                                oracle.equals?.let { "equals: ${quote(it)}" },
                            ).joinToString(", ", "oracle: {", "}")
                        },
                    )
                if (fields.isEmpty()) "only_one_succeeds: true" else fields.joinToString(", ", "only_one_succeeds: {", "}")
            }
        }

    private fun list(items: List<String>): String = items.joinToString(", ", "[", "]") { quote(it) }

    private fun seconds(duration: Duration): String {
        val millis = duration.inWholeMilliseconds
        val whole = millis % MILLIS_PER_SECOND == 0L
        return if (whole) (millis / MILLIS_PER_SECOND).toString() else (millis / MILLIS_PER_SECOND.toDouble()).toString()
    }

    /** A YAML double-quoted scalar: backslash, quote and control characters escaped. */
    fun quote(text: String): String =
        buildString {
            append('"')
            text.forEach { char ->
                when {
                    char == '\\' -> append("\\\\")
                    char == '"' -> append("\\\"")
                    char == '\n' -> append("\\n")
                    char == '\t' -> append("\\t")
                    char == '\r' -> append("\\r")
                    char.code < SPACE || char.code == DELETE -> append("\\u").append(char.code.toString(HEX).padStart(4, '0'))
                    else -> append(char)
                }
            }
            append('"')
        }

    private const val MILLIS_PER_SECOND = 1_000L
    private const val SPACE = 0x20
    private const val DELETE = 0x7f
    private const val HEX = 16

    /** Output lines with 1-based line numbers. */
    private class Lines {
        private val lines = mutableListOf<String>()

        val next: Int get() = lines.size + 1

        fun add(line: String) {
            lines += line
        }

        fun text(): String = lines.joinToString("\n", postfix = "\n")
    }
}
