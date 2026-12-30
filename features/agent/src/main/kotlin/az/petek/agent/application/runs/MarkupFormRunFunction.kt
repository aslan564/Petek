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
import az.petek.browser.domain.FormField
import az.petek.browser.domain.FormParts
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/**
 * `markup_form`: a tester types a harmless tag nobody knows (`<petek-1a2b-1>Petek 1a2bx1</petek-1a2b-1>`) into the text fields of the form
 * that the button `submit` of `page` sends. A site shows it as the text it is, takes it out or turns it down. One that makes an
 * element of it may do the same with the script of a stranger, and that is told (`markup_run`), with the field it was typed
 * in. The tag does nothing: it has no script, no address and no look of its own. That the text stayed a text is said only when
 * it was seen somewhere; else nobody can tell (another tester may be the one who is shown it).
 *
 * Looked for as it is typed (a preview), after the form is sent, on the parts after it when its own button leads on, which are
 * passed as long as they only lead on too ([FormParts]), and on `page` and `list` (optional) opened anew. A field that asks for code is left alone. A site that
 * refuses such a name gets a plain one the second time, with the tag in its longer texts only, and one that refuses that too
 * gets plain words alone: that the tag is why is said only when those are taken. A form that opens an account is sent by a
 * browser that is signed out, each time for a new one ([AccountForms]).
 */
