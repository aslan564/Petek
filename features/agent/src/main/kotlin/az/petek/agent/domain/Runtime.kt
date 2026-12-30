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

package az.petek.agent.domain

import az.petek.browser.domain.BrowserSession
import az.petek.campaign.domain.TargetProfile
import az.petek.campaign.domain.TemplateContext
import az.petek.core.ids.AgentId
import az.petek.core.ids.CorrelationId
import az.petek.core.ids.RunId
import az.petek.core.model.RegistrationMode
import az.petek.core.model.Role
import az.petek.evidence.domain.NOT_JUDGED
import az.petek.identity.domain.Identity
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration

/** Per-agent scratch values (e.g. `email_code`, `last_object_id`). Only the harness writes them. */
class AgentVariables {
    private val values = ConcurrentHashMap<String, String>()

    operator fun get(key: String): String? = values[key]

    operator fun set(
        key: String,
        value: String,
    ) {
        values[key] = value
    }

    fun snapshot(): Map<String, String> = values.toMap()
}

/**
 * Values shared by all agents of one run and produced during setup: `company_id`, `company_code`,
 * `invite_link:<email>`. Readers can suspend until a value appears. Values are write-once: the first publisher of a
 * key wins, and a later [put] of a different value is refused (returns false) so no agent can change what the others
 * already act on; publishing the same value again is fine.
 */
interface SharedRunState {
    fun get(key: String): String?

    /** Stores [value] under [key] unless the key already holds a different value; returns whether [key] now holds [value]. */
    fun put(
        key: String,
        value: String,
    ): Boolean

    suspend fun await(
        key: String,
        timeout: Duration,
    ): String?

    companion object Keys {
        const val COMPANY_ID = "company_id"
        const val COMPANY_CODE = "company_code"

        fun inviteLink(email: String) = "invite_link:${email.lowercase()}"
    }
}

/**
 * What one agent may know about another tester of the run: who they are and how they join, never how they sign in.
 * There is no password and no phone here, so a colleague's credentials cannot reach another agent's runtime, prompt
 * or evidence by construction (least privilege; AGENTS.md rules 7 and 10).
 */
data class Colleague(
    val agentId: AgentId,
    val displayName: String,
    val email: String,
    val role: Role,
    /** Null for the admin. */
    val department: String?,
    val registration: RegistrationMode,
) {
    companion object {
        fun of(identity: Identity): Colleague =
            Colleague(
                agentId = identity.agentId,
                displayName = identity.displayName,
                email = identity.email,
                role = identity.role,
                department = identity.department,
                registration = identity.registration,
            )
    }
}

/** Everything one agent owns during a run. The identity is read-only (AGENTS.md rule 7). */
data class AgentRuntime(
    val runId: RunId,
    val identity: Identity,
    /** Everyone of the run as [Colleague]s (the admin invites them, agents address them by name); never their secrets. */
    val roster: List<Colleague>,
    val session: BrowserSession,
    val target: TargetProfile,
    val variables: AgentVariables,
    val shared: SharedRunState,
    val runStartedAt: Instant,
    /** Where this agent's storage state is saved after login. */
    val storageStatePath: Path,
    /** The test team's address space: what the agent may type besides its own and its colleagues' addresses. */
    val testMail: TestMail = TestMail.NONE,
    /**
     * The hosts this agent may be on (Faza 24.9): the target's own and the ones the owner allowed (a sign-in service,
     * the host of an e-mail link). A path always resolves against the target; empty allows paths only.
     */
    val siteHosts: Set<String> = emptySet(),
)

/** The scenario step an agent is working on. */
data class StepContext(
    val scenarioStep: String,
    val correlationId: CorrelationId,
    val templates: TemplateContext,
    /** Upper bound of LLM decisions for a `do` step (campaign budget). */
    val maxSteps: Int,
    val timeout: Duration,
    /** Where this agent stands among the step's actors, for functions that share the step's work out (`share: pages`). */
    val share: ActorShare = ActorShare.ALONE,
    /**
     * `campaign.pacing.action_gap_ms`: the least time between two actions of this tester that can send the site a
     * request (open a page, click, type and press Enter), however fast the AI answers. Zero: no gap.
     */
    val actionGap: Duration = Duration.ZERO,
    /** Recorded model cost that stops further decisions; null means the campaign set no money cap. */
    val maxCostUsd: Double? = null,
    /** Cost recorded so far, or null when the provider has not reported one. */
    val spentUsd: () -> Double? = { null },
)

