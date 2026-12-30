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

package az.petek.reporting.domain

import az.petek.evidence.domain.NOT_COVERED
import az.petek.evidence.domain.NotReached
import az.petek.evidence.domain.StepRecord
import az.petek.evidence.domain.StepStatus

/**
 * Recognises the machine-readable failure key an agent or the watchdog writes into a failed step's `detail`
 * (e.g. `mail_timeout: no verification e-mail within 60s`). Reporting must not depend on the agent feature, so its
 * `FailureReason` vocabulary is mirrored in [KNOWN]; a key added there later is still recognised when it leads the
 * detail as `<snake_case_key>:`.
 *
 * It also decides whether a single step record is a failure at all ([isFailure]); [ExpectedOutcomes] adds what needs
 * the whole run (the agent's own records of a lost race), and findings, stability, failed agents and the summary all
 * ask it, so they always agree.
 */
object FailureKeys {
    const val MAIL_TIMEOUT = "mail_timeout"

    /**
     * The test inbox (Mailpit) could not be read at all. Unlike [MAIL_TIMEOUT] this says nothing about the target:
     * it is an environment problem ([environmentProblem]), reported as an agent failure.
     */
    const val MAIL_UNAVAILABLE = "mail_unavailable"

    /**
     * The agent BLOCKs an action with this key when the target refuses it (`report_problem(permission_denied)`), and
     * the orchestrator records any problem the agent reported in a step whose assertions test the refusal
     * (`not_visible`, `http_status` 401/403) with the same key. Both are the EXPECTED outcome of forbidden-action
     * tests, whose verdict comes from those assertions, so such a step is not a failure (see [isExpectedRefusal] and
     * [ExpectedOutcomes], which extends this to the agent's own records of the action).
     */
    const val PERMISSION_DENIED = "permission_denied"

    /**
     * The orchestrator records an actor that lost a race (`only_one_succeeds`) PASSED with this key: refused as
     * already decided, or it found the object decided by the winner. Like [PERMISSION_DENIED] it is the outcome the
     * step expected; the group assertion decides (see [ExpectedOutcomes], which also covers the agent's own records).
     */
    const val LOST_RACE = "lost_race"

    /**
     * The orchestrator fails a race action with this key when its agent claimed success but the target turned down the
     * actor's own request (e.g. `request_failed: POST /tickets/t2/approve -> 500`): the request decides, not the agent.
     * Neither the agent's fault nor proven a target bug on its own, so the judge asks for an investigation.
     */
    const val REQUEST_FAILED = "request_failed"

    /**
     * The site answered 429 because every tester came from one IP (Faza 21): a gap of the test set-up ("tool gap"
     * shelf), with the advice to give each tester its own address (`PETEK_PROXIES`) or exempt the test IP on stage.
     */
    const val RATE_LIMITED = "rate_limited"

    /** The site's guard showed a bot check that did not pass by itself: nothing behind it was tested, so nothing is said of it. */
    const val BOT_CHECK = "bot_check"

    /** `site_health` saw a page go wrong (a script error, a failed request, a page wider than a phone): the site's defect. */
    const val UNHEALTHY_PAGE = "unhealthy_page"

    /** `direct_url` opened another tester's object and the site showed it: a page open to someone who must not see it. */
    const val ACCESS_NOT_REFUSED = "access_not_refused"

    /** `empty_form` sent a form with its text fields empty and the site took it like the filled one: a check is missing. */
    const val EMPTY_FORM_ACCEPTED = "empty_form_accepted"

    /** `empty_form` sent a text that is no address in an e-mail field and the site took it like a real one. */
    const val WRONG_EMAIL_ACCEPTED = "wrong_email_accepted"

    /** `search_form` found the same list whatever was searched for. */
    const val SEARCH_IGNORED = "search_ignored"

    /** `empty_form`: the site took a number that makes no sense (below zero, more than is left) just like a real one. */
    const val WRONG_NUMBER_ACCEPTED = "wrong_number_accepted"

    /** `empty_form`: the number of places or things the page says are left stayed the same after one was taken. */
    const val LEFT_UNCHANGED = "left_unchanged"

    /** `wrong_login`: the site signed somebody in with nothing typed or with a wrong password. */
    const val WRONG_LOGIN_ACCEPTED = "wrong_login_accepted"

    /** `empty_form`: the site opened an account although the repeated password was another one. */
    const val PASSWORD_MISMATCH_ACCEPTED = "password_mismatch_accepted"

    /** `search_form`: the page showed the same list whichever filter was chosen. */
    const val FILTER_IGNORED = "filter_ignored"

    /** `search_form`: a list sorted by price is not in the order of its prices. */
    const val WRONG_SORTING = "wrong_sorting"

    /** `form_trials`: the site took what its own page says it must not take, or turned down what the page allows. */
    const val RULE_BROKEN = "rule_broken"

    /** `form_trials`: a number, a text or an answer is not what the trial expected; a person should look. */
    const val UNEXPECTED_RESULT = "unexpected_result"

    /** `edit_form`: a change the site said it saved was gone when the page was opened again. */
    const val EDIT_LOST = "edit_lost"

