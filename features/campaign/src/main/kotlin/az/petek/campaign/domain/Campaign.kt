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
import java.net.URI
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** A validated campaign: who tests, against what, and which scenario steps they run. */
data class Campaign(
    val settings: CampaignSettings,
    val target: TargetProfile,
    val setup: List<ScenarioStep>,
    val steps: List<ScenarioStep>,
    /** SHA-256 of the source file; identifies the campaign version in run records. */
    val sourceHash: String,
    /** Where settings, assertions and id sources were declared, for validation messages. Empty for code-built campaigns. */
    val sourceLines: SourceLines = SourceLines.NONE,
    /**
     * What the scenario leaves unchecked (`coverage:`, one line each): the roles its explorer never saw the site as, the
     * test ideas it could not write and why. The run records them and its report's summary names them (the owner's
     * decision of 2026-09-30), so a passed run is never read as "everything was checked".
     */
    val coverage: List<String> = emptyList(),
    /** `db_checks:`: database checks made once at the end of the run. */
    val dbChecks: List<DbCheck> = emptyList(),
) {
    val allSteps: List<ScenarioStep> get() = setup + steps

    companion object {
        /** The most `coverage:` lines a campaign keeps, and the longest one. */
        const val MAX_COVERAGE_LINES = 200
        const val MAX_COVERAGE_CHARS = 600
    }
}

data class CampaignSettings(
    val target: URI,
    val testers: Int,
    val seed: Long,
    /** Names given by the user; used first, then the built-in name catalog. */
    val names: List<String>,
    val roles: RoleQuota,
    val departments: List<String>,
    val registration: RegistrationQuota,
    val budget: Budget,
    val onFail: OnFail,
    /** Campaign name from the YAML (`campaign.name`), default = file name without extension. */
    val name: String = "campaign",
    /** How the actors of a step are started (`campaign.pacing`); by default all at once. */
    val pacing: Pacing = Pacing.NONE,
    /** Whether the site has companies (`campaign.tenant`); portal-shaped campaigns keep the default. */
    val tenant: Tenant = Tenant.COMPANY,
    /**
     * `campaign.wave_size` (Faza 21): at most this many testers are live at once. The testers are split in agent order
     * into waves of this size; each wave opens its browsers, runs every step with its own testers only (an event one
     * tester emits reaches only its own wave) and closes them before the next wave starts. Null: everyone at once.
     */
    val waveSize: Int? = null,
    /**
     * Programs run on this machine before the testers start (`campaign.before_run`). A non-zero exit aborts the run.
     * Only a loopback or private target may name them.
     */
    val beforeRun: List<LocalCommand> = emptyList(),
    /** Programs run after the steps and before teardown (`campaign.after_run`). A non-zero exit fails the run. */
    val afterRun: List<LocalCommand> = emptyList(),
)

/**
 * How the actors of one step start their action, so that a real site's per-IP rate limits (e.g. 50 sign-ins a
 * minute) are not hit by every tester signing up at the same instant: actor *n* (in agent id order, from 0) starts no
 * earlier than [startStagger] × *n* after the step began, and at most [maxParallelActors] act at once (null: no
 * limit). Steps with `parallel: true` ignore both: a race needs its actors to start together. Steps without an action
 * (only assertions) are not paced either: they send nothing to the target.
 */
data class Pacing(
    val startStagger: Duration = Duration.ZERO,
    val maxParallelActors: Int? = null,
    /**
     * `action_gap_ms`: the least time between two actions of one tester that can send the site a request (open a page,
     * click, type and press Enter), however fast its AI answers, so a per-user limit such as 100 requests a minute is
     * not hit. Applies in every step, races too (a racer's first action is not delayed). At most [MAX_ACTION_GAP].
     */
    val actionGap: Duration = Duration.ZERO,
) {
    /** Whether this pacing changes anything at all. */
    val isNone: Boolean get() = startStagger == Duration.ZERO && maxParallelActors == null && actionGap == Duration.ZERO

    companion object {
        val NONE: Pacing = Pacing()

        /** A longer gap would look like a stuck tester to the inactivity guard. */
        val MAX_ACTION_GAP: Duration = 60.seconds
    }
}