/**
 * Actor [position] (from 0, in agent id order) of the [of] actors of a step. A run function asked to share its work
 * takes only its own part, so N testers do N different parts at the same time instead of all doing the same.
 */
data class ActorShare(
    val position: Int,
    val of: Int,
) {
    init {
        require(of >= 1) { "a step has at least one actor, was $of" }
        require(position in 0 until of) { "position must be in 0 until $of, was $position" }
    }

    companion object {
        val ALONE = ActorShare(0, 1)
    }
}

enum class ActionStatus { SUCCEEDED, FAILED, BLOCKED, ERROR }

/**
 * Why an action failed, as shown in the report (`mail_timeout`, `otp_rejected`, `blocked`, ...). Most reasons are
 * findings about the target or the agent; [MAIL_UNAVAILABLE] and [LLM_UNAVAILABLE] are environment problems (the
 * test inbox or the model could not be reached), reported with [ActionStatus.ERROR].
 */
enum class FailureReason(
    val key: String,
) {
    /** The inbox was reachable, but no usable verification e-mail arrived in time: the target sent nothing. */
    MAIL_TIMEOUT("mail_timeout"),

    /** The test inbox itself could not be read (unreachable, timing out, answering garbage) for the whole wait. */
    MAIL_UNAVAILABLE("mail_unavailable"),
    OTP_REJECTED("otp_rejected"),
    REGISTRATION_FAILED("registration_failed"),
    LOGIN_FAILED("login_failed"),
    IDENTITY_MISMATCH("identity_mismatch"),
    LOOP_DETECTED("loop_detected"),
    STEP_LIMIT("step_limit"),
    COST_LIMIT("cost_limit"),
    TIMEOUT("timeout"),
    PROBLEM_REPORTED("problem_reported"),
    PERMISSION_DENIED("permission_denied"),
    INVALID_DECISION("invalid_decision"),
    LLM_UNAVAILABLE("llm_unavailable"),
    BROWSER_ERROR("browser_error"),
    MISSING_PREREQUISITE("missing_prerequisite"),

    /** A brick (a flow a `run: <name>` step executes) stopped: a step's element or text did not show up. */
    FLOW_FAILED("flow_failed"),

    /** A brick read a text of the page and it is not what the scenario says it must be. */
    WRONG_TEXT("wrong_text"),

    /**
     * `site_health` found broken links, console or network errors, slow requests, a bad back button or layout, or the
     * site broke (a server error) where a sign-in was to be refused.
     */
    UNHEALTHY_PAGE("unhealthy_page"),

    /**
     * The action stopped on a page the site itself answered with an error: a server error, or a link or form that led to an
     * empty page with a status of 400 or more. Decided by code from the browser's requests, whatever the agent said.
     */
    ERROR_PAGE("error_page"),

    /**
     * The site answered `429 Too Many Requests` during the action: every tester came from one IP address. A gap of the
     * test set-up, not a bug of the site (Faza 21); `PETEK_PROXIES` gives each tester its own address.
     */
    RATE_LIMITED("rate_limited"),

    /**
     * The page is a bot check the site's guard put before the site, and it did not pass by itself. It is never answered or
     * gone around, so nothing was learned about the site: a gap of the test set-up, like [RATE_LIMITED].
     */
    BOT_CHECK("bot_check"),

    /** `direct_url`: a page of someone else's object opened for a tester who must not see it. */
    ACCESS_NOT_REFUSED("access_not_refused"),

    /** `empty_form`: the site took a form with its text fields empty just like the filled one. */
    EMPTY_FORM_ACCEPTED("empty_form_accepted"),

    /** `empty_form`: the site took a text that is no address in an e-mail field just like a real address. */
    WRONG_EMAIL_ACCEPTED("wrong_email_accepted"),

    /** `search_form`: the page showed the same list whatever was searched for. */
    SEARCH_IGNORED("search_ignored"),

    /** `empty_form`: the site took a number that makes no sense (below zero, more than is left) just like a real one. */
    WRONG_NUMBER_ACCEPTED("wrong_number_accepted"),

    /** `empty_form`: the number of places or things the page says are left stayed the same after one was taken. */
    LEFT_UNCHANGED("left_unchanged"),

    /** `wrong_login`: the site signed somebody in with nothing typed or with a wrong password. */
    WRONG_LOGIN_ACCEPTED("wrong_login_accepted"),

    /** `empty_form`: the site opened an account although the repeated password was another one. */
    PASSWORD_MISMATCH_ACCEPTED("password_mismatch_accepted"),

    /** `search_form`: the page showed the same list whichever filter was chosen. */
    FILTER_IGNORED("filter_ignored"),

    /** `search_form`: a list sorted by price is not in the order of its prices. */
    WRONG_SORTING("wrong_sorting"),

    /** `form_trials`: the site took what its own page says it must not take, or turned down what the page allows. */
    RULE_BROKEN("rule_broken"),

    /** `form_trials`: a number, a text or an answer is not what the trial expected; a person should look. */
    UNEXPECTED_RESULT("unexpected_result"),

    /** `edit_form`: a change the site said it saved was gone when the page was opened again. */
    EDIT_LOST("edit_lost"),

    /** `double_click`: one double click on a form's button left the same thing in the list more than once. */
    SAVED_TWICE("saved_twice"),

    /** `record_checks`: a record this run made is not shown, kept or changed as it was typed. */
    RECORD_WRONG("record_wrong"),

    /** `basket_checks`: a basket does not hold, count or sum what the tester put into it. */
    BASKET_WRONG("basket_wrong"),

    /** `form_parts`: a form in several parts lost or mixed up what was typed on the way through them. */
    PARTS_WRONG("parts_wrong"),

    /**
     * A forbidden-action step: the tester's own page sent the very request the step expects the site to refuse, and
     * the site accepted it (status < 400). Decided by code from the browser's requests, whatever the agent said.
     */
    FORBIDDEN_ACCEPTED("forbidden_accepted"),

    /**
     * The page kept leaving the site under test for a host that is neither the target's nor one the owner allowed: it
     * was brought back and left again (Faza 24.9). When that host is the site's own sign-in or mail, it belongs in
     * `allowed_hosts` of the target profile.
     */
    OFF_SITE("off_site"),
    ;

    companion object {
        /**
         * Keys of failures that are a defect of the site a check found, not a tester that could not go on: a setup
         * step that fails with one of them (the pages checked before signing in) leaves its tester in the run.
         */
        val SITE_DEFECT_KEYS: Set<String> =
            setOf(
                UNHEALTHY_PAGE,
                ACCESS_NOT_REFUSED,
                FORBIDDEN_ACCEPTED,
                EMPTY_FORM_ACCEPTED,
                WRONG_EMAIL_ACCEPTED,
                SEARCH_IGNORED,
                WRONG_NUMBER_ACCEPTED,
                LEFT_UNCHANGED,
                WRONG_LOGIN_ACCEPTED,
                RULE_BROKEN,
                UNEXPECTED_RESULT,
                PASSWORD_MISMATCH_ACCEPTED,
                FILTER_IGNORED,
                WRONG_SORTING,
                EDIT_LOST,
                SAVED_TWICE,
                RECORD_WRONG,
                BASKET_WRONG,
                PARTS_WRONG,
            ).map { it.key }.toSet()
    }
}

data class ActionOutcome(
    val status: ActionStatus,
    val summary: String,
    /** Id of an object the action created, when known (used for `emits`). */
    val objectId: String? = null,
    val failureReason: FailureReason? = null,
    /** Number of LLM decisions (do) or sub-actions (run) performed. */
    val stepsTaken: Int = 0,
    /** What the page itself showed to be wrong during the action ([PageErrors.shown], a page left blank); it fails nothing. */
    val pageErrors: List<String> = emptyList(),
) {
    val succeeded: Boolean get() = status == ActionStatus.SUCCEEDED

    /** False for a check that did its work but could not tell what the site did with it ([NOT_JUDGED]). */
    val judged: Boolean get() = !succeeded || !summary.startsWith(NOT_JUDGED)
}
