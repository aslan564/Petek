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

import az.petek.campaign.testing.KNOWN_RUN_FUNCTIONS
import az.petek.campaign.testing.campaign
import az.petek.campaign.testing.settings
import az.petek.campaign.testing.step
import az.petek.core.model.Role
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.net.URI
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The request an approval race is decided by. */
private val APPROVE = RequestPattern("POST", ".+/approve")

class DefaultCampaignValidatorTest {
    private val validator = DefaultCampaignValidator()

    private fun issues(campaign: Campaign): List<ValidationIssue> = validator.validate(campaign, KNOWN_RUN_FUNCTIONS)

    /** The single issue of [campaign] whose message contains [fragment]. */
    private fun issue(
        campaign: Campaign,
        fragment: String,
    ): ValidationIssue {
        val all = issues(campaign)
        val matching = all.filter { fragment in it.message }
        check(matching.size == 1) { "expected one issue containing '$fragment', got:\n${all.joinToString("\n")}" }
        return matching.single()
    }

    private val announce = step("announce", emits = "announcement_created", line = 20)

    @Test
    fun `a well-formed campaign has no issues`() {
        val campaign =
            campaign(
                announce,
                step(
                    "read",
                    actor = "employee[*]",
                    waitFor = "announcement_created",
                    assertions =
                        listOf(
                            AssertionSpec.VisibleText("Sabah 10:00", 5.seconds),
                            AssertionSpec.LatencyMax(5000.milliseconds),
                            AssertionSpec.Oracle("/test/announcements/{last_id}/receipts", null, null, "{self.email}"),
                        ),
                ),
                setup = listOf(step("seed", action = StepAction.Run("seed_company"), phase = StepPhase.SETUP)),
            )
        issues(campaign).shouldBeEmpty()
    }

    @Test
    fun `an event may be emitted by one step only, so wait_for and last_id cannot pick up an older step's object`() {
        val campaign =
            campaign(
                step("first", emits = "ticket_created", line = 10),
                step("second", actor = "employee[1]", emits = "ticket_created", line = 20),
                step("flow", actor = "manager[*]", waitFor = "ticket_created", line = 30),
            )

        val problems = issues(campaign).filter { "emitted by more than one step" in it.message }

        problems.map { it.line } shouldBe listOf(10, 20)
        problems.first().message shouldContain "step 'first': event 'ticket_created' is emitted by more than one step"
    }

    @Test
    fun `only the admin may create or seed the company`() {
        val campaign =
            campaign(
                announce,
                setup =
                    listOf(
                        step("owner_signup", actor = "employee[1]", action = StepAction.Run("register_owner"), phase = StepPhase.SETUP),
                        step("seed", actor = "admin | manager[*]", action = StepAction.Run("seed_company"), phase = StepPhase.SETUP),
                        step("join", actor = "employee[*]", action = StepAction.Run("register_and_login"), phase = StepPhase.SETUP),
                    ),
            )

        val problems = issues(campaign).filter { "may only be performed by the admin" in it.message }

        problems.map { it.message.substringBefore(':') } shouldBe listOf("step 'owner_signup'", "step 'seed'")
        problems.first().message shouldContain "run register_owner may only be performed by the admin (the company owner)"
    }