/**
 * How many testers play each role. [admin], [manager] and [employee] are the roles of a site with companies
 * (`tenant: company`); [others] holds the roles a campaign names itself (`editor: 2`), which a site without companies
 * uses instead.
 */
data class RoleQuota(
    val admin: Int,
    val manager: Int,
    val employee: Int,
    val others: Map<Role, Int> = emptyMap(),
) {
    val total: Int get() = admin + manager + employee + others.values.sum()

    /** Every role with its count, company roles first (also when zero), then [others] in their order. */
    val counts: Map<Role, Int>
        get() = linkedMapOf(Role.ADMIN to admin, Role.MANAGER to manager, Role.EMPLOYEE to employee) + others

    /** Roles with at least one tester. */
    val roles: List<Role> get() = counts.filterValues { it > 0 }.keys.toList()

    fun count(role: Role): Int =
        when (role) {
            Role.ADMIN -> admin
            Role.MANAGER -> manager
            Role.EMPLOYEE -> employee
            else -> others[role] ?: 0
        }

    companion object {
        /** A quota of campaign-named roles only, for a site without companies. */
        fun of(counts: Map<Role, Int>): RoleQuota =
            RoleQuota(
                admin = counts[Role.ADMIN] ?: 0,
                manager = counts[Role.MANAGER] ?: 0,
                employee = counts[Role.EMPLOYEE] ?: 0,
                others = counts.filterKeys { !it.isCompanyRole },
            )
    }
}

/**
 * Whether the site organises its users in companies (e.g. an admin creates one, the others join it) or not (a
 * shop, a blog, a plain sign-in application). Decides the setup steps, the registration modes, the prompt's company
 * context and what the teardown removes.
 */
enum class Tenant(
    val key: String,
) {
    COMPANY("company"),
    NONE("none"),
    ;

    companion object {
        fun fromKey(key: String): Tenant? = entries.firstOrNull { it.key == key.trim().lowercase() }
    }
}

/**
 * How testers get onto the site. With companies ([Tenant.COMPANY]) the non-admins join the admin's company:
 * `invite + companyCode` must equal managers + employees, and `invite` must be at least the number of managers: the
 * target's company-code form has no role field, so whoever joins with the code becomes an employee, and managers
 * therefore always join by invitation. The remaining invitations and every company code go to employees. The YAML may
 * omit it; the loader then splits evenly (invite gets the extra one), but never invites fewer testers than there are
 * managers.
 *
 * Without companies ([Tenant.NONE]) every tester passes its own gate: [self] sign up on their own, [login] sign in with
 * an account the owner gave for their role, [guest] stay visitors; they add up to the testers.
 */
data class RegistrationQuota(
    val invite: Int,
    val companyCode: Int,
    val self: Int = 0,
    val login: Int = 0,
    val guest: Int = 0,
) {
    fun count(mode: RegistrationMode): Int =
        when (mode) {
            RegistrationMode.INVITE -> invite
            RegistrationMode.COMPANY_CODE -> companyCode
            RegistrationMode.SELF -> self
            RegistrationMode.LOGIN -> login
            RegistrationMode.GUEST -> guest
            else -> 0
        }

    /** Testers passing a gate of a site without companies. */
    val gates: Int get() = self + login + guest

    companion object {
        /** Every one of [testers] signs up on their own: the default of a site without companies. */
        fun selfSignUp(testers: Int): RegistrationQuota = RegistrationQuota(0, 0, self = testers)
    }
}

data class Budget(
    val maxStepsPerAgent: Int,
    val maxMinutes: Int,
    /** Recorded model cost that stops further agent decisions. Null means no money cap. */
    val maxCostUsd: Double? = null,
)

enum class OnFail { CONTINUE, ABORT }

enum class StepPhase { SETUP, MAIN }

data class ScenarioStep(
    /** Unique within the campaign. Generated as `setup-1`, `step-3`, ... when the YAML omits it. */
    val id: String,
    val phase: StepPhase,
    val actors: ActorExpression,
    val action: StepAction,
    val emits: EmitSpec?,
    val waitFor: WaitForSpec?,
    val parallel: Boolean,
    val assertions: List<AssertionSpec>,
    val onFail: OnFail?,
    /** 1-based line in the campaign file, for error messages and reports. */
    val line: Int,
    /** The browser window each tester has during this step and its checks; null leaves it as it is. */
    val screen: ScreenSize? = null,
)

