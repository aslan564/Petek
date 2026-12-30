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

import az.petek.agent.application.RunFunction
import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.StepContext
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserContextLostException
import az.petek.browser.domain.FormField
import az.petek.campaign.domain.FlowNames
import az.petek.core.model.RegistrationMode
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * `wrong_login`: the sign-in form of the button `submit` on `page` is sent empty, then with a wrong password; a site that
 * lets either in fails with `wrong_login_accepted` (2026-12-29). A tester with an account of its own types its real
 * address, once, so a site that checks only whether the address is known is told too; a visitor types an address nobody has.
 *
 * In means: the password field is gone, nothing was refused, and the page offers to sign out or the sign-in page no
 * longer shows its form. A form that is gone without either is not judged, and the summary says so. A tester who was
 * signed in is signed out for it and signs in again with the `login` flow. It sends forms, so it never runs in a visitor run.
 */
internal class WrongLoginRunFunction(
    private val engine: RunEngine,
    private val flows: FlowRunner,
) : RunFunction {
    override val name: String = RunFunctions.WRONG_LOGIN

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            val page =
                args["page"]?.trim()?.takeIf { it.startsWith("/") }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "wrong_login needs a page argument starting with '/'")
            val submit =
                args["submit"]?.trim()?.ifEmpty { null }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "wrong_login needs a submit argument, the form's button")

            open(page)
            val signedIn = isVisible(TargetFlows.USER_NAME) || !waitFor(submit, FORM_WAIT)
            if (signedIn) {
                forget()
                open(page)
            }
            val outcome =
                try {
                    tryBoth(page, submit)
                } catch (e: BrowserContextLostException) {
                    throw e
                } catch (e: BrowserActionException) {
                    // The check ends here, but the tester still goes on: it is signed in again like after any other end.
                    notJudged("the browser could not go on (${e.message})")
                }
            if (signedIn && runtime.identity.registration != RegistrationMode.GUEST) {
                flows.run(this, FlowNames.LOGIN, FlowProgress(), FailureReason.LOGIN_FAILED)
            }
            outcome
        }

    private suspend fun RunTrace.tryBoth(
        page: String,
        submit: String,
    ): ActionOutcome {
        if (!waitFor(submit, FORM_WAIT)) return notJudged("$submit was not shown on ${addressOf(page)}")
        val fields = act("read the fields of the form") { runtime.session.formFields(submit) }.orEmpty()
        val password =
            fields.firstOrNull { it.type == "password" }
                ?: return notJudged("the form of $submit on ${addressOf(page)} asks for no password")
        val account = fields.firstOrNull { it.type in ACCOUNT_TYPES }
        val known = runtime.identity.registration != RegistrationMode.GUEST
        val address = if (known) runtime.identity.email else "petek-nobody@example.com"

        val found = mutableListOf<String>()
        val unclear = mutableListOf<String>()
        val attempts =
            listOfNotNull(
                Attempt("nothing typed", account?.let { mapOf(it.selector to "") }.orEmpty() + (password.selector to "")),
                account?.let {
                    Attempt(
                        "a wrong password for '$address'",
                        mapOf(it.selector to address, password.selector to WRONG_PASSWORD),
                    )
                },
            )
        for ((index, attempt) in attempts.withIndex()) {
            if (index > 0) {
                open(page)
                if (!waitFor(submit, FORM_WAIT)) break
            }
            val answer = send(page, submit, fields, password, attempt.values)
            when (answer.verdict) {
                Verdict.IN -> {
                    captureScreenshot()
                    found += "${addressOf(page)} signed the tester in with ${attempt.words} (${answer.words})."
                }

                Verdict.UNCLEAR -> {
                    unclear += "with ${attempt.words} the form went away without a word (${answer.words})"
                }

                Verdict.OUT -> {}
            }
            if (answer.verdict != Verdict.OUT) forget()
        }
        return when {
            found.isNotEmpty() -> failed(FailureReason.WRONG_LOGIN_ACCEPTED, found.joinToString(" Also: "))
            unclear.isNotEmpty() -> notJudged(unclear.joinToString("; "))
            else -> succeeded("${addressOf(page)} let nobody in with ${attempts.joinToString(" or ") { it.words }}.")
        }
    }

    private suspend fun RunTrace.send(
        page: String,
        submit: String,
        fields: List<FormField>,
        password: FormField,
        values: Map<String, String>,
    ): Answer {
        FormValues.fill(this, fields, values)
        if (staysHeldBack(submit)) return Answer(Verdict.OUT, "$submit stays disabled")
        val before = visibleLines(runtime.session)
        val address = currentUrl()
        runtime.session.mutations(now())
        val since = now()
        click(submit)
        val (writes, lines) = settle(runtime.session, since, before)
        val said = lines.firstOrNull { REFUSAL.containsMatchIn(it) }
        val words =
            listOfNotNull(
                writes.joinToString { it.describe() }.ifEmpty { "nothing was sent" },
                "now on ${currentUrl().substringBefore('?')}".takeIf { currentUrl() != address },
                (said ?: lines.firstOrNull())?.let { "it says '${it.take(MAX_LINE)}'" },
            ).joinToString("; ")
        val stays = runtime.session.isSelectorVisible(password.selector)
        val verdict =
            when {
                stays || writes.any { it.status >= REFUSED_FROM } -> Verdict.OUT

                // A page for somebody signed in may hold any word, so what it offers counts before what it says.
                lines.any { SiteWords.SIGN_OUT.containsMatchIn(it) } -> Verdict.IN

                said != null -> Verdict.OUT

                sentAway(page, submit) -> Verdict.IN

                else -> Verdict.UNCLEAR
            }
        return Answer(verdict, words)
    }

    /** A form that checks what was typed lets its button go within a moment; one that never does turned the data down itself. */
    private suspend fun RunTrace.staysHeldBack(submit: String): Boolean {
        repeat(HELD_BACK_LOOKS) {
            if (!isHeldBack(submit)) return false
            delay(LOOK_AGAIN)
        }
        return isHeldBack(submit)
    }

    /** Whether the sign-in page, opened again, leads elsewhere: the site takes the browser for somebody signed in. */
    private suspend fun RunTrace.sentAway(
        page: String,
        submit: String,
    ): Boolean {
        open(page)
        if (waitFor(submit, AGAIN_WAIT)) return false
        return !currentUrl().substringBefore('?').trimEnd('/').endsWith(addressOf(page).substringBefore('?').trimEnd('/'))
    }

    private suspend fun RunTrace.forget() {
        act("forget the sign-in") { runtime.session.forgetSignIn() }
    }

    private fun notJudged(why: String) = couldNotJudge("the sign-in", "$why.")

    private data class Attempt(
        val words: String,
        val values: Map<String, String>,
    )

    private data class Answer(
        val verdict: Verdict,
        val words: String,
    )

    private enum class Verdict { IN, OUT, UNCLEAR }

    private companion object {
        const val WRONG_PASSWORD = "Wrong-password-7"
        val ACCOUNT_TYPES = setOf("text", "email", "tel")
        val FORM_WAIT = 10.seconds
        val AGAIN_WAIT = 3.seconds
        const val HELD_BACK_LOOKS = 5
        val LOOK_AGAIN = 200.milliseconds
        const val REFUSED_FROM = 400
        const val MAX_LINE = 80

        /** How sites in the languages under test turn a sign-in down; also what they ask for before they decide. */
        val REFUSAL =
            Regex(
                "error|invalid|incorrect|wrong|required|unknown|denied|failed|" +
                    "not (found|match|valid|recogni)|n't (match|exist|recogni|find)|" +
                    "unable|no (such )?(user|account)|try again|attempts|locked|blocked|captcha|robot|verif|" +
                    "please (enter|fill|provide|type)|" +
                    "xəta|səhv|yanlış|düzgün deyil|tapılmadı|mövcud deyil|uyğun|yenidən cəhd|bloklan|daxil edin|doldur|vacib|mütləq|kod|" +
                    "ошибк|неверн|неправильн|не найден|не существует|не совпада|попыт|заблок|введите|заполните|код|" +
                    SiteWords.OTHER_REFUSALS,
                RegexOption.IGNORE_CASE,
            )
    }
}