internal class MarkupFormRunFunction(
    private val engine: RunEngine,
    private val accounts: AccountForms,
) : RunFunction {
    override val name: String = RunFunctions.MARKUP_FORM

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            fun needed(key: String): String =
                args[key]?.trim()?.ifEmpty { null } ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "$name needs a $key argument")
            val list = args["list"]?.trim()?.ifEmpty { null }
            if (list != null && !list.startsWith("/")) {
                throw RunFailure(FailureReason.MISSING_PREREQUISITE, "$name: the list argument must start with '/'")
            }
            Markup(this, accounts, needed("page"), needed("submit"), list, tagOf(this, step)).run()
        }

    private class Markup(
        private val trace: RunTrace,
        private val accounts: AccountForms,
        private val page: String,
        private val submit: String,
        private val list: String?,
        private val tag: String,
    ) {
        private val session = trace.runtime.session

        /** The name of each field by the tag that was typed into it. */
        private val typed = LinkedHashMap<String, String>()

        /** The tags seen on a page as the text they are. */
        private val shown = LinkedHashSet<String>()
        private var count = 0

        /** Whether the form opens an account, and how often it was sent: every account has a name of its own. */
        private var signsUp = false
        private var sends = 0

        /** How often the button of the form was pressed. */
        private var sent = 0

        suspend fun run(): ActionOutcome {
            val first = trace.formOn(page, submit) ?: return notJudged("the form was not shown")
            if (first.none(::takesMarkup)) return notJudged("it has no field for free text")
            // Somebody wrote it, and it would be written over.
            first.firstOrNull { takesMarkup(it) && it.value.isNotBlank() }?.let { return notJudged("'${it.label}' holds a text already") }
            signsUp = accounts.opens(trace, page, first)
            return accounts.around(trace, signsUp) { judge(if (signsUp) signedOut() else first) }
        }

        /** The form as a browser nobody is signed in to is shown it. */
        private suspend fun signedOut(): List<FormField> {
            session.forgetSignIn()
            return trace.formOn(page, submit).orEmpty()
        }

        private suspend fun formAgain(): List<FormField>? = if (signsUp) signedOut().ifEmpty { null } else trace.formOn(page, submit)

        private suspend fun judge(first: List<FormField>): ActionOutcome {
            if (first.none(::takesMarkup)) return notJudged("the form was not shown to a browser that is signed out")
            val tried = go(first, ::takesMarkup)
            if (typed.isEmpty()) return notJudged("its fields take no text that long")
            tried.found?.let { return told(it) }
            var taken = tried.result
            if (taken.ruled && first.any { it.type == LONG_TEXT && takesMarkup(it) } &&
                first.any { it.type != LONG_TEXT && takesMarkup(it) }
            ) {
                val again = formAgain() ?: return notJudged("the form was not shown again")
                val second = go(again) { it.type == LONG_TEXT && takesMarkup(it) }
                second.found?.let { return told(it) }
                taken = second.result
            }
            if (taken.turnedDown && !taken.ruled) {
                return notJudged("it was not taken, and the site did not say that the tag is why (${taken.describe()})")
            }
            // Words that read like a refusal are none when the site took what was sent: then its pages tell.
            if (taken.ruled && taken.writes.none { it.status < REFUSED_FROM }) {
                // A site that turns down plain words too, or whose good news reads like a refusal, says nothing about the tag.
                val again = formAgain() ?: return notJudged("the form was not shown again")
                val plain = go(again) { false }.result
                if (!plain.turnedDown) {
                    return succeeded("The form on ${trace.addressOf(page)} does not take a tag in a text (${taken.describe()}).${left()}")
                }
            }
            for (address in listOfNotNull(list, page).distinct()) {
                if (!trace.opens(address)) continue
                settle(session, trace.now(), visibleLines(session))
                madeOf()?.let { return told("$it on ${trace.addressOf(address)}") }
                look()
            }
            val (seen, unseen) =
                typed.entries.partition { it.key in shown }.let { (one, other) ->
                    one.map { it.value } to
                        other.map { it.value }
                }
            if (seen.isEmpty()) return notJudged("it took the text, but none of its pages shows it to this tester")
            val rest =
                (unseen.toSet() - seen.toSet())
                    .ifEmpty { null }
                    ?.let { " Not shown to this tester: ${it.joinToString()}." }
                    .orEmpty()
            return succeeded(
                "What was typed into ${seen.distinct().joinToString()} of the form on ${trace.addressOf(
                    page,
                )} stayed a text.$rest${left()}",
            )
        }

        private class Sent(
            val result: FormResult,
            /** Where a tag became an element, in words; null when none did. */
            val found: String?,
        )

        /** Fills the form in with tags in the fields [marked] says and sends it, part after part. */
        private suspend fun go(
            first: List<FormField>,
            marked: (FormField) -> Boolean,
        ): Sent {
            var fields = first
            var button = submit
            var parts = 0
            val leadsOn = FormParts.leadsOn(session.readText(submit).orEmpty()) && trace.whyNotPassed(submit, first) == null
            while (true) {
                val values = valuesFor(fields, marked)
                // Nothing takes a tag: a record of it would be made for nothing.
                if (typed.isEmpty()) return Sent(EMPTY, null)
                FormValues.fill(trace, fields, values)
                delay(PREVIEW)
                madeOf()?.let { return Sent(EMPTY, "$it while it is typed") }
                if (button == submit) sent++
                val result = trace.sendForm(button, fields, values)
                madeOf()?.let { return Sent(result, "$it once the form is sent") }
                // What still stands beside the form is its own preview, not what the site made of the text.
                if (result.moved || result.left) look()
                // After a form of one part comes a page of its own, whose "Next" and "Review" belong to something else.
                if (!leadsOn || ++parts >= MOST_PARTS || !(result.moved || result.left)) return Sent(result, null)
                button = trace.onward() ?: return Sent(result, null)
                fields = trace.act("read the fields of the next part") { session.formFields(button) }.orEmpty()
                if (trace.whyNotPassed(button, fields) != null) return Sent(result, null)
            }
        }

        private suspend fun look() {
            val text = session.snapshot().visibleText
            typed.keys.filterTo(shown) { signOf(it) in text }
        }

        private fun valuesFor(
            fields: List<FormField>,
            marked: (FormField) -> Boolean,
        ): Map<String, String> {
            val identity = trace.runtime.identity
            sends++
            val usual =
                FormValues.of(fields, identity, trace.now(), PLAIN, signsUp) +
                    if (signsUp) FormValues.newAccount(fields, identity, "${tag.substringAfter('-')}$sends") else emptyMap()
            val texts =
                fields.filter(marked).filter { usual[it.selector] == PLAIN }.mapNotNull { field ->
                    val own = "$tag-${count + 1}"
                    val text = "<$own>$PLAIN ${signOf(own)}</$own>"
                    if (field.length in 1 until text.length) return@mapNotNull null
                    count++
                    typed[own] = "'${field.label.trim(' ', '*', ':').ifEmpty { field.example.ifEmpty { field.type } }}'"
                    field.selector to text
                }
            return usual + texts
        }

        /** The field whose tag is an element of the page now, in words; null when none is. */
        private suspend fun madeOf(): String? = typed.entries.firstOrNull { session.count(it.key) > 0 }?.let { "${it.value} $MADE" }

        private suspend fun told(what: String): ActionOutcome {
            trace.captureScreenshot()
            return failed(
                FailureReason.MARKUP_RUN,
                "the form on ${trace.addressOf(
                    page,
                )}: a tag typed into $what. The script of a stranger may run there for whoever opens it.${left()}",
            )
        }

        private fun notJudged(why: String) = couldNotJudge("the form on ${trace.addressOf(page)}", "$why.${left()}")

        /** What is left on the site, and by which word it is found. */
        private fun left() = if (sent == 0) "" else " It was sent $sent time(s); what it left there holds '$tag' or '$PLAIN'."
    }

    private companion object {
        const val MADE = "becomes a part of the page instead of staying a text"
        const val PLAIN = "Petek"
        const val LONG_TEXT = "textarea"
        const val MOST_PARTS = 5
        const val MARK_RADIX = 36
        val PREVIEW = 500.milliseconds
        val FREE = setOf("text", LONG_TEXT, "search")

        /** Such a field takes code on purpose. */
        val CODE =
            Regex(
                "html|markdown|(?<!\\p{L})(?:css|code|script|template|snippet|query|sql|json|kod|код|şablon|шаблон)(?!\\p{L})",
                RegexOption.IGNORE_CASE,
            )
        val EMPTY = FormResult(emptyList(), false, "", "", emptySet(), false, false, false)

        /** The words inside a tag that only this one has. */
        fun signOf(tag: String) = tag.removePrefix("petek-").replace('-', 'x')

        fun takesMarkup(field: FormField): Boolean =
            field.type in FREE && FormValues.kindOf(field) in FREE && !CODE.containsMatchIn("${field.label} ${field.example}")

        /** A tag no other step, tester or run types: the same page may show what those left. */
        fun tagOf(
            trace: RunTrace,
            step: StepContext,
        ): String {
            val own =
                listOf(trace.runtime.runId.value, trace.runtime.identity.agentId.value, step.scenarioStep, trace.now().wall.toString())
            return "petek-" + own.hashCode().toUInt().toString(MARK_RADIX)
        }
    }
}
