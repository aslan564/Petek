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

package az.petek.agent.application.runs

import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.AgentVariableKeys
import az.petek.agent.domain.FailureReason
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.AgentTestData.sel
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.DialogType
import az.petek.browser.domain.ErrorElsewhere
import az.petek.browser.domain.PageHealth
import az.petek.campaign.domain.TargetProfile
import az.petek.evidence.domain.ArtifactType
import az.petek.evidence.domain.StepStatus
import az.petek.mail.domain.MailPurpose
import az.petek.mail.domain.MailboxException
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.longs.shouldBeInRange
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.text.Normalizer
import kotlin.time.Duration.Companion.seconds

/** `login`, `verify_identity`, `read_email_code`, `logout` and the standard registry. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionRunFunctionsTest {
    private val identity = AgentTestData.itEmployee
    private val fixture = RunFunctionFixture(identity)
    private val password = identity.password.reveal()
    private val shownName = AgentTestData.sel("session.user_name")

    @Test
    fun `the standard registry offers every built-in function`() {
        fixture.registry.names shouldBe RunFunctions.NAMES
        RunFunctions.NAMES shouldBe
            setOf(
                "login",
                "verify_identity",
                "read_email_code",
                "register_owner",
                "seed_company",
                "register_and_login",
                "logout",
                "site_health",
                "direct_url",
                "empty_form",
                "search_form",
                "list_checks",
                "basket_checks",
                "form_parts",
                "suspicions",
                "double_click",
                "edit_form",
                "wrong_login",
                "form_trials",
                "record_checks",
                "page_checks",
            )
    }

    @Test
    fun `login signs in, saves the storage state and records every sub-action`() =
        runTest {
            fixture.site.existingAccount(identity)

            val outcome = fixture.run("login")

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.stepsTaken shouldBe 6
            fixture.site.signedIn?.email shouldBe identity.email.lowercase()
            fixture.browser.actions shouldContainExactly
                listOf(
                    "navigate /login",
                    "fillSelector ${sel("login.email")}=${identity.email}",
                    "fillSelector ${sel("login.password")}=$password",
                    "clickSelector ${sel("login.submit")}",
                    "saveStorageState ${fixture.runtime.storageStatePath}",
                )
            fixture.actions("login") shouldContainExactly
                listOf(
                    "login: open /login",
                    "login: fill login.email \"${identity.email}\"",
                    "login: fill login.password \"***\"",
                    "login: click login.submit",
                    "login: wait for session.user_name",
                    "login: save storage state",
                )
            val final = fixture.steps.last()
            final.action shouldBe "run login"
            final.status shouldBe StepStatus.PASSED
            final.correlationId shouldBe AgentTestData.CORRELATION_ID
            final.scenarioStep shouldBe "setup-login"
            fixture.artifactsOf(ArtifactType.SCREENSHOT).single().stepId shouldBe final.stepId
            fixture.artifactsOf(ArtifactType.A11Y) shouldHaveSize 0
            fixture.assertPasswordNotRecorded()
        }

    @Test
    fun `a dialog a sub-action made the page open is noted in that sub-action's evidence`() =
        runTest {
            fixture.site.existingAccount(identity)
            val submit = "clickSelector ${sel("login.submit")}"
            fixture.browser.onAction = { action ->
                if (action == submit) fixture.browser.openDialog(DialogType.ALERT, "Xoş gəlmisiniz, ${identity.displayName}")
            }

            val outcome = fixture.run("login")

            outcome.status shouldBe ActionStatus.SUCCEEDED
            val click = fixture.steps.single { it.action == "login: click login.submit" }
            click.detail shouldBe "Browser dialogs (accepted): alert \"Xoş gəlmisiniz, ${identity.displayName}\"."
            fixture.steps.filter { it != click }.forEach { it.detail.orEmpty() shouldNotContain "Browser dialogs" }
        }

    @Test
    fun `each dialog is noted once, by the sub-action that caused it, not again when the function concludes`() =
        runTest {
            fixture.site.existingAccount(identity)
            fixture.browser.onAction = { action ->
                if (action.startsWith("saveStorageState")) fixture.browser.openDialog(DialogType.CONFIRM, "Səhifədən çıxılsın?")
            }

            fixture.run("login")

            fixture.steps.single { it.action == "login: save storage state" }.detail shouldBe
                "Browser dialogs (accepted): confirm \"Səhifədən çıxılsın?\"."
            fixture.steps
                .last()
                .detail
                .orEmpty() shouldNotContain "Browser dialogs"
        }

    @Test
    fun `a refused login fails with the site's error message and saves nothing`() =
        runTest {
            fixture.site.existingAccount(AgentTestData.identity(4, password = "another-password", name = identity.displayName))

            val outcome = fixture.run("login")

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.LOGIN_FAILED
            outcome.summary shouldContain "Yanlış e-poçt və ya şifrə"
            fixture.storageStateSaved() shouldBe false
            fixture.steps.last().status shouldBe StepStatus.FAILED
            // The run's own record and the sub-action it failed at both keep the page's accessibility tree.
            fixture.artifactsOf(ArtifactType.A11Y).last().stepId shouldBe fixture.steps.last().stepId
            fixture.artifactsOf(ArtifactType.A11Y).size shouldBe 2
        }

    @Test
    fun `verify_identity passes when the page shows this agent's name`() =
        runTest {
            fixture.site.existingAccount(identity)
            fixture.run("login")

            val outcome = fixture.run("verify_identity")

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldBe "The session shows 'Cəmil Əliyev'."
        }

    @Test
    fun `verify_identity reports another user's session as an identity mismatch`() =
        runTest {
            fixture.site.existingAccount(identity)
            fixture.site.shownNameOverride = "Əli Kərimov"
            fixture.run("login")

            val outcome = fixture.run("verify_identity")

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.IDENTITY_MISMATCH
            outcome.summary shouldBe "The session shows 'Əli Kərimov' but this agent is 'Cəmil Əliyev'."
        }

    @Test
    fun `a site that shows who is signed in by the e-mail address names the tester too`() =
        runTest {
            fixture.site.existingAccount(identity)
            fixture.site.shownNameOverride = identity.email.uppercase()
            fixture.run("login")

            fixture.run("verify_identity").summary shouldBe "The session shows '${identity.email.uppercase()}'."
        }

    @Test
    fun `a site that shows who is signed in inside a field names the tester too, and another person there is told`() =
        runTest {
            fixture.site.existingAccount(identity)
            fixture.site.shownNameOverride = ""
            fixture.run("login")
            fixture.browser.fieldValues[shownName] = identity.displayName
            fixture.run("verify_identity").status shouldBe ActionStatus.SUCCEEDED

            fixture.browser.fieldValues[shownName] = "Əli Kərimov"
            fixture.run("verify_identity").failureReason shouldBe FailureReason.IDENTITY_MISMATCH
        }

    @Test
    fun `the address typed into a sign-in form that is still shown is no proof of a sign-in`() =
        runTest {
            fixture.site.existingAccount(identity)
            fixture.site.shownNameOverride = ""
            fixture.run("login")
            fixture.browser.fieldValues[shownName] = identity.email
            fixture.browser.visibleSelectors += fixture.runtime.target.resolveSelector("register.submit")
            fixture.run("verify_identity").status shouldBe ActionStatus.SUCCEEDED

            val asking =
                listOf("login.password", "register.password", "verify.code").map(fixture.runtime.target::resolveSelector) +
                    "input[type=\"password\"]:not([autocomplete=\"new-password\"])"
            for (field in asking) {
                fixture.browser.visibleSelectors += field
                fixture.run("verify_identity").failureReason shouldBe FailureReason.LOGIN_FAILED
                fixture.browser.visibleSelectors -= field
            }
            fixture.browser.visibleSelectors += asking.last()

            // An account page has a field for a new password beside the name.
            fixture.browser.fieldValues[shownName] = identity.displayName
            fixture.run("verify_identity").status shouldBe ActionStatus.SUCCEEDED
        }

    @Test
    fun `verify_identity without a session is a login failure`() =
        runTest {
            val outcome = fixture.run("verify_identity")

            outcome.failureReason shouldBe FailureReason.LOGIN_FAILED
            outcome.summary shouldContain "Not signed in"
        }

    @Test
    fun `where nobody knows how the site shows the user's name, a page without a sign-in form is a sign-in`() =
        runTest {
            val nameless = RunFunctionFixture(identity, contractSite = false, target = TargetProfile.DEFAULT.copy(namesUser = false))
            nameless.run("verify_identity").status shouldBe ActionStatus.SUCCEEDED

            nameless.browser.visibleSelectors += nameless.runtime.target.resolveSelector("login.password")
            nameless.run("verify_identity").failureReason shouldBe FailureReason.LOGIN_FAILED
        }

    @Test
    fun `names are compared trimmed, with collapsed whitespace and in Unicode NFC`() {
        val decomposed = Normalizer.normalize("  Şəhla \n  Çələbiyeva ", Normalizer.Form.NFD)
        TargetFlows.normalizeName(decomposed) shouldBe "Şəhla Çələbiyeva"
    }

    @Test
    fun `read_email_code stores the newest code for the agent and keeps which e-mail it came from`() =
        runTest {
            fixture.verification.sendCode(identity.email, "777111")

            val outcome = fixture.run("read_email_code")

            outcome.status shouldBe ActionStatus.SUCCEEDED
            fixture.runtime.variables[AgentVariableKeys.EMAIL_CODE] shouldBe "777111"
            fixture.verification.calls.single() shouldBe (identity.email to MailPurpose.CODE)
            // The message's id, never the code, is kept with the step: the report can point at that very e-mail.
            val await = fixture.steps.single { it.action == "read_email_code: await e-mail code for ${identity.email}" }
            await.detail shouldBe "message msg-1"
        }

    @Test
    fun `read_email_code fails with mail_timeout after a minute without mail`() =
        runTest {
            val outcome = fixture.run("read_email_code")

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.MAIL_TIMEOUT
            currentTime shouldBe 60_000
            fixture.runtime.variables[AgentVariableKeys.EMAIL_CODE].shouldBeNull()
        }

    @Test
    fun `read_email_code reports an unreachable inbox as mail_unavailable, not as a missing e-mail`() =
        runTest {
            fixture.verification.outage = MailboxException("Mailpit at http://127.0.0.1:8025: search failed (ConnectException)")

            val outcome = fixture.run("read_email_code")

            outcome.status shouldBe ActionStatus.ERROR
            outcome.failureReason shouldBe FailureReason.MAIL_UNAVAILABLE
            outcome.summary shouldBe "Test inbox unreachable: Mailpit at http://127.0.0.1:8025: search failed (ConnectException)"
            currentTime shouldBe 60_000
            val (await, final) = fixture.steps.takeLast(2)
            await.action shouldBe "read_email_code: await e-mail code for ${fixture.runtime.identity.email}"
            await.status shouldBe StepStatus.ERROR
            await.detail shouldBe "mail_unavailable: Mailpit at http://127.0.0.1:8025: search failed (ConnectException)"
            final.action shouldBe "run read_email_code"
            final.status shouldBe StepStatus.ERROR
            final.detail shouldBe
                "mail_unavailable: Test inbox unreachable: Mailpit at http://127.0.0.1:8025: search failed (ConnectException)"
            fixture.runtime.variables[AgentVariableKeys.EMAIL_CODE].shouldBeNull()
        }

    @Test
    fun `logout signs out and is harmless when already signed out`() =
        runTest {
            fixture.run("logout").summary shouldBe "Already signed out."
            fixture.browser.actions shouldBe emptyList()

            fixture.site.existingAccount(identity)
            fixture.run("login")
            val outcome = fixture.run("logout")

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldBe "Signed out."
            fixture.site.signedIn.shouldBeNull()
        }

    @Test
    fun `a run function that exceeds the step timeout fails with timeout`() =
        runTest {
            val outcome = fixture.run("read_email_code", timeout = 20.seconds)

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.TIMEOUT
            currentTime shouldBe 20_000
            fixture.steps.last().action shouldBe "run read_email_code"
        }

    @Test
    fun `a browser failure ends the function with browser_error`() =
        runTest {
            fixture.browser.failOn = { it.startsWith("navigate") }

            val outcome = fixture.run("login")

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.BROWSER_ERROR
            outcome.summary shouldContain "scripted failure: navigate /login"
            fixture.steps.first().status shouldBe StepStatus.ERROR
        }

    private fun refusedAccount() =
        fixture.site.existingAccount(AgentTestData.identity(4, password = "another-password", name = identity.displayName))

    @Test
    fun `an expected refusal passes on the site's own error, with the message asked for`() =
        runTest {
            refusedAccount()

            val outcome = fixture.run("login", mapOf("expect" to "refused", "message" to "yanlış e-poçt"))

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "Yanlış e-poçt və ya şifrə"
            fixture.storageStateSaved() shouldBe false
            fixture.run("login", mapOf("expect" to "refused", "message" to "dayandırılıb")).failureReason shouldBe
                FailureReason.LOGIN_FAILED
        }

    @Test
    fun `a sign-in that goes through where a refusal is expected is a defect of the site`() =
        runTest {
            fixture.site.existingAccount(identity)

            val outcome = fixture.run("login", mapOf("expect" to "refused"))

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.ACCESS_NOT_REFUSED
        }

    @Test
    fun `a server error is no refusal`() =
        runTest {
            refusedAccount()
            fixture.browser.onAction = { action ->
                if (action == "clickSelector ${sel("login.submit")}") fixture.browser.mutated("POST", "/login", 503)
            }

            val outcome = fixture.run("login", mapOf("expect" to "refused"))

            outcome.status shouldBe ActionStatus.FAILED
            outcome.summary shouldContain "POST /login -> 503"
            // The site broke, not the tester: the report counts it as the site's defect.
            outcome.failureReason shouldBe FailureReason.UNHEALTHY_PAGE
        }

    @Test
    fun `a sign-in the site's declared API breaks on is no refusal, also when only the preflight was answered`() =
        runTest {
            refusedAccount()
            fixture.browser.pageHealth = PageHealth(emptyList(), listOf("OPTIONS https://api.portal.test/login -> 500"), emptyList())

            val outcome = fixture.run("login", mapOf("expect" to "refused"))

            outcome.status shouldBe ActionStatus.FAILED
            outcome.summary shouldContain "OPTIONS https://api.portal.test/login -> 500"
            outcome.failureReason shouldBe FailureReason.UNHEALTHY_PAGE
        }

    private val brokenElsewhere = listOf(ErrorElsewhere("POST", "https://api.portal.test/login", 500))

    @Test
    fun `an error of an address nobody declared as the API leaves the refusal undecided and names the address`() =
        runTest {
            refusedAccount()
            fixture.browser.pageHealth = PageHealth(emptyList(), emptyList(), emptyList(), brokenElsewhere)

            val outcome = fixture.run("login", mapOf("expect" to "refused"))

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.MISSING_PREREQUISITE
            outcome.summary shouldContain "https://api.portal.test"
            outcome.summary shouldContain "api_prefix"
        }

    @Test
    fun `an analytics service that fails does not touch a refusal the site itself answered`() =
        runTest {
            refusedAccount()
            fixture.browser.pageHealth = PageHealth(emptyList(), emptyList(), emptyList(), brokenElsewhere)
            fixture.browser.onAction = { action ->
                if (action == "clickSelector ${sel("login.submit")}") fixture.browser.mutated("POST", "/login", 401)
            }

            fixture.run("login", mapOf("expect" to "refused")).status shouldBe ActionStatus.SUCCEEDED
        }

    @Test
    fun `a rejected login of the contract ends as soon as the page shows its error`() =
        runTest {
            refusedAccount()

            fixture.run("login").failureReason shouldBe FailureReason.LOGIN_FAILED

            currentTime shouldBeInRange 2_000L..5_000L
        }
}
