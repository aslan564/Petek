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

import az.petek.campaign.domain.Budget
import az.petek.campaign.domain.RoleQuota
import az.petek.campaign.domain.TargetProfile
import az.petek.campaign.domain.Tenant
import az.petek.core.model.RegistrationMode
import az.petek.core.model.Role
import az.petek.explorer.domain.ExplorationId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Names of the deterministic `run` functions a generated setup uses (the agent module's built-ins by default). */
data class SetupFunctions(
    val registerOwner: String = "register_owner",
    val seedCompany: String = "seed_company",
    val join: String = "register_and_login",
    /** The blind site-wide checks (Faza 13). */
    val siteHealth: String = "site_health",
    /** What a visitor sees on each page, checked by code (Faza 19). */
    val pageChecks: String = "page_checks",
    /** Someone else's object opened by its address (Faza 13). */
    val directUrl: String = "direct_url",
    /** A form sent with its text fields empty, compared with the filled one (2026-12-29). */
    val emptyForm: String = "empty_form",
    val searchForm: String = "search_form",
    /** A list sorted, filtered, searched and paged, compared with what the page says about it. */
    val listChecks: String = "list_checks",
    val doubleClick: String = "double_click",
    val editForm: String = "edit_form",
    /** The sign-in form with nothing and with a wrong password (2026-12-29). */
    val wrongLogin: String = "wrong_login",
    /** A form filled in as the page's own rules suggest, each time with what must follow (2026-12-29). */
    val formTrials: String = "form_trials",
    /** Makes a record of its own with a form and follows it through the site ([az.petek.explorer.domain.NewRecordForms]). */
    val recordChecks: String = "record_checks",
    /** Fills a shop's basket, looks at it, changes it and leaves it empty again; nothing is ordered. */
    val basketChecks: String = "basket_checks",
    /** Goes through a form in several parts and back ([az.petek.explorer.domain.FormSteps]). */
    val formParts: String = "form_parts",
    /** The AI looks for mistakes of one page on its own, and code decides which of them are true. */
    val suspicions: String = "suspicions",
)

/**
 * The fixed frame of a generated campaign: a small team that can express every covered idea (two managers for races,
 * several employees for real-time fan-out), its departments, and the limits of the assertions it writes.
 *
 * @property oracleResources resources the caller knows the target's test API serves (`GET /test/<resource>/latest?by=`
 *   and `GET /test/<resource>/{id}`, docs/TARGET_CONTRACT.md), besides those the trial touch proved (Faza 25.2). Only
 *   these get oracle id sources and oracle checks: an oracle path the target does not serve would make every generated
 *   check fail. Empty by default: no site is assumed to serve any.
 */
data class ScenarioSettings(
    val team: RoleQuota = RoleQuota(admin = 1, manager = PER_ROLE, employee = FAN_OUT),
    /** The owner's departments; empty: those the explorer saw ([az.petek.explorer.domain.Departments]), else one of the draft's own. */
    val departments: List<String> = emptyList(),
    val seed: Long = 42,
    val budget: Budget = Budget(maxStepsPerAgent = 40, maxMinutes = 20),
    val setup: SetupFunctions = SetupFunctions(),
    val visibleWithin: Duration = 10.seconds,
    val waitTimeout: Duration = 30.seconds,
    val maxLatency: Duration = 5_000.milliseconds,
    val forbiddenStatus: Int = 403,
    val oracleResources: Set<String> = emptySet(),
    /** Whether the drafts are for a site with companies (the frame above) or without ([forSiteWithoutCompanies]). */
    val tenant: Tenant = Tenant.COMPANY,
    /** Without companies: the gate of each role's testers (`self`, `login`, `guest`); a role not listed signs up. */
    val gates: Map<Role, RegistrationMode> = emptyMap(),
    /** The owner gave [team]; otherwise a company draft builds it from the roles the explorer saw ([withSeenRoles]). */
    val teamGiven: Boolean = false,
) {
    init {
        if (tenant == Tenant.COMPANY) {
            require(team.admin == 1) { "a generated campaign has exactly one admin, who owns the company" }
            require(team.manager >= 0 && team.employee >= 0) { "role counts must not be negative" }
        } else {
            require(team.total > 0) { "a generated campaign needs at least one tester" }
        }
    }

    /**
     * The time a run may take grows with its [steps], so a big site's draft is not cut off in the middle; never less than
     * [budget]. A check of a list or of a record works for minutes on its own, so [longMinutes] of those come on top and never
     * take the time of the other steps.
     */
    fun forSteps(
        steps: Int,
        longMinutes: Int = 0,
    ): ScenarioSettings {
        val needed = minOf(steps * MINUTES_PER_STEP, MOST_MINUTES) + longMinutes
        return if (needed <= budget.maxMinutes) this else copy(budget = budget.copy(maxMinutes = needed))
    }

    /**
     * On a site with companies, the team made of the roles the explorer saw signed in (Faza 25.2) unless the owner gave
     * one: the admin who owns the company, two managers when a manager was seen (so a race has its pair), a few
     * employees when an employee was seen (for real-time fan-out); a role nobody saw gets no testers.
     */
    fun withSeenRoles(seenRoles: Collection<String>): ScenarioSettings {
        if (teamGiven || tenant != Tenant.COMPANY) return this
        val seen = seenRoles.mapNotNull(Role::fromKey).toSet()
        return copy(
            team =
                RoleQuota(
                    admin = 1,
                    manager = if (Role.MANAGER in seen) PER_ROLE else 0,
                    employee = if (Role.EMPLOYEE in seen) FAN_OUT else 0,
                ),
        )
    }

    /** The gate of [role]'s testers on a site without companies. */
    fun gateOf(role: Role): RegistrationMode = gates[role] ?: RegistrationMode.SELF

    /**
     * The frame for a site without companies (Faza 13), with [testers] testers when the owner chose a count:
     *
     * - a site seen only anonymously: every tester is a visitor ([perRole] without a count);
     * - a site the owner gave accounts for ([accounts], how many of each role): the testers sign in with those, whether or
     *   not the site has a sign-up; each account serves one tester, and the rest of the count are visitors;
     * - a site with a sign-up: every tester signs up ([signUp]), the testers shared evenly among the roles the explorer
     *   saw signed in ([perRole] each without a count, two so a race has its pair);
     * - a site with a sign-in but no sign-up: [perRole] testers of each such role sign in with the owner's accounts
     *   (the `login` gate), and the rest of the count are visitors, since each account serves one tester.
     *
     * No departments, no company setup.
     */
    fun forSiteWithoutCompanies(
        seenRoles: Collection<String>,
        perRole: Int = PER_ROLE,
        signUp: Boolean = true,
        testers: Int? = null,
        accounts: Map<String, Int> = emptyMap(),
    ): ScenarioSettings {
        require(testers == null || testers >= 1) { "a draft needs at least one tester, was $testers" }
        val signedIn =
            seenRoles
                .filter { it != VISITOR.key }
                .mapNotNull(Role::fromKey)
                .distinct()
                .sortedBy { it.key }
        val given = signedIn.associateWith { accounts[it.key] ?: 0 }.filterValues { it > 0 }
        val counts: Map<Role, Int>
        val gates: Map<Role, RegistrationMode>
        when {
            signedIn.isEmpty() -> {
                counts = mapOf(VISITOR to (testers ?: perRole))
                gates = mapOf(VISITOR to RegistrationMode.GUEST)
            }

            given.isNotEmpty() -> {
                val wanted = testers ?: (perRole * given.size)
                val signing = dealt(wanted, given)
                val visitors = if (testers == null) 0 else wanted - signing.values.sum()
                counts = signing + (if (visitors > 0) mapOf(VISITOR to visitors) else emptyMap())
                gates = given.mapValues { RegistrationMode.LOGIN } + (VISITOR to RegistrationMode.GUEST)
            }

            signUp -> {
                counts = evenly(testers ?: (perRole * signedIn.size), signedIn)
                gates = signedIn.associateWith { RegistrationMode.SELF }
            }

            else -> {
                val signing = minOf(testers ?: Int.MAX_VALUE, perRole * signedIn.size)
                val visitors = (testers ?: signing) - signing
                counts = evenly(signing, signedIn) + (if (visitors > 0) mapOf(VISITOR to visitors) else emptyMap())
                gates = signedIn.associateWith { RegistrationMode.LOGIN } + (VISITOR to RegistrationMode.GUEST)
            }
        }
        return copy(team = RoleQuota.of(counts), departments = emptyList(), tenant = Tenant.NONE, gates = gates)
    }

    /**
     * This frame with [testers] testers on a site with companies: the one admin, the managers it has (fewer when the
     * count leaves no room) and every other tester an employee.
     */
    fun withTesters(testers: Int): ScenarioSettings {
        require(testers >= 1) { "a draft needs at least one tester, was $testers" }
        if (tenant != Tenant.COMPANY || testers == team.total) return this
        val managers = minOf(team.manager, testers - 1)
        return copy(team = RoleQuota(admin = 1, manager = managers, employee = testers - 1 - managers))
    }

    /** [total] testers shared evenly among [roles] (the first ones get the rest); a role left without one is not listed. */
    private fun evenly(
        total: Int,
        roles: List<Role>,
    ): Map<Role, Int> =
        roles
            .mapIndexed { index, role -> role to total / roles.size + if (index < total % roles.size) 1 else 0 }
            .filter { it.second > 0 }
            .toMap()

    /** [total] testers dealt round the roles, none getting more than it has accounts in [most]. */
    private fun dealt(
        total: Int,
        most: Map<Role, Int>,
    ): Map<Role, Int> {
        val counts = LinkedHashMap<Role, Int>()
        repeat(minOf(total, most.values.sum())) {
            val role = most.keys.filter { (counts[it] ?: 0) < most.getValue(it) }.minBy { counts[it] ?: 0 }
            counts.merge(role, 1, Int::plus)
        }
        return counts
    }

    companion object {
        const val PER_ROLE = 2

        /** What [forSteps] gives a step, and the most it gives a run. */
        private const val MINUTES_PER_STEP = 2
        private const val MOST_MINUTES = 60

        /** The most minutes a run with checks of lists and records gets for all but [SUSPICION_MINUTES], and what one such check may take. */
        const val LONGEST_RUN = 90
        const val LIST_MINUTES = 5
        const val RECORD_MINUTES = 4

        /** What one look of the AI at a page may take, on top of [LONGEST_RUN]: it never takes the place of another check. */
        const val SUSPICION_MINUTES = 8

        /** Pages the AI looks at on its own in one draft: each takes a tester some minutes and AI answers. */
        const val MAX_SUSPICIOUS = 3

        /** How many minutes the long checks may take in a run of [steps] others. */
        fun longMinutesBeside(steps: Int): Int = LONGEST_RUN - minOf(steps * MINUTES_PER_STEP, MOST_MINUTES)

        /** Employees of a company draft by default: enough for a message to reach several at once. */
        const val FAN_OUT = 3

        /**
         * The one department of a company draft when neither the owner named any nor the explorer saw one: the draft's
         * own test company gets it through `seed_company`; nothing is assumed of the site.
         */
        const val OWN_DEPARTMENT = "Test"

        /** The role of a site's visitors: what the explorer saw without an account (`anonymous`). */
        val VISITOR: Role = checkNotNull(Role.fromKey("anonymous"))
    }
}

/** What to generate a draft from: the model of [explorationId], grounded by [instructions] (default: the exploration's). */
data class ScenarioRequest(
    val explorationId: ExplorationId,
    val instructions: String? = null,
    /**
     * How many action ideas the draft writes (the owner's decision of 2026-12-02: ten, so that a subject with four
     * kinds of checks, such as a ticket's permission, happy path, real-time delivery and approval race, gets them all
     * beside two other subjects). Every idea is a few `do` steps of the testers' AI, so more places cost more per run.
     */
    val maxIdeas: Int = DEFAULT_IDEAS,
    /** The target implements the `/test/...` API of docs/TARGET_CONTRACT.md: use it for ids and oracle checks. */
    val testApi: Boolean = false,
    val name: String? = null,
    /** `none`: the site has no companies; the draft signs its testers up (or lets them visit) instead of seeding one. */
    val tenant: Tenant = Tenant.COMPANY,
    /** How many testers the draft has (the owner's choice); null keeps the frame's own team. */
    val testers: Int? = null,
    /**
     * The site's owner has not proved it is theirs (ADR-0012), so only a visitor run may start there: the draft does not
     * send the site's sign-in and sign-up forms, which would make a draft that only reads one that writes.
     */
    val readOnly: Boolean = false,
    /** What the owner wrote about the site's paths, selectors and flows; null when they wrote nothing. */
    val profile: TargetProfile? = null,
    /** How many accounts of each role the owner gave for the site; its testers sign in with them instead of signing up. */
    val accounts: Map<String, Int> = emptyMap(),
) {
    init {
        require(maxIdeas in 1..MAX_IDEAS) { "maxIdeas must be in 1..$MAX_IDEAS, was $maxIdeas" }
        require(name == null || name.isNotBlank()) { "a draft name must not be blank" }
        require(testers == null || testers in 1..MAX_TESTERS) { "testers must be in 1..$MAX_TESTERS, was $testers" }
    }

    companion object {
        const val MAX_IDEAS = 50
        const val DEFAULT_IDEAS = 10
        const val MAX_TESTERS = 999
    }
}
