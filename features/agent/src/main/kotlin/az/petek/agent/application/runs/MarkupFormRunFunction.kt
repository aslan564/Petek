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
import az.petek.browser.domain.FormField
import az.petek.browser.domain.FormParts
import az.petek.core.model.PathSegments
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
 * passed as long as they only lead on too ([FormParts]), and on `page` and `list` (optional) opened anew.
 * A field that asks for code gets no tag,
 * what the page filled in stays, and a form that holds a text, an e-mail or a phone belongs to a thing that is there and is
 * not sent, unless it is a message whose name and e-mail are the tester's own. A site that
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

        /** Where the form stands: `page` may name a button, or the first thing of a list. */
        private var opened = ""

        /** Whether that is the address of one thing of many. */
        private var ofOne = false

        suspend fun run(): ActionOutcome {
            val first = trace.formOn(page, submit) ?: return notJudged("the form was not shown")
            val address = trace.currentUrl()
            opened = ShownList.pathOf(address)
            ofOne = NUMBERED.containsMatchIn(address) || OF_ONE.containsMatchIn(opened) || "{id}" in PathSegments.generalize(opened, "{id}")
            if (first.none(::takesMarkup)) return notJudged("it has no field for free text")
            // The form of a thing that is there: what is sent changes it.
            workIn(first)?.let { return notJudged("'${it.label}' holds a text already") }
            if (KEPT.containsMatchIn(
                    HUMP.replace(address.substringAfter("://").substringAfter('/', ""), "-"),
                )
            ) {
                return notJudged("it changes what is there already")
            }
            signsUp = accounts.opens(trace, page, first)
            return try {
                accounts.around(trace, signsUp) { judge(if (signsUp) signedOut() else first) }
            } catch (e: BrowserActionException) {
                if (sent == 0) throw e
                throw BrowserActionException(e.message.orEmpty() + left(), e)
            } catch (e: RunFailure) {
                if (sent == 0) throw e
                throw RunFailure(e.reason, e.message + left(), e.status, e.siteSaid)
            }
        }

        /** The form as a browser nobody is signed in to is shown it. */
        private suspend fun signedOut(): List<FormField> {
            session.forgetSignIn()
            return trace.formOn(page, submit).orEmpty()
        }

        /** The form once more; null when it is gone or belongs to another thing now. */
        private suspend fun formAgain(): List<FormField>? =
            if (signsUp) signedOut().ifEmpty { null } else trace.formOn(page, submit)?.takeIf { workIn(it) == null }

        private suspend fun judge(first: List<FormField>): ActionOutcome {
            if (first.none(::takesMarkup)) return notJudged("the form was not shown to a browser that is signed out")
            val tried = go(first, ::takesMarkup)
            if (typed.isEmpty()) return notJudged("no empty field of it takes a text that long")
            tried.found?.let { return told(it) }
            var taken = tried.result
            if (taken.ruled && first.any { it.type == LONG_TEXT && takesMarkup(it) } &&
                first.any { it.type != LONG_TEXT && takesMarkup(it) }
            ) {
                val again = formAgain() ?: return notJudged("the form was not shown again as it was")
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
                val again = formAgain() ?: return notJudged("the form was not shown again as it was")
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
                if (parts == 0) sent++
                val result = trace.sendForm(button, fields, values)
                madeOf()?.let { return Sent(result, "$it once the form is sent") }
                // What still stands beside the form is its own preview, not what the site made of the text.
                if (result.moved || result.left) look()
                // After a form of one part comes a page of its own, whose "Next" and "Review" belong to something else.
                if (!leadsOn || ++parts >= MOST_PARTS || !(result.moved || result.left)) return Sent(result, null)
                button = trace.onward() ?: return Sent(result, null)
                fields = trace.act("read the fields of the next part") { session.formFields(button) }.orEmpty()
                if (trace.whyNotPassed(button, fields) != null || workIn(fields) != null) return Sent(result, null)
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
            // What the page put in stays: a name it knows, a day it guessed. A new account needs values of its own.
            val kept = if (signsUp) emptySet() else fields.filter { isFilled(it) && !isOwn(it) }.map { it.selector }.toSet()
            val texts =
                fields.filter(marked).filter { usual[it.selector] == PLAIN && it.selector !in kept }.mapNotNull { field ->
                    val own = "$tag-${count + 1}"
                    val text = "<$own>$PLAIN ${signOf(own)}</$own>"
                    if (field.length in 1 until text.length) return@mapNotNull null
                    count++
                    typed[own] = "'${field.label.trim(' ', '*', ':').ifEmpty { field.example.ifEmpty { field.type } }}'"
                    field.selector to text
                }
            return usual - kept + texts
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

        /** Typed by this check a moment ago, and kept by the page for whoever comes back. */
        private fun isOwn(field: FormField) = sent > 0 && (field.value == PLAIN || tag in field.value)

        /**
         * Whether the page filled [field] in with what it knows of the tester, in a form that writes to somebody ([MESSAGE]) and not
         * in the tester's own profile, or this check typed it a moment ago.
         */
        private fun isTheirs(
            field: FormField,
            form: List<FormField>,
        ): Boolean {
            if (sent == 0 && (form.any { it.type == "password" } || !MESSAGE.matches(opened))) return false
            val identity = trace.runtime.identity
            val end = digits(identity.phone).takeLast(PHONE_DIGITS)
            if (field.type == "tel") return digits(field.value).endsWith(end)
            return field.value.trim() in
                identity.displayName.split(' ') + listOf(identity.displayName, identity.email, identity.email.substringBefore('@'))
        }

        /** The field of [form] with something in it that this check did not put there: the thing is there, and sending changes it. */
        private fun workIn(form: List<FormField>): FormField? =
            form.firstOrNull {
                val filled = isFilled(it) && !isOwn(it) && !isTheirs(it, form)
                // Beside one thing only an empty text is surely a remark: a box or a choice says how the thing is.
                if (ofOne) filled || it.type !in WRITTEN else filled && (it.type in WRITTEN || it.type == "number") && !isStart(it)
            }

        /** A value a new form begins with, an amount of 100 or one guest, and none that tells of a thing, as a tax number does. */
        private fun isStart(field: FormField): Boolean =
            if (FormValues.money(listOf(field)) !=
                null
            ) {
                ROUND.matches(field.value.trim())
            } else {
                field.type == "number" && field.value.length == 1
            }

        private fun isFilled(field: FormField): Boolean =
            when (field.type) {
                "checkbox", "radio" -> false

                "select" -> field.value in field.options

                // A mask or the code of a country waits for the rest.
                "tel" -> '_' !in field.value && digits(field.value).length >= PHONE_DIGITS

                else -> field.value.isNotBlank() && !NOTHING_YET.matches(field.value.trim())
            }

        /** What is left on the site, and by which word it is found. */
        private fun left(): String {
            if (sent == 0) return ""
            return " Its button was pressed $sent time(s); what that left on the site holds '$tag' or '$PLAIN'."
        }
    }

    private companion object {
        const val MADE = "becomes a part of the page instead of staying a text"
        const val PLAIN = "Petek"
        const val LONG_TEXT = "textarea"
        const val MOST_PARTS = 5
        const val MARK_RADIX = 36
        val PREVIEW = 500.milliseconds
        val WRITTEN = setOf("text", LONG_TEXT, "search", "email", "tel", "url")
        const val PHONE_DIGITS = 7
        val ROUND = Regex("[1-9]0{0,5}(?:[.,]0+)?")
        val NOTHING_YET = Regex("0+|0*[.,]0+|https?://(?:www\\.)?")

        /** The address of a form that writes to somebody and changes nothing that is there: `/contact`, `/en/contact-us`. */
        val MESSAGE =
            Regex(
                "/(?:(?!my|me)[a-z]{2}/|pages?/)?(?:contact|contact[-_]?us|feedback|support|help|enquiry|inquiry|message|" +
                    "elaqe|bize-yazin|" +
                    "iletisim|destek|kontakty?|kontakte|obratnaya-svyaz)(?:\\.\\w+)?/?",
                RegexOption.IGNORE_CASE,
            )

        /** The address of a form that says how something that is there shall be. */
        val KEPT = Regex("(?<![a-z])(?:edit|update|settings?|preferences?|profile)(?![a-z])", RegexOption.IGNORE_CASE)

        val HUMP = Regex("(?<=[a-z])(?=[A-Z])")

        val OF_ONE = Regex("/\\d+(?:[/.]|$)")

        /** A query that names one thing of many: `?id=…`, `?room=101`. */
        val NUMBERED = Regex("[?&](?:\\w*id=|[^=&]+=(?:\\d+|[0-9a-f]{8}-[0-9a-f-]{27})(?:&|#|$))", RegexOption.IGNORE_CASE)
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

        fun takesMarkup(field: FormField): Boolean = field.type in FREE && FormValues.kindOf(field) in FREE && !isCode(field)

        fun digits(text: String) = text.filter(Char::isDigit)

        fun isCode(field: FormField) = CODE.containsMatchIn("${field.label} ${field.example}")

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