    /** The action stopped on a page the site answered with an error: a server error, or an empty page after a link or a form. */
    const val ERROR_PAGE = "error_page"

    /** A brick read a text of the page that is not what the scenario says it must be. */
    const val WRONG_TEXT = "wrong_text"

    /** The browser could not do what was asked: a button that is gone or covered, a page that crashed. */
    const val BROWSER_ERROR = "browser_error"

    /** `double_click` left the same thing in the list more than once. */
    const val SAVED_TWICE = "saved_twice"

    /** `record_checks`: a record the run made is not shown, kept or changed as it was typed. */
    const val RECORD_WRONG = "record_wrong"

    /** `basket_checks`: a basket does not hold, count or sum what the tester put into it. */
    const val BASKET_WRONG = "basket_wrong"

    /** `form_parts`: a form in several parts lost or mixed up what was typed on the way through them. */
    const val PARTS_WRONG = "parts_wrong"

    /**
     * In a step whose `http_status` expects the site to refuse (401/403), the tester's own page sent the forbidden
     * request during the action and the site accepted it (status < 400), whatever the agent said (Faza 24.2): the
     * site's defect, never an expected refusal like [PERMISSION_DENIED].
     */
    const val FORBIDDEN_ACCEPTED = "forbidden_accepted"

    /** Implied by [StepStatus.BLOCKED] when the watchdog left no key of its own. */
    const val BLOCKED = "blocked"

    val KNOWN: List<String> =
        listOf(
            MAIL_TIMEOUT,
            MAIL_UNAVAILABLE,
            "otp_rejected",
            "registration_failed",
            "login_failed",
            "identity_mismatch",
            "loop_detected",
            "step_limit",
            "cost_limit",
            "before_run",
            "after_run",
            "timeout",
            "problem_reported",
            PERMISSION_DENIED,
            "invalid_decision",
            "llm_unavailable",
            "browser_error",
            "missing_prerequisite",
            "flow_failed",
            BLOCKED,
            LOST_RACE,
            REQUEST_FAILED,
            RATE_LIMITED,
            BOT_CHECK,
            UNHEALTHY_PAGE,
            ACCESS_NOT_REFUSED,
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
            WRONG_TEXT,
            ERROR_PAGE,
            FORBIDDEN_ACCEPTED,
            "off_site",
            NOT_COVERED,
            NotReached.NEVER_REACHED,
        )

    /**
     * Keys that say the site itself went wrong, as code saw it: a deterministic check's defect, no e-mail sent, the
     * target turning down a racer's own request.
     */
    private val SITE_KEYS: Set<String> =
        setOf(
            UNHEALTHY_PAGE,
            ACCESS_NOT_REFUSED,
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
            WRONG_TEXT,
            ERROR_PAGE,
            FORBIDDEN_ACCEPTED,
            MAIL_TIMEOUT,
            REQUEST_FAILED,
            "after_run",
        )

    /**
     * Keys of the run's surroundings rather than of the site or the tester's agent: the test inbox, a shared IP, the AI
     * provider, the browser, a wave that could not check a step, a setup step whose event no tester of the run could
     * emit.
     */
    private val ENVIRONMENT_KEYS: Set<String> =
        setOf(
            MAIL_UNAVAILABLE,
            RATE_LIMITED,
            BOT_CHECK,
            "llm_unavailable",
            BROWSER_ERROR,
            NOT_COVERED,
            "emitter_absent",
            // A tester the run went on without: a gap of Pətək itself, never of the site or the tester's agent.
            NotReached.NEVER_REACHED,
            "before_run",
        )

    /** Keys of a check that code made on the site and the site failed, while the tester did all of its own work. */
    private val SITE_CHECK_KEYS: Set<String> =
        setOf(
            UNHEALTHY_PAGE,
            ACCESS_NOT_REFUSED,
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
            FORBIDDEN_ACCEPTED,
        )

    /**
     * Whether [key] is a failed check of the site itself (a page check, an access that was not refused), as opposed to
     * a tester that could not go on: `mail_timeout` is the site's fault too, but its tester did not finish.
     */
    fun isSiteCheckKey(key: String?): Boolean = key in SITE_CHECK_KEYS

    /**
     * Who a failure with [key] is on (Faza 24.13): [FailureCause.SITE] for the site's own defects, [FailureCause.ENVIRONMENT]
     * for the run's surroundings, [FailureCause.AGENT] for everything else, the tester's agent getting lost (a loop, the
     * step limit, a time-out, a problem it reported) and what follows from it (an event never published, an id that
     * could not be read).
     */
    fun causeOf(key: String?): FailureCause =
        when (key) {
            in SITE_KEYS -> FailureCause.SITE
            in ENVIRONMENT_KEYS -> FailureCause.ENVIRONMENT
            else -> FailureCause.AGENT
        }

    /** Keys caused by the test environment rather than by the target or the agent, with what went wrong. */
    private val ENVIRONMENT_PROBLEMS: Map<String, String> =
        mapOf(
            MAIL_UNAVAILABLE to "test inbox unreachable",
            RATE_LIMITED to "the site limited requests from one IP; give each tester its own (PETEK_PROXIES) or exempt the test IP",
            BOT_CHECK to "the site's guard showed a bot check, which is never answered; let the test IP through on stage",
        )