    @Nested
    inner class Settings {
        private val lines =
            SourceLines(
                mapOf(
                    SourceLines.ROOT to 1,
                    "campaign" to 1,
                    "campaign.testers" to 3,
                    "campaign.roles" to 4,
                    "campaign.departments" to 5,
                    "campaign.departments[1]" to 6,
                    "campaign.names" to 7,
                    "campaign.names[1]" to 8,
                    "campaign.budget" to 9,
                    "campaign.budget.max_minutes" to 10,
                    "campaign.target" to 11,
                ),
            )

        private fun with(settings: CampaignSettings) = campaign(announce, settings = settings, sourceLines = lines)

        @Test
        fun `testers must be positive`() {
            val issue =
                issue(
                    with(settings(testers = 0, roles = RoleQuota(0, 0, 0), registration = RegistrationQuota(0, 0))),
                    "campaign.testers must",
                )
            issue.line shouldBe 3
            issue.message shouldContain "campaign.testers must be positive, was 0"
        }

        @Test
        fun `there is no upper limit on the number of testers`() {
            listOf(31, 100, 999, 1_000, 5_000).forEach { testers ->
                val roles = RoleQuota(admin = 1, manager = 3, employee = testers - 4)
                val registration = RegistrationQuota(invite = 3 + (testers - 4) / 2, companyCode = testers - 4 - (testers - 4) / 2)

                issues(with(settings(testers = testers, roles = roles, registration = registration))).shouldBeEmpty()
            }
        }

        @Test
        fun `roles must add up to testers`() {
            val issue = issue(with(settings(testers = 11)), "roles add up")
            issue.line shouldBe 4
            issue.message shouldContain "roles add up to 10 (admin 1 + manager 3 + employee 6) but campaign.testers is 11"
        }

        @Test
        fun `role counts must not be negative`() {
            val roles = RoleQuota(admin = 2, manager = -1, employee = 0)
            val campaign = with(settings(testers = 1, roles = roles, registration = RegistrationQuota(0, -1)))
            issue(campaign, "campaign.roles.manager must not be negative").line shouldBe 4
        }

        @Test
        fun `registration must add up to the non-admin testers`() {
            val issue = issue(with(settings(registration = RegistrationQuota(invite = 5, companyCode = 5))), "registration adds up")
            issue.line shouldBe 1
            issue.message shouldContain
                "registration adds up to 10 (invite 5 + company_code 5) but there are 9 non-admin testers (manager 3 + employee 6)"
        }

        @Test
        fun `every manager must be invited, because managers always join by invitation`() {
            val registrationLines = SourceLines(lines.byPath + mapOf("campaign.registration" to 12, "campaign.registration.invite" to 13))
            val campaign =
                campaign(
                    announce,
                    settings = settings(registration = RegistrationQuota(invite = 2, companyCode = 7)),
                    sourceLines = registrationLines,
                )

            val issue = issue(campaign, "at least roles.manager")

            issue.line shouldBe 13
            issue.message shouldBe
                "campaign.registration.invite is 2 but must be at least roles.manager (3): managers always join by invitation, " +
                "because a company-code sign-up becomes an employee on the target"
            issues(campaign) shouldHaveSize 1
        }

        @Test
        fun `an invite quota equal to the managers is enough`() {
            issues(with(settings(registration = RegistrationQuota(invite = 3, companyCode = 6)))).shouldBeEmpty()
            issues(
                with(settings(roles = RoleQuota(1, 0, 9), registration = RegistrationQuota(invite = 0, companyCode = 9))),
            ).shouldBeEmpty()
        }

        @Test
        fun `the manager rule stays quiet while the counts themselves are negative`() {
            val negativeInvite = with(settings(registration = RegistrationQuota(invite = -1, companyCode = 10)))
            issues(negativeInvite).map { it.message }.forEach { it shouldNotContain "at least roles.manager" }
            val negativeManagers =
                with(settings(roles = RoleQuota(1, -3, 12), registration = RegistrationQuota(invite = 0, companyCode = 9)))
            issues(negativeManagers).map { it.message }.forEach { it shouldNotContain "at least roles.manager" }
        }

        @Test
        fun `registration counts must not be negative`() {
            issue(with(settings(registration = RegistrationQuota(invite = 10, companyCode = -1))), "company_code must not be negative")
            issue(with(settings(registration = RegistrationQuota(invite = -1, companyCode = 10))), "invite must not be negative")
        }

        @Test
        fun `departments must not be empty`() {
            val campaign = with(settings(departments = emptyList()))
            issue(campaign, "must list at least one department").line shouldBe 5
        }

        @Test
        fun `departments must be unique ignoring case`() {
            val issue = issue(with(settings(departments = listOf("IT", "it"))), "listed twice")
            issue.line shouldBe 6
            issue.message shouldContain "department 'it' is listed twice"
        }

        @Test
        fun `departments must be addressable by the actor grammar`() {
            issue(with(settings(departments = listOf("IT", "R&D, Labs"))), "cannot name it").line shouldBe 6
            issue(with(settings(departments = listOf("IT", " "))), "is blank").line shouldBe 6
        }

        @Test
        fun `names must be unique ignoring case`() {
            val issue = issue(with(settings(names = listOf("Əli", "əli"))), "listed twice")
            issue.line shouldBe 8
            issue.message shouldContain "name 'əli' is listed twice"
        }

        @Test
        fun `names must not be blank`() {
            issue(with(settings(names = listOf("Əli", ""))), "campaign.names[1] is blank").line shouldBe 8
        }

        @Test
        fun `the budget must be positive`() {
            val campaign = with(settings(budget = Budget(maxStepsPerAgent = 0, maxMinutes = -5)))
            issue(campaign, "max_steps_per_agent must be positive, was 0").line shouldBe 9
            issue(campaign, "max_minutes must be positive, was -5").line shouldBe 10
        }

        @Test
        fun `the target must be an absolute http URL with a host`() {
            issue(with(settings(target = URI("staging.portal.example"))), "campaign.target").line shouldBe 11
            issue(with(settings(target = URI("ftp://staging.portal.example"))), "campaign.target")
            issue(with(settings(target = URI("https:///path-only"))), "campaign.target")
        }

        @Test
        fun `the target must not carry credentials, and messages never show them`() {
            val issue = issue(with(settings(target = URI("https://bob:hunter2@staging.portal.test/app"))), "must not contain credentials")
            issue.line shouldBe 11
            issue.message shouldContain "'https://***@staging.portal.test/app'"
            issue.message shouldNotContain "hunter2"

            val registry = issues(with(settings(target = URI("https://bob:hunter2@bad_host.test"))))
            registry.map { it.message }.forEach { it shouldNotContain "hunter2" }
            registry shouldHaveSize 2
        }

        @Test
        fun `the name must not be blank`() {
            issue(with(settings().copy(name = " ")), "campaign.name must not be blank")
        }

        @Test
        fun `settings issues have no line in a campaign built in code`() {
            issue(campaign(announce, settings = settings(testers = 11)), "roles add up").line shouldBe null
        }
    }