/** `screen: 390x844`: a browser window's width and height in CSS pixels. */
data class ScreenSize(
    val width: Int,
    val height: Int,
) {
    override fun toString(): String = "${width}x$height"

    companion object {
        /** Smaller than any phone and larger than any desk: a side outside is a slip of the pen. */
        val SIDES = 200..5000
        private val WRITTEN = Regex("(\\d{1,6})\\s*[x×]\\s*(\\d{1,6})", RegexOption.IGNORE_CASE)

        /** The size [text] says (`390x844`), or null when it says none or a side is outside [SIDES]. */
        fun parse(text: String): ScreenSize? {
            val (width, height) = WRITTEN.matchEntire(text.trim())?.destructured ?: return null
            return ScreenSize(width.toInt(), height.toInt()).takeIf { it.width in SIDES && it.height in SIDES }
        }
    }
}

/**
 * The step tests that an action is forbidden: its assertions check the refusal itself (`not_visible` of the control,
 * `http_status` 401/403 of the request). An agent that could not perform such an action did what the step asked, so
 * the orchestrator lets those assertions decide (AGENTS.md rule 2) instead of the wording of the agent's report.
 */
val ScenarioStep.expectsRefusal: Boolean get() = assertions.any(AssertionSpec::expectsRefusal)

/** `not_visible`, or `http_status` expecting 401/403: the assertion itself checks that the target refuses. */
val AssertionSpec.expectsRefusal: Boolean
    get() =
        when (this) {
            is AssertionSpec.NotVisible -> true
            is AssertionSpec.HttpStatus -> equals in REFUSAL_STATUSES
            else -> false
        }

/** HTTP statuses that mean "refused": unauthenticated and forbidden. */
private val REFUSAL_STATUSES = setOf(401, 403)

sealed interface StepAction {
    /** Natural-language task interpreted by the LLM agent through whitelisted tools only. */
    data class Do(
        val instruction: String,
    ) : StepAction

    /** Deterministic function executed by code (no LLM). */
    data class Run(
        val function: String,
        val args: Map<String, String> = emptyMap(),
    ) : StepAction

    /** A step that only waits and/or asserts. */
    data object None : StepAction
}

/**
 * `emits: announcement_created`, or the long form with an explicit id source and the request that makes the change
 * (`request: "POST /api/announcements"`). The request's answer, as the emitter's own page saw it, is when the change reached
 * the target: its receivers' delivery latency is measured from there (Faza 24.10). Without it the action's first
 * accepted mutating request counts, as an upper bound when it sent several.
 */
data class EmitSpec(
    val event: String,
    val idSource: IdSource?,
    val request: RequestPattern? = null,
)

/** Where the harness reads the id of the object a step created (so the LLM is not the source of truth). */
sealed interface IdSource {
    /** First capture group of the regex applied to the page URL after the step. */
    data class UrlRegex(
        val regex: String,
    ) : IdSource

    /** Field of an oracle response, e.g. `/test/announcements/latest?by={self.email}` + `id`. */
    data class OracleField(
        val path: String,
        val field: String,
    ) : IdSource

    /** Attribute of an element on the page, e.g. `[data-testid=announcement-item]:first-child` + `data-id`. */
    data class DomAttribute(
        val selector: String,
        val attribute: String,
    ) : IdSource

    /**
     * The address of the link in the list row that shows [text] (the created object's own, `{pass}` filled in): the first
     * capture group of [regex] in it. For a form that leaves the tester on a list, where no address names the object.
     */
    data class RowLink(
        val text: String,
        val regex: String,
    ) : IdSource

    /** Fallback: the `object_id` the agent reported with `done`. Marked as agent-reported in evidence. */
    data object AgentReport : IdSource
}

data class WaitForSpec(
    val event: String,
    val timeout: Duration,
)

/** Typed checks executed by code (AGENTS.md rule 2). */
sealed interface AssertionSpec {
    val type: String

    /** The difference of the site this check is known to fail on ([KnownIssue]); null for an ordinary check. */
    val knownIssue: KnownIssue?