    /** Statuses that mean an action did not complete. */
    val FAILING_STATUSES: Set<StepStatus> = setOf(StepStatus.FAILED, StepStatus.ERROR, StepStatus.BLOCKED)

    // A key must stand alone: `timeout` inside `mail_timeout` or `TimeoutError` is not a match.
    private val knownPattern = Regex("(?<![A-Za-z0-9_])(" + KNOWN.joinToString("|") { Regex.escape(it) } + ")(?![A-Za-z0-9_])")
    private val leadingKeyPattern = Regex("^\\s*\\[?([a-z][a-z0-9]*(?:_[a-z0-9]+)+)]?\\s*:")

    // The agent loop's last turn of a `do` step: `<observation> | outcome: <STATUS> <failure key>: <summary>`.
    private val outcomeKeyPattern = Regex("\\|\\s*outcome:\\s*[A-Z]+\\s+([a-z][a-z0-9]*(?:_[a-z0-9]+)*)\\s*:")

    /**
     * The failure key of [detail], or null when it carries none. A `key:` prefix wins, because the orchestrator
     * writes `<failure key>: <summary>` and the summary is free text; next the key of an agent loop's
     * `| outcome: <STATUS> <key>:` marker, because the observation before it is free text too (an unreachable inbox
     * may say "Request timeout has expired" and is still `mail_unavailable`); otherwise the first known key counts.
     */
    fun find(detail: String?): String? {
        if (detail.isNullOrBlank()) return null
        return leadingKey(detail)
            ?: outcomeKeyPattern.find(detail)?.groupValues?.get(1)
            ?: knownPattern.find(detail)?.groupValues?.get(1)
    }

    private fun leadingKey(detail: String?): String? = detail?.let { leadingKeyPattern.find(it)?.groupValues?.get(1) }

    /**
     * A BLOCKED step the target refused on purpose ([PERMISSION_DENIED]). The key is looked up in the detail and,
     * when the detail names none, in the action (the agent's own `report_problem` record).
     */
    fun isExpectedRefusal(step: StepRecord): Boolean =
        step.status == StepStatus.BLOCKED && (find(step.detail) ?: find(step.action)) == PERMISSION_DENIED

    /**
     * The orchestrator's record of an action that lost a race: PASSED, detail starting with `lost_race:`. Only the
     * leading key counts: a passed record that merely mentions the word (an agent's summary, page text) is no lost
     * race, and treating it as one would hide the agent's failures of that action ([ExpectedOutcomes]).
     */
    fun isLostRace(step: StepRecord): Boolean = step.status == StepStatus.PASSED && leadingKey(step.detail) == LOST_RACE

    /**
     * The action did not complete and that was not the expected outcome. Judged from [step] alone: the agent's own
     * records of a lost race need the rest of the run ([ExpectedOutcomes.isFailure]).
     */
    fun isFailure(step: StepRecord): Boolean = step.status in FAILING_STATUSES && !isExpectedRefusal(step)

    /**
     * What went wrong in the test environment when [key] names such a problem (`mail_unavailable` -> "test inbox
     * unreachable"), or null for keys that are about the target or the agent. The report must not read those as bugs.
     */
    fun environmentProblem(key: String): String? = ENVIRONMENT_PROBLEMS[key]

    /** The failure key of a failed step; null for completed steps, expected refusals and failures without a key. */
    fun of(step: StepRecord): String? {
        if (!isFailure(step)) return null
        return find(step.detail) ?: BLOCKED.takeIf { step.status == StepStatus.BLOCKED }
    }
}

/** Who a failure is on (Faza 24.13): the site, the tester's agent (its model), or the run's surroundings. */
enum class FailureCause { SITE, AGENT, ENVIRONMENT }

/** How many failed steps of one run fall on the site, the agent and the surroundings. */
data class CauseTally(
    val site: Int,
    val agent: Int,
    val environment: Int,
) {
    fun line(): String = "sayt $site · agent $agent · mühit $environment"
}

/**
 * Counts a single run's failed steps by [FailureCause]. A lost race and an expected refusal are not failures.
 * A blocked step with no key of its own counts as [FailureKeys.BLOCKED]. An action counts once: the calls the agent made
 * inside it ([StepRow.partOfAction]) failed with it, or it went on without them.
 */
fun causeTally(steps: List<StepRow>): CauseTally {
    var site = 0
    var agent = 0
    var environment = 0
    steps.forEach { row ->
        if (row.lostRace || row.refused || row.partOfAction) return@forEach
        if (row.status !in FAILING) return@forEach
        val key = FailureKeys.find(row.detail) ?: FailureKeys.BLOCKED.takeIf { row.status == "BLOCKED" }
        when (FailureKeys.causeOf(key)) {
            FailureCause.SITE -> site++
            FailureCause.AGENT -> agent++
            FailureCause.ENVIRONMENT -> environment++
        }
    }
    return CauseTally(site, agent, environment)
}

private val FAILING = setOf("FAILED", "ERROR", "BLOCKED")