    @Nested
    inner class Steps {
        @Test
        fun `a campaign needs at least one step`() {
            issue(campaign(), "has no setup or steps")
        }

        @Test
        fun `step ids must be unique across setup and steps`() {
            val campaign =
                campaign(
                    step("same", line = 30),
                    setup = listOf(step("same", phase = StepPhase.SETUP, line = 12)),
                )
            val issue = issue(campaign, "used twice")
            issue.line shouldBe 30
            issue.message shouldContain "step id 'same' is used twice (first used at line 12)"
        }

        @Test
        fun `step ids must not be blank`() {
            issue(campaign(step(" ")), "step id must not be blank")
        }

        @Test
        fun `do text must not be blank`() {
            issue(campaign(step("s", action = StepAction.Do("  "), line = 44)), "do must not be blank").line shouldBe 44
        }

        @Test
        fun `run functions must be known`() {
            val issue = issue(campaign(step("s", action = StepAction.Run("delete_everything"), line = 8)), "unknown run function")
            issue.line shouldBe 8
            issue.message shouldContain "'delete_everything'"
            issue.message shouldContain "known: login, read_email_code, register_and_login"
        }

        @Test
        fun `a login that expects a refusal says exactly that, and a message only goes with it`() {
            fun login(args: Map<String, String>) = campaign(step("s", action = StepAction.Run("login", args), line = 8))

            issues(login(mapOf("expect" to "refused", "message" to "Suspended"))) shouldBe emptyList()
            validator.warnings(login(mapOf("expect" to "refused", "message" to "Suspended"))) shouldBe emptyList()
            validator.warnings(login(mapOf("expect" to "refused"))).single().message shouldContain "passes on any sign-in error"
            issue(login(mapOf("expect" to "refuse")), "expect must be refused, was 'refuse'").line shouldBe 8
            issue(login(mapOf("message" to "Suspended")), "message needs expect: refused")
        }

        @Test
        fun `run may name a brick of the target profile and must give exactly its params`() {
            val brick = Flow(listOf(FlowStep.Fill("#title", "{args.title}"), FlowStep.Click("#save")), listOf("title", "file"))
            val target = TargetProfile.DEFAULT.copy(flows = TargetProfile.DEFAULT_FLOWS + ("create_ticket" to brick))

            fun run(args: Map<String, String>) =
                campaign(step("s", action = StepAction.Run("create_ticket", args), line = 8), target = target)

            issues(run(mapOf("title" to "Printer", "file" to "a.pdf"))).shouldBeEmpty()
            issue(run(mapOf("title" to "Printer")), "brick 'create_ticket' needs args file").line shouldBe 8
            issue(run(mapOf("title" to "x", "file" to "y", "colour" to "red")), "has no param 'colour'").message shouldContain
                "params: title, file"
            issue(campaign(step("s", action = StepAction.Run("nope"))), "unknown run function").message shouldNotContain "create_ticket"
            issue(campaign(step("s", action = StepAction.Run("nope")), target = target), "unknown run function").message shouldContain
                "create_ticket"
        }

        @Test
        fun `a brick may not take a built-in run function's name, and one no step runs is a warning`() {
            val brick = Flow(listOf(FlowStep.Click("#save")))
            val target = TargetProfile.DEFAULT.copy(flows = TargetProfile.DEFAULT_FLOWS + ("seed_company" to brick) + ("unused" to brick))
            val campaign = campaign(step("s"), target = target)

            issue(campaign, "flow 'seed_company' has the name of a built-in run function")
            validator.warnings(campaign).map { it.message }.filter { "no step runs it" in it } shouldContainExactly
                listOf(
                    "flow 'seed_company' is a brick (not one of the built-in flows ${FlowNames.ALL.joinToString(
                        ", ",
                    )}) and no step runs it",
                    "flow 'unused' is a brick (not one of the built-in flows ${FlowNames.ALL.joinToString(", ")}) and no step runs it",
                )
        }

        @Test
        fun `run needs a function name`() {
            issue(campaign(step("s", action = StepAction.Run(" "))), "run needs a function name")
        }

        @Test
        fun `a step without do or run must wait or assert`() {
            issue(campaign(step("idle", action = StepAction.None)), "has neither do nor run")
            val waits = step("waits", action = StepAction.None, waitFor = "announcement_created")
            val asserts = step("asserts", action = StepAction.None, assertions = listOf(AssertionSpec.Count("li", 1)))
            issues(campaign(announce, waits, asserts)).shouldBeEmpty()
        }

        @Test
        fun `wait_for must name an event emitted by an earlier step`() {
            val waiter = step("read", actor = "employee", waitFor = "announcement_created", line = 50)
            issues(campaign(announce, waiter)).shouldBeEmpty()

            val later = issue(campaign(waiter, announce), "waits for 'announcement_created'")
            later.line shouldBe 50
            later.message shouldContain "emitted only by this or a later step"

            val self = step("self", waitFor = "loop", emits = "loop")
            issue(campaign(self), "waits for 'loop', which is emitted only by this or a later step")

            issue(campaign(announce, step("x", waitFor = "ticket_created")), "waits for 'ticket_created', which no step emits")
        }

        @Test
        fun `setup events count as earlier than main steps`() {
            val campaign =
                campaign(
                    step("read", actor = "employee", waitFor = "company_ready"),
                    setup = listOf(step("seed", action = StepAction.Run("seed_company"), emits = "company_ready", phase = StepPhase.SETUP)),
                )
            issues(campaign).shouldBeEmpty()
        }

        @Test
        fun `wait_for timeout must be positive and finite`() {
            val waiter = step("read", actor = "employee", waitFor = "announcement_created", waitTimeout = Duration.ZERO)
            issue(campaign(announce, waiter), "wait_for timeout must be positive")
            val forever = step("read", actor = "employee", waitFor = "announcement_created", waitTimeout = Duration.INFINITE)
            issue(campaign(announce, forever), "wait_for timeout must be finite, was Infinity")
        }

        @Test
        fun `emits needs an event name`() {
            issue(campaign(step("s", emits = " ")), "emits needs an event name")
        }

        @Test
        fun `issues of a code-built campaign use the step line`() {
            issue(campaign(step("s", action = StepAction.Run("nope"), line = 77)), "unknown run function").line shouldBe 77
        }

        @Test
        fun `issues of a loaded campaign use the most specific recorded line`() {
            val lines = SourceLines(mapOf("steps[0]" to 60, "steps[0].run" to 62))
            val campaign = campaign(step("s", action = StepAction.Run("nope"), line = 60), sourceLines = lines)
            issue(campaign, "unknown run function").line shouldBe 62
        }
    }

    @Nested
    inner class Actors {
        @Test
        fun `a department must be one of the campaign departments`() {
            val issue = issue(campaign(step("s", actor = "manager[Finance]", line = 9)), "names department 'Finance'")
            issue.line shouldBe 9
            issue.message shouldContain "which is not in campaign.departments (IT, HR)"
        }

        @Test
        fun `a department with the wrong case gets a hint`() {
            issue(campaign(step("s", actor = "employee[dept=it]")), "names department 'it'").message shouldContain "did you mean 'IT'?"
        }

        @Test
        fun `an actor that can never match a tester is reported`() {
            fun never(actor: String) = issue(campaign(step("s", actor = actor)), "can never match a tester")

            never("admin[IT]")
            never("admin[reg=invite]")
            never("employee[n=7]")
        }

        @Test
        fun `registration and position bounds use the quotas`() {
            val noCodes =
                settings(registration = RegistrationQuota(invite = 9, companyCode = 0))
            issue(campaign(step("s", actor = "employee[reg=company_code]"), settings = noCodes), "can never match a tester")
            issues(campaign(step("s", actor = "employee[reg=invite, n=6]"), settings = noCodes)).shouldBeEmpty()
            issue(campaign(step("s", actor = "employee[reg=invite, n=7]"), settings = noCodes), "can never match a tester")
        }

        @Test
        fun `a manager never joins with the company code`() {
            issue(campaign(step("s", actor = "manager[reg=company_code]")), "can never match a tester")
            issues(campaign(step("s", actor = "manager[reg=invite, n=3]"))).shouldBeEmpty()
            issue(campaign(step("s", actor = "manager[reg=invite, n=4]")), "can never match a tester")
        }

        @Test
        fun `employees are invited only with the invitations left after the managers`() {
            val onlyManagersInvited = settings(registration = RegistrationQuota(invite = 3, companyCode = 6))
            issue(campaign(step("s", actor = "employee[reg=invite]"), settings = onlyManagersInvited), "can never match a tester")
            issues(campaign(step("s", actor = "employee[reg=company_code, n=6]"), settings = onlyManagersInvited)).shouldBeEmpty()

            issues(campaign(step("s", actor = "employee[reg=invite, n=2]"))).shouldBeEmpty()
            issue(campaign(step("s", actor = "employee[reg=invite, n=3]")), "can never match a tester")
        }

        @Test
        fun `an expression without selectors is reported`() {
            val empty = step("s").copy(actors = ActorExpression(emptyList(), ""))
            issue(campaign(empty), "the actor expression is empty")
        }

        @Test
        fun `a role with a zero quota cannot act`() {
            val noManagers = settings(roles = RoleQuota(1, 0, 9))
            issue(campaign(step("s", actor = "manager"), settings = noManagers), "can never match a tester")
            issues(campaign(step("s", actor = "manager | employee"), settings = noManagers)).shouldBeEmpty()
        }

        @Test
        fun `a department holds only the testers the registry deals to it in turn`() {
            // Three managers over five departments sit in IT, HR and Satış; the six employees continue the rotation at
            // Maliyyə: Maliyyə, Əməliyyat, IT, HR, Satış, Maliyyə.
            val five = settings(departments = listOf("IT", "HR", "Satış", "Maliyyə", "Əməliyyat"))
            issues(campaign(step("s", actor = "manager[Satış]"), settings = five)).shouldBeEmpty()
            val finance = issue(campaign(step("s", actor = "manager[Maliyyə]", line = 9), settings = five), "can never match a tester")
            finance.line shouldBe 9
            finance.message shouldContain
                "(the testers are dealt to the departments in turn, so department 'Maliyyə' gets 0 of the 3 'manager' testers)"
            issues(campaign(step("s", actor = "employee[dept=Maliyyə, n=2]"), settings = five)).shouldBeEmpty()
            issue(campaign(step("s", actor = "employee[dept=Maliyyə, n=3]"), settings = five), "can never match a tester")
                .message shouldContain "department 'Maliyyə' gets 2 of the 6 'employee' testers"
            issues(campaign(step("s", actor = "manager[Maliyyə] | manager[IT]"), settings = five)).shouldBeEmpty()
            // Over IT and HR the three managers are IT, HR, IT.
            issues(campaign(step("s", actor = "manager[dept=IT, n=2]"))).shouldBeEmpty()
            issue(campaign(step("s", actor = "manager[dept=HR, n=2]")), "department 'HR' gets 1 of the 3 'manager' testers")
        }

        @Test
        fun `without companies every tester is dealt a department in turn, role after role`() {
            val editor = checkNotNull(Role.fromKey("editor"))
            val reader = checkNotNull(Role.fromKey("reader"))
            val site =
                settings(
                    testers = 5,
                    roles = RoleQuota.of(linkedMapOf(editor to 2, reader to 3)),
                    registration = RegistrationQuota.selfSignUp(5),
                    departments = listOf("A", "B"),
                ).copy(tenant = Tenant.NONE)

            fun on(actor: String) = campaign(step("s", actor = actor), settings = site)

            // a01 editor A, a02 editor B, a03 reader A, a04 reader B, a05 reader A.
            issues(on("editor[B]")).shouldBeEmpty()
            issue(on("editor[dept=B, n=2]"), "department 'B' gets 1 of the 2 'editor' testers")
            issues(on("reader[dept=A, n=2]")).shouldBeEmpty()
            issue(on("reader[dept=B, n=2]"), "department 'B' gets 1 of the 3 'reader' testers")
        }
    }

    @Nested
    inner class Assertions {
        private fun asserting(
            vararg assertions: AssertionSpec,
            actor: String = "employee",
            parallel: Boolean = false,
            waitFor: String? = null,
            action: StepAction = StepAction.Do("Elan yarat"),
        ) = campaign(
            announce,
            step(
                "check",
                actor = actor,
                action = action,
                waitFor = waitFor,
                parallel = parallel,
                assertions = assertions.toList(),
                line = 70,
            ),
        )

        @Test
        fun `latency_max needs an earlier visible_text in the same step`() {
            val waiting = "announcement_created"
            issue(asserting(AssertionSpec.LatencyMax(5.seconds), waitFor = waiting), "must come after a visible_text").line shouldBe 70
            issue(
                asserting(AssertionSpec.LatencyMax(5.seconds), AssertionSpec.VisibleText("x", 5.seconds), waitFor = waiting),
                "must come after a visible_text",
            )
            issues(
                asserting(AssertionSpec.VisibleText("x", 5.seconds), AssertionSpec.LatencyMax(5.seconds), waitFor = waiting),
            ).shouldBeEmpty()
        }

        @Test
        fun `latency_max needs a wait_for because latency is measured from the awaited event`() {
            val issue =
                issue(
                    asserting(AssertionSpec.VisibleText("x", 5.seconds), AssertionSpec.LatencyMax(5.seconds)),
                    "needs the step to wait_for an event",
                )
            issue.line shouldBe 70
            issue.message shouldContain "step 'check', latency_max"
        }

        @Test
        fun `latency_max must be positive and finite`() {
            fun latency(max: Duration) =
                asserting(AssertionSpec.VisibleText("x", 5.seconds), AssertionSpec.LatencyMax(max), waitFor = "announcement_created")

            issue(latency(Duration.ZERO), "ms must be positive")
            issue(latency(Duration.INFINITE), "ms must be finite")
        }

        @Test
        fun `download needs an action in its own step, a pattern that compiles and sensible numbers`() {
            fun download(
                name: String? = null,
                bytes: Int = 1,
                within: Duration = 5.seconds,
            ) = asserting(AssertionSpec.Download(name, bytes, within))

            issues(download("report-.*\\.xlsx$")).shouldBeEmpty()
            issue(asserting(AssertionSpec.Download(null, 1, 5.seconds), action = StepAction.None), "needs a do or run in the same step")
            issue(download(name = "report["), "name_matches is not a valid pattern")
            issue(download(name = " "), "name_matches is not a valid pattern")
            issue(download(bytes = -1), "min_bytes must not be negative")
            issue(download(within = Duration.ZERO), "within_s must be positive")
            issue(download(within = 121.seconds), "within_s must be at most 120")
        }

        @Test
        fun `only_one_succeeds needs the request that decides the race`() {
            val bare = issue(race(AssertionSpec.OnlyOneSucceeds()), "needs the request that decides the race")

            bare.message shouldContain "step 'check', only_one_succeeds"
            bare.message shouldContain "e.g. {request: \"POST .*/approve\"}"
            issues(race(AssertionSpec.OnlyOneSucceeds(APPROVE))).shouldBeEmpty()
        }

        @Test
        fun `only_one_succeeds needs parallel actors`() {
            val issue = issue(asserting(AssertionSpec.OnlyOneSucceeds(), actor = "manager[IT] | manager[HR]"), "needs parallel: true")
            issue.message shouldContain "step 'check', only_one_succeeds"
        }

        @Test
        fun `only_one_succeeds needs actors that can match two testers`() {
            fun racing(actor: String) = asserting(AssertionSpec.OnlyOneSucceeds(APPROVE), actor = actor, parallel = true)

            issues(racing("manager[IT] | manager[HR]")).shouldBeEmpty()
            issues(racing("employee[n=1] | employee[n=2]")).shouldBeEmpty()
            issues(racing("manager[IT]")).shouldBeEmpty()
            issue(racing("admin"), "matches at most 1")
            issue(racing("admin | admin"), "matches at most 1")
            issue(racing("employee[dept=IT, n=1]"), "matches at most 1")
            issue(racing("employee[n=1] | employee[n=1]"), "matches at most 1")
        }

        @Test
        fun `only_one_succeeds needs an action whose outcomes are compared`() {
            val waiting =
                asserting(
                    AssertionSpec.OnlyOneSucceeds(),
                    actor = "manager[IT] | manager[HR]",
                    parallel = true,
                    action = StepAction.None,
                )
            issue(waiting, "needs a do or run").message shouldContain "step 'check', only_one_succeeds"
            val running =
                asserting(
                    AssertionSpec.OnlyOneSucceeds(APPROVE),
                    actor = "manager[IT] | manager[HR]",
                    parallel = true,
                    action = StepAction.Run("login"),
                )
            issues(running).shouldBeEmpty()
        }

        private fun race(spec: AssertionSpec.OnlyOneSucceeds) =
            asserting(
                spec,
                actor = "manager[IT] | manager[HR]",
                parallel = true,
                waitFor = "announcement_created",
                action = StepAction.Do("Approve {last_id}"),
            )

        @Test
        fun `only_one_succeeds accepts a request of any mutating method and a path regex`() {
            listOf("POST", "PUT", "PATCH", "DELETE").forEach { method ->
                issues(race(AssertionSpec.OnlyOneSucceeds(RequestPattern(method, ".+/approve")))).shouldBeEmpty()
            }
            issues(race(AssertionSpec.OnlyOneSucceeds(RequestPattern(null, "/api/.*")))).shouldBeEmpty()
        }

        @Test
        fun `only_one_succeeds refuses a request that no race can be decided by`() {
            val read = issue(race(AssertionSpec.OnlyOneSucceeds(RequestPattern("GET", "/tickets/.+"))), "request method 'GET'")
            read.message shouldContain "step 'check', only_one_succeeds"
            read.message shouldContain "POST, PUT, PATCH, DELETE"
            read.line shouldBe 70
            issue(race(AssertionSpec.OnlyOneSucceeds(RequestPattern("POST", "/tickets/(unclosed"))), "is not a valid regular expression")
        }

        @Test
        fun `only_one_succeeds checks its oracle path and templates`() {
            val oracle = { path: String -> AssertionSpec.OnlyOneSucceeds(APPROVE, OracleCondition(path, "status", "approved")) }

            issues(race(oracle("/test/tickets/{last_id}"))).shouldBeEmpty()
            issue(race(oracle("https://evil.example/steal")), "oracle path must be a path on the target")
            issue(race(oracle("/test/tickets/{event.nothing.id}")), "{event.nothing.id} refers to 'nothing', which no step emits")
            issue(
                race(AssertionSpec.OnlyOneSucceeds(oracle = OracleCondition("/test/tickets/1", " ", null))),
                "oracle field must not be blank",
            )
            issue(
                race(AssertionSpec.OnlyOneSucceeds(oracle = OracleCondition("/test/tickets/1", "status", "{self.password}"))),
                "placeholder {self.password} is not available",
            )
        }

        @Test
        fun `only_one_succeeds refuses an oracle that names one actor, because it is checked once for the group`() {
            val byEmail = OracleCondition("/test/tickets/latest?by={self.email}", "status", "approved")

            val issue = issue(race(AssertionSpec.OnlyOneSucceeds(oracle = byEmail)), "{self.email} has no actor to refer to")
            issue.message shouldContain "step 'check', only_one_succeeds"
            issue(
                race(AssertionSpec.OnlyOneSucceeds(oracle = OracleCondition("/test/tickets/{last_id}", "assignee", "{self.name}"))),
                "{self.name} has no actor to refer to",
            )
            issues(race(AssertionSpec.OnlyOneSucceeds(APPROVE, OracleCondition("/test/tickets/{last_id}", "status", "approved"))))
                .shouldBeEmpty()
        }

        @Test
        fun `only_one_succeeds may be asserted once per step`() {
            val twice =
                race(AssertionSpec.OnlyOneSucceeds()).let { campaign ->
                    campaign.copy(
                        steps =
                            campaign.steps.map { step ->
                                if (step.id == "check") step.copy(assertions = step.assertions + AssertionSpec.OnlyOneSucceeds()) else step
                            },
                    )
                }

            issue(twice, "may appear only once per step").message shouldContain "step 'check', only_one_succeeds"
        }

        @Test
        fun `visible_text needs text and a positive, finite wait`() {
            issue(asserting(AssertionSpec.VisibleText(" ", 5.seconds)), "text must not be blank")
            issue(asserting(AssertionSpec.VisibleText("x", Duration.ZERO)), "within_s must be positive")
            issue(asserting(AssertionSpec.VisibleText("x", Duration.INFINITE)), "within_s must be finite")
        }

        @Test
        fun `not_visible needs exactly one of text and selector`() {
            issue(asserting(AssertionSpec.NotVisible(null, null)), "exactly one of text or selector")
            issue(asserting(AssertionSpec.NotVisible("Approve", "#approve")), "exactly one of text or selector")
            issues(asserting(AssertionSpec.NotVisible("Approve", null))).shouldBeEmpty()
        }

        @Test
        fun `oracle needs a path`() {
            issue(asserting(AssertionSpec.Oracle("", "status", "ok", null)), "path must not be blank")
        }

        @Test
        fun `oracle and http_status paths must stay on the target`() {
            for (path in listOf("https://evil.test/test/x", "//evil.test/x", "/\\evil.test/x", "test/x", "{last_id}")) {
                issue(asserting(AssertionSpec.Oracle(path, null, null, null)), "starting with a single '/'").message shouldContain
                    "step 'check', oracle: path must be a path on the target"
                issue(asserting(AssertionSpec.HttpStatus(path, "GET", 200)), "starting with a single '/'").message shouldContain
                    "step 'check', http_status: path must be a path on the target"
            }
            issues(asserting(AssertionSpec.HttpStatus("/api/tickets/1/approve?next=https://x.test", "POST", 403))).shouldBeEmpty()
        }

        @Test
        fun `with the API on its own host, only http_status checks may call it, and no other host`() {
            val api = TargetProfile.DEFAULT.copy(apiPrefix = "https://api.portal.test/v1")

            fun checking(vararg assertions: AssertionSpec) =
                campaign(announce, step("check", actor = "employee", assertions = assertions.toList(), line = 70), target = api)

            issues(checking(AssertionSpec.HttpStatus("https://api.portal.test/v1/tickets/1/approve", "POST", 403))).shouldBeEmpty()
            issue(checking(AssertionSpec.Oracle("https://api.portal.test/v1/x", "id", "1", null)), "only http_status checks go there")
            issue(checking(AssertionSpec.HttpStatus("https://elsewhere.test/x", "GET", 403)), "starting with a single '/'")
            issue(asserting(AssertionSpec.HttpStatus("https://api.portal.test/v1/x", "GET", 403)), "starting with a single '/'")
        }

        @Test
        fun `http_status needs a known method and a real status`() {
            issue(asserting(AssertionSpec.HttpStatus("/api/x", "FETCH", 200)), "method 'FETCH'")
            issue(asserting(AssertionSpec.HttpStatus("/api/x", "POST", 42)), "must be an HTTP status")
            issue(asserting(AssertionSpec.HttpStatus(" ", "GET", 200)), "path must not be blank")
        }

        @Test
        fun `count needs a selector and a non-negative number`() {
            issue(asserting(AssertionSpec.Count("", 1)), "selector must not be blank")
            issue(asserting(AssertionSpec.Count("li", -1)), "must not be negative")
            issues(asserting(AssertionSpec.Count("li", 0))).shouldBeEmpty()
        }

        @Test
        fun `assertion issues point at the assertion line when known`() {
            val lines = SourceLines(mapOf("steps[1]" to 70, "steps[1].assert[0]" to 72))
            val campaign =
                campaign(
                    announce,
                    step("check", actor = "employee", assertions = listOf(AssertionSpec.LatencyMax(1.seconds)), line = 70),
                    sourceLines = lines,
                )
            issue(campaign, "must come after a visible_text").line shouldBe 72
        }
    }

    @Nested
    inner class Templates {
        @Test
        fun `dates relative to the run's day are allowed in every template`() {
            val campaign =
                campaign(
                    step(
                        "ask",
                        action = StepAction.Do("Ask for leave from {date.plus_7} to {date.plus_9}, not {date.minus_1} or {date.today}"),
                    ),
                    step("book", action = StepAction.Run("seed_company", mapOf("day" to "{date.plus_7}"))),
                    step("check", assertions = listOf(AssertionSpec.Oracle("/test/leave?from={date.plus_7}", null, null, "{date.today}"))),
                )
            issues(campaign).filter { "placeholder" in it.message }.shouldBeEmpty()
        }

        @Test
        fun `a date written wrong is an unknown placeholder, and the message names the date forms`() {
            val issue = issue(campaign(step("s", action = StepAction.Do("Leave from {date.plus_0}"))), "unknown placeholder {date.plus_0}")
            issue.message shouldContain "{date.today}, {date.plus_<n>}, {date.minus_<n>}"
        }

        @Test
        fun `unknown placeholders are rejected`() {
            val issue = issue(campaign(step("s", action = StepAction.Do("Open {page}"), line = 5)), "unknown placeholder {page}")
            issue.line shouldBe 5
            issue.message shouldContain "{last_id}, {pass}, {self.email}, {self.name}"
        }

        @Test
        fun `every step may mark its texts with the pass it runs in`() {
            val posting =
                campaign(
                    step("post", action = StepAction.Do("Post the note 'Hello {pass}'"), emits = "note_posted"),
                    step(
                        "read",
                        actor = "employee[*]",
                        waitFor = "note_posted",
                        assertions =
                            listOf(
                                AssertionSpec.VisibleText("Hello {pass}", 5.seconds),
                                AssertionSpec.Count("li:has-text(\"Hello {pass}\")", 1),
                            ),
                    ),
                )

            issues(posting).shouldBeEmpty()
        }

        @Test
        fun `the password cannot be templated from a campaign file`() {
            issue(campaign(step("s", action = StepAction.Do("Type {self.password}"))), "{self.password} is not available")
        }

        @Test
        fun `all campaign self fields are allowed`() {
            val text = Placeholder.CAMPAIGN_SELF_FIELDS.joinToString(" ") { "{self.$it}" }
            issues(campaign(step("s", action = StepAction.Do(text)))).shouldBeEmpty()
        }

        @Test
        fun `placeholder look-alikes in the wrong case are rejected`() {
            issue(campaign(step("s", action = StepAction.Do("Mail {Self.Email}"))), "'{Self.Email}' looks like a placeholder")
        }

        @Test
        fun `placeholder look-alikes the renderer would leave literal are rejected`() {
            val hyphen =
                step("open", action = StepAction.Do("Open /tickets/{event.ticket-created.id}"))
            issue(campaign(step("t", emits = "ticket-created"), hyphen), "'{event.ticket-created.id}' looks like a placeholder")
            issue(campaign(announce, step("s", action = StepAction.Do("Open { last_id }"))), "'{ last_id }' looks like a placeholder")
        }

        @Test
        fun `braces that cannot be placeholders are left alone`() {
            val text = "Yaz: {\"a\": 1}, \\d{3}, {bir iki}"
            issues(campaign(step("s", action = StepAction.Do(text)))).shouldBeEmpty()
        }

        @Test
        fun `last_id in an action is the event the step waits for, never whatever came last`() {
            // The step's own emit comes only after its action.
            issue(
                campaign(step("s", action = StepAction.Do("Open ticket {last_id}"), emits = "ticket_created")),
                "{last_id} has no event of its own here",
            )
            issue(
                campaign(announce, step("s", action = StepAction.Do("Open {last_id}"))),
                "name another step's object with {event.<name>.id}",
            )
            issues(campaign(announce, step("s", action = StepAction.Do("Open {last_id}"), waitFor = "announcement_created")))
                .shouldBeEmpty()
            issues(campaign(announce, step("s", action = StepAction.Do("Open {event.announcement_created.id}")))).shouldBeEmpty()
        }

        @Test
        fun `assertions may use the id emitted by their own step`() {
            val oracle = AssertionSpec.Oracle("/test/announcements/{last_id}", "status", "published", null)
            val own = step("announce", emits = "announcement_created", assertions = listOf(oracle))
            issues(campaign(own)).shouldBeEmpty()
            issue(campaign(step("s", assertions = listOf(oracle))), "{last_id} has no event of its own here")
            issue(campaign(announce, step("s", assertions = listOf(oracle))), "{last_id} has no event of its own here")
            issues(campaign(announce, step("s", waitFor = "announcement_created", assertions = listOf(oracle)))).shouldBeEmpty()
        }

        @Test
        fun `an event other steps depend on has one emitter or a race`() {
            val everyone = step("post", actor = "employee", emits = "posted")
            val reader = step("read", actor = "manager", waitFor = "posted")

            issue(campaign(everyone, reader), "who finished last").message shouldContain "step 'post'"
            issue(campaign(everyone, step("use", action = StepAction.Do("Open {event.posted.id}"))), "who finished last")
            issues(campaign(step("post", actor = "employee[n=1]", emits = "posted"), reader)).shouldBeEmpty()
            // Nobody depends on it: every tester may emit it, each checking its own object with {last_id}.
            issues(campaign(everyone)).shouldBeEmpty()
            val race =
                step(
                    "post",
                    actor = "manager[IT] | manager[HR]",
                    emits = "posted",
                    parallel = true,
                    assertions = listOf(AssertionSpec.OnlyOneSucceeds(APPROVE)),
                )
            issues(campaign(race, reader)).shouldBeEmpty()
        }

        @Test
        fun `event placeholders need that event emitted before`() {
            val use = step("use", action = StepAction.Do("Open {event.ticket_created.id}"))
            issues(campaign(step("t", emits = "ticket_created"), use)).shouldBeEmpty()
            issue(campaign(use, step("t", emits = "ticket_created")), "which is not emitted by an earlier step")
            issue(campaign(use), "which no step emits")
        }

        @Test
        fun `run arguments are templates too`() {
            val run = StepAction.Run("login", mapOf("as" to "{self.email}", "ticket" to "{last_id}"))
            issue(campaign(step("s", action = run)), "run argument 'ticket': {last_id} has no event of its own here")
        }

        @Test
        fun `every assertion text is checked`() {
            val assertions =
                listOf(
                    AssertionSpec.VisibleText("{a}", 5.seconds),
                    AssertionSpec.NotVisible(null, "{b}"),
                    AssertionSpec.Oracle("{c}", null, "{d}", "{e}"),
                    AssertionSpec.HttpStatus("{f}", "GET", 200),
                    AssertionSpec.Count("{g}", 1),
                )
            val found = issues(campaign(step("s", assertions = assertions))).filter { "unknown placeholder" in it.message }
            found shouldHaveSize 7
        }

        @Test
        fun `a race with more racers than the pacing limit is warned about, never refused`() {
            val race =
                step(
                    "race",
                    actor = "manager",
                    parallel = true,
                    assertions = listOf(AssertionSpec.OnlyOneSucceeds(RequestPattern("POST", ".*/approve"))),
                    line = 70,
                )
            val crowd = step("read", actor = "employee", line = 80)
            val paced = campaign(race, crowd, settings = settings().copy(pacing = Pacing(maxParallelActors = 2)))

            issues(paced).shouldBeEmpty()
            val warning = validator.warnings(paced).single()
            warning.line shouldBe 70
            warning.message shouldContain "race 'race' starts up to 3 testers at the same instant"
            warning.message shouldContain "campaign.pacing.max_parallel_actors (2)"
            // Without a limit, or with one the race fits into, there is nothing to say.
            validator.warnings(campaign(race, crowd)).shouldBeEmpty()
            validator.warnings(campaign(race, crowd, settings = settings().copy(pacing = Pacing(maxParallelActors = 3)))).shouldBeEmpty()
        }

        @Test
        fun `the request an event is written by follows the form of a race request`() {
            val written = { request: RequestPattern ->
                step("announce", emits = "announcement_created").let { it.copy(emits = it.emits!!.copy(request = request)) }
            }

            issues(campaign(written(RequestPattern("POST", "/api/announcements")))).shouldBeEmpty()
            issues(campaign(written(RequestPattern(null, "/api/.*")))).shouldBeEmpty()
            val read = issue(campaign(written(RequestPattern("GET", "/api/announcements"))), "request method 'GET'")
            read.message shouldContain "step 'announce', emits"
            read.message shouldContain "only requests that change something mark when the change reached the target"
            issue(campaign(written(RequestPattern("POST", "/api/(unclosed"))), "is not a valid regular expression")
        }

        @Test
        fun `an id source of a step may only use events from earlier steps`() {
            val oracle = IdSource.OracleField("/test/tickets/{event.ticket_created.id}", "id")
            issue(campaign(step("t", emits = "ticket_created", idSource = oracle)), "emits.id_from: {event.ticket_created.id}")
        }
    }

    @Nested
    inner class IdSources {
        private val lines = SourceLines(mapOf(SourceLines.ROOT to 1, "target_profile.id_sources.ghost" to 14))

        private fun profile(vararg sources: Pair<String, IdSource>) = TargetProfile(emptyMap(), emptyMap(), mapOf(*sources))

        @Test
        fun `every configured id source must belong to an emitted event`() {
            val campaign = campaign(announce, target = profile("ghost" to IdSource.AgentReport), sourceLines = lines)
            val issue = issue(campaign, "no step emits 'ghost'")
            issue.line shouldBe 14
            issue.message shouldContain "target_profile.id_sources.ghost"
        }

        @Test
        fun `url_regex must compile and capture the id`() {
            issue(
                campaign(announce, target = profile("announcement_created" to IdSource.UrlRegex("/a/([0-9]+"))),
                "is not a valid regular expression",
            )
            issue(campaign(announce, target = profile("announcement_created" to IdSource.UrlRegex("/a/\\d{2,}"))), "needs a capture group")
            issues(campaign(announce, target = profile("announcement_created" to IdSource.UrlRegex("/a/(\\d{2,})")))).shouldBeEmpty()
        }

        @Test
        fun `oracle and dom sources need all their parts`() {
            issue(campaign(announce, target = profile("announcement_created" to IdSource.OracleField(" ", "id"))), "oracle path")
            issue(campaign(announce, target = profile("announcement_created" to IdSource.OracleField("/x", ""))), "oracle field")
            issue(campaign(announce, target = profile("announcement_created" to IdSource.DomAttribute("", "data-id"))), "dom selector")
            issue(campaign(announce, target = profile("announcement_created" to IdSource.DomAttribute("li", " "))), "dom attribute")
        }

        @Test
        fun `oracle id sources must stay on the target`() {
            val offsite = IdSource.OracleField("https://evil.test/latest?by={self.email}", "id")
            issue(campaign(announce, target = profile("announcement_created" to offsite)), "oracle path must be a path on the target")
        }

        @Test
        fun `page paths and selectors of the target profile are checked`() {
            val lines = SourceLines(mapOf(SourceLines.ROOT to 1, "target_profile.paths.login" to 17))
            val profile =
                TargetProfile(
                    paths = mapOf("login" to "https://evil.test/login", "ticket" to "/tickets/{last_id}", "home" to "/{Self.Home}"),
                    selectors = mapOf("login.email" to " ", "item" to "[data-id='{event.nope.id}']"),
                    idSources = emptyMap(),
                )
            val found = issues(campaign(announce, target = profile, sourceLines = lines))
            found.single { "target_profile.paths.login must be a path on the target" in it.message }.line shouldBe 17
            found.single { "'{Self.Home}' looks like a placeholder" in it.message }
            found.single { "target_profile.selectors.login.email must not be blank" in it.message }
            found.single { "{event.nope.id} refers to 'nope', which no step emits" in it.message }
            found shouldHaveSize 4
        }

        @Test
        fun `id source templates are checked`() {
            val oracle = IdSource.OracleField("/test/announcements/latest?by={self.password}", "id")
            issue(campaign(announce, target = profile("announcement_created" to oracle)), "{self.password} is not available")
            val fine = IdSource.OracleField("/test/announcements/latest?by={self.email}", "id")
            issues(campaign(announce, target = profile("announcement_created" to fine))).shouldBeEmpty()
        }

        /** The ticket each employee creates, checked through `{last_id}` (Faza 24.6). */
        private val ownTicket = listOf(AssertionSpec.Oracle("/test/tickets/{last_id}", "created_by", "{self.email}", null))

        private fun tickets(
            source: IdSource?,
            actor: String = "employee[*]",
            assertions: List<AssertionSpec> = ownTicket,
        ) = step("ticket", actor = actor, emits = "ticket_created", idSource = source, assertions = assertions, line = 40)

        @Test
        fun `last_id read from the page or from an oracle path that does not name the tester is warned about when many emit`() {
            val firstItem = IdSource.DomAttribute("[data-testid=ticket-item]:first-child", "data-id")
            val campaign = campaign(tickets(firstItem))

            issues(campaign).shouldBeEmpty()
            val warning = validator.warnings(campaign).single()
            warning.line shouldBe 40
            warning.message shouldContain
                "step 'ticket': {last_id} in its checks is the id of each tester's 'ticket_created' object, read from " +
                "dom '[data-testid=ticket-item]:first-child' (data-id) (emits.id_from), but up to 6 testers emit it here"
            warning.message shouldContain "a tester can read a colleague's object made at the same moment"
            warning.message shouldContain "url_regex on the page it lands on, or an oracle path naming the tester"
            warning.message shouldContain "?by={self.email}"
            warning.message shouldNotContain "dom selector naming"
            // The target profile's source for the event counts the same, and so does a department, shared by colleagues.
            val latest = IdSource.OracleField("/test/tickets/latest", "id")
            validator.warnings(campaign(tickets(null), target = profile("ticket_created" to latest))).single().message shouldContain
                "read from oracle '/test/tickets/latest' (id) (target_profile.id_sources.ticket_created)"
            val sameDepartment = IdSource.OracleField("/test/tickets/latest?dept={self.department}", "id")
            validator.warnings(campaign(tickets(sameDepartment))) shouldHaveSize 1
        }

        @Test
        fun `a dom selector naming the tester is warned about too, since the harness reads it as written`() {
            val mine = IdSource.DomAttribute("[data-owner='{self.email}'] [data-testid=ticket-item]", "data-id")

            // ObjectIdReader passes a dom selector to the page unrendered: `{self.email}` there names nobody, so the read
            // finds no element and the id falls back to the agent's report.
            val warning = validator.warnings(campaign(tickets(mine))).single()

            warning.message shouldContain "read from dom '[data-owner='{self.email}'] [data-testid=ticket-item]' (data-id)"
            warning.message shouldContain
                "the harness reads a dom selector as written, so {self.email} in it is not filled in and names nobody"
        }

        @Test
        fun `last_id from a source scoped to the tester, one emitter, a race or checks without last_id say nothing`() {
            listOf(
                IdSource.OracleField("/test/tickets/latest?by={self.email}", "id"),
                IdSource.UrlRegex("/tickets/([0-9]+)"),
                IdSource.AgentReport,
                null,
            ).forEach { source -> validator.warnings(campaign(tickets(source))).shouldBeEmpty() }
            val firstItem = IdSource.DomAttribute("[data-testid=ticket-item]:first-child", "data-id")
            validator.warnings(campaign(tickets(firstItem, actor = "employee[dept=IT, n=1]"))).shouldBeEmpty()
            validator
                .warnings(
                    campaign(tickets(firstItem, assertions = listOf(AssertionSpec.VisibleText("OK", 5.seconds)))),
                ).shouldBeEmpty()
            val race =
                tickets(
                    firstItem,
                    actor = "manager[*]",
                    assertions = ownTicket + AssertionSpec.OnlyOneSucceeds(RequestPattern("POST", ".*/tickets")),
                ).copy(parallel = true)
            validator.warnings(campaign(race)).shouldBeEmpty()
        }
    }

    @Test
    fun `all issues are reported at once`() {
        val campaign =
            campaign(
                step("a", action = StepAction.Run("nope")),
                step("a", actor = "manager[Nowhere]", waitFor = "never"),
                settings = settings(testers = 12),
            )
        issues(campaign) shouldHaveSize 5
    }
}