    /** The same check with its `known_issue` note. */
    fun withKnownIssue(issue: KnownIssue): AssertionSpec =
        when (this) {
            is VisibleText -> copy(knownIssue = issue)
            is NotVisible -> copy(knownIssue = issue)
            is Oracle -> copy(knownIssue = issue)
            is HttpStatus -> copy(knownIssue = issue)
            is Count -> copy(knownIssue = issue)
            is SavedOnce -> copy(knownIssue = issue)
            is Download -> copy(knownIssue = issue)
            is InView -> copy(knownIssue = issue)
            is LatencyMax -> copy(knownIssue = issue)
            is OnlyOneSucceeds -> copy(knownIssue = issue)
            is Sql -> copy(knownIssue = issue)
            is Db -> copy(knownIssue = issue)
        }

    data class VisibleText(
        val text: String,
        val within: Duration,
        override val knownIssue: KnownIssue? = null,
        /** Whole words only: the text must not be a part of a longer word. */
        val exact: Boolean = false,
    ) : AssertionSpec {
        override val type = "visible_text"
    }

    data class NotVisible(
        val text: String?,
        val selector: String?,
        override val knownIssue: KnownIssue? = null,
        /** Whole words only, for [text]: seeing it inside a longer word does not count as seeing it. */
        val exact: Boolean = false,
    ) : AssertionSpec {
        override val type = "not_visible"
    }

    data class Oracle(
        val path: String,
        val field: String?,
        val equals: String?,
        val contains: String?,
        override val knownIssue: KnownIssue? = null,
    ) : AssertionSpec {
        override val type = "oracle"
    }

    data class HttpStatus(
        val path: String,
        val method: String,
        val equals: Int,
        override val knownIssue: KnownIssue? = null,
    ) : AssertionSpec {
        override val type = "http_status"
    }

    /**
     * What the step created is kept, and kept once: [text] is on the page within [within], no list of the page has two
     * rows of it that say the same, and it is still there after the page is loaded again. [text] must be one only this
     * step writes (`{pass}`).
     */
    data class SavedOnce(
        val text: String,
        val within: Duration,
        override val knownIssue: KnownIssue? = null,
    ) : AssertionSpec {
        override val type = "saved_once"
    }

    /**
     * The step brought a file: within [within] of the check, the page gave the browser one of at least [minBytes] bytes
     * since the step's action began, whose name [nameMatches] finds. No templates: braces belong to the pattern.
     */
    data class Download(
        val nameMatches: String?,
        val minBytes: Int,
        val within: Duration,
        override val knownIssue: KnownIssue? = null,
    ) : AssertionSpec {
        override val type = "download"

        companion object {
            /** A click gives a file up after this long, so a check that waits longer would wait for nothing. */
            val MAX_WITHIN = 120.seconds
        }
    }

    /**
     * The element [selector] names, or the text [text], is wholly within the browser window and nothing lies over it, at
     * the latest after [within]: a visitor sees it without scrolling. Exactly one of the two is set.
     */
    data class InView(
        val text: String?,
        val selector: String?,
        val within: Duration,
        override val knownIssue: KnownIssue? = null,
    ) : AssertionSpec {
        override val type = "in_view"

        /** What is looked for, as reports name it. */
        val target: String get() = selector?.let { "`$it`" } ?: "\"${text.orEmpty()}\""

        companion object {
            private val SELECTOR = Regex("""^([#.\[].*|(role|css|xpath|text)=.*|[a-z][a-z0-9-]*[#.\[]\S.*)$""")

            /** `in_view: "#save"`: a text that is written like a selector is one, any other is looked for on the page. */
            fun isSelector(written: String): Boolean = SELECTOR.matches(written)
        }
    }

    data class Count(
        val selector: String,
        val equals: Int,
        override val knownIssue: KnownIssue? = null,
    ) : AssertionSpec {
        override val type = "count"
    }

    data class LatencyMax(
        val max: Duration,
        override val knownIssue: KnownIssue? = null,
    ) : AssertionSpec {
        override val type = "latency_max"
    }

    /**
     * Exactly one actor of a `parallel` step wins, judged by code from each actor's own requests (AGENTS.md rule 2),
     * never from what the agent says: an actor won when one of its requests matching [request] was accepted
     * (status < 400) and none was refused (403, 409, 422). The YAML form is `{request: "<METHOD> <path regex>",
     * oracle: {path, field, equals}}`; [oracle] adds a check of the target's final state through its test API. The
     * validator requires [request] (Faza 24.5): with none, every mutating request would count, and an unrelated one
     * (a notification marked read) would make a second winner. `only_one_succeeds: true` still reads, as [request] null,
     * so the validator can name the problem with its line.
     */
    data class OnlyOneSucceeds(
        val request: RequestPattern? = null,
        val oracle: OracleCondition? = null,
        override val knownIssue: KnownIssue? = null,
    ) : AssertionSpec {
        override val type = "only_one_succeeds"

        /** The requests that decide: [request], or any mutating request to the target. */
        val effectiveRequest: RequestPattern get() = request ?: RequestPattern.ANY_MUTATION
    }

    /**
     * A read-only query against `PETEK_SQL_URL`. The first cell of the first row must equal [equals]. Only a loopback
     * or private target may use it, and only a single select (see [ReadOnlySql]).
     */
    data class Sql(
        val query: String,
        val equals: String,
        override val knownIssue: KnownIssue? = null,
    ) : AssertionSpec {
        override val type = "sql"
    }

    /**
     * `db`: a read-only query against one of the owner's databases, checked by code (AGENTS.md rule 2).
     *
     * - [source] names the connection `PETEK_SQL_URL_<SOURCE>` of the `.env` file (upper case); null is `PETEK_SQL_URL`.
     * - [query] is a single select; `:name` is bound to [params]`[name]` (a template such as `{self.email}`), and a bare
     *   `{placeholder}` is bound too, so a value is never part of the SQL text.
     * - [rows]: how many rows must come back. [equals] and [matches] (a regular expression the whole value must match)
     *   hold for every row, by column name; with them and no row the check fails. With no expectation at all, at least
     *   one row must come back.
     * - [within]: the database is asked again, once a second, until the expectation holds or this much time passed (a
     *   write that reaches the database later, through a queue). Zero: asked once.
     */
    data class Db(
        val source: String?,
        val query: String,
        val params: Map<String, String> = emptyMap(),
        val rows: Int? = null,
        val equals: Map<String, String> = emptyMap(),
        val matches: Map<String, String> = emptyMap(),
        val within: Duration = Duration.ZERO,
        override val knownIssue: KnownIssue? = null,
    ) : AssertionSpec {
        override val type = "db"

        companion object {
            /** Source and parameter names: lower-case letters, digits and `_`. */
            val NAME_PATTERN: Regex = Regex("[a-z][a-z0-9_]*")

            /** A longer wait would hide a write that never comes; a run step has its own time limit too. */
            val MAX_WITHIN: Duration = 120.seconds

            /** The most rows a check reads; a longer answer is cut and says so. */
            const val MAX_ROWS = 100

            /** The `.env` key of [source]. */
            fun urlKey(source: String?): String = if (source == null) "PETEK_SQL_URL" else "PETEK_SQL_URL_${source.uppercase()}"
        }
    }
}

/**
 * A `db_checks:` entry: a database check made once, after every step ran and before teardown, about the whole run
 * (the rows all testers left behind). Recorded as its own step `db_check:<name>` and its own JUnit test case.
 */
data class DbCheck(
    val name: String,
    val spec: AssertionSpec.Db,
    /** 1-based line in the campaign file. */
    val line: Int,
) {
    /** The step name the check is recorded under. */
    val scenarioStep: String get() = "$STEP_PREFIX$name"

    companion object {
        const val STEP_PREFIX = "db_check:"
        const val MAX_NAME_CHARS = 120
    }
}

/**
 * What the target's test API must say after a race, e.g. `{path: "/test/tickets/{last_id}", field: status, equals:
 * approved}`: `GET` [path] answers 2xx and, with [field], that field exists; with [equals], the field (or the whole
 * body without [field]) equals it. Same rules as the `oracle` assertion.
 */
data class OracleCondition(
    val path: String,
    val field: String? = null,
    val equals: String? = null,
)
