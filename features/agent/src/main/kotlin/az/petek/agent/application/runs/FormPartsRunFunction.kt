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
import az.petek.evidence.domain.NOT_JUDGED
import az.petek.evidence.domain.StepStatus

/**
 * `form_parts`: a tester goes through a form in several parts ("Personal", "Account", "Review") from the button `submit` on
 * `page` to its last part and compares what the site keeps with what was typed. The last part is looked at, never sent, and
 * neither is one that pays, orders, ends or sends something ([FormParts.refusal]).
 *
 * - Going back, by the form's own button or by the browser's where each part has an address, keeps what was typed.
 * - Two quick presses on the button that leads on do not skip a part.
 * - A last part that shows what was typed shows it under the right names, and shows no password.
 */
internal class FormPartsRunFunction(
    private val engine: RunEngine,
) : RunFunction {
    override val name: String = RunFunctions.FORM_PARTS

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            fun needed(key: String): String =
                args[key]?.trim()?.ifEmpty { null } ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "$name needs a $key argument")
            Parts(this, needed("page"), needed("submit")).run()
        }

    private class Parts(
        private val trace: RunTrace,
        private val page: String,
        private val submit: String,
    ) {
        private val session = trace.runtime.session
        private val found = LinkedHashMap<String, String>()

        /** What was really compared: a form that offers nothing to compare was not judged. */
        private val compared = LinkedHashSet<String>()

        /** What was typed under each name, for the last part. */
        private val typed = LinkedHashMap<String, String>()
        private var words = PLAIN_WORDS

        /** Why the part that is open now was not sent on. */
        private var stopped: String? = null

        private suspend fun refusal(
            button: String,
            fields: List<FormField>,
        ): String? {
            val name = session.readText(button).orEmpty()
            return FormParts.refusal(ShownList.pathOf(trace.currentUrl()), name, fields.map { "${it.label} ${it.names}" })
        }

        /** Set when the walk ended as something lay over a part. */
        private var covered: String? = null

        /** How many parts were sent. */
        private var sent = 0

        suspend fun run(): ActionOutcome =
            try {
                walked()
            } catch (e: ControlCoveredException) {
                // What was seen until then stands.
                if (sent == 0) throw e
                covered = "something lay over what is to be pressed"
                stopped = covered
                outcome(sent)
            }

        private suspend fun walked(): ActionOutcome {
            trace.open(page)
            if (!trace.waitFor(submit, FORM_WAIT)) return notJudged("its first part was not shown")
            var button: String? = submit
            while (button != null && sent < MOST_PARTS) {
                val fields = fieldsOf(button)
                val why = refusal(button, fields)
                if (why != null) {
                    if (sent == 0) return notJudged(why)
                    button = null
                    stopped = why
                    break
                }
                val values = valuesFor(fields)
                val address = trace.currentUrl()
                if (!send(button, fields, values)) break
                sent++
                keptOnTheWayBack(fields, values, address)
                button = onward()
            }
            if (sent == 0) return notJudged("the first part did not lead on with ordinary values")
            if (button == null && stopped == null) lastPart()
            try {
                skipped()
            } catch (e: ControlCoveredException) {
                trace.note("press twice on the first part", StepStatus.SKIPPED, e.message)
            }
            return outcome(sent)
        }

        private suspend fun fieldsOf(button: String): List<FormField> =
            trace.act("read the fields of the form") { session.formFields(button) }.orEmpty()

        /** Ordinary values, each text another one, so that they are told apart later. */
        private fun valuesFor(fields: List<FormField>): Map<String, String> {
            val usual = FormValues.of(fields, trace.runtime.identity, trace.now(), PLAIN_WORDS.first(), signsUp = true)
            return fields
                .mapNotNull { field ->
                    val value = usual[field.selector] ?: return@mapNotNull null
                    if (value != PLAIN_WORDS.first()) return@mapNotNull field.selector to value
                    val word = words.first()
                    words = words.drop(1) + word
                    field.selector to word
                }.toMap()
        }

        private suspend fun send(
            button: String,
            fields: List<FormField>,
            values: Map<String, String>,
        ): Boolean {
            val result = trace.sendForm(button, fields, values)
            if (!result.moved && !result.left) return false
            fields.filter { it.type !in UNREAD }.forEach { field ->
                // A date, a phone number or a choice may be shown in other words than it was typed.
                val plain = field.type in PLAIN_TYPES && FormValues.kindOf(field) == field.type
                values[field.selector]?.takeIf { plain }?.let { typed[field.label.trim(' ', '*', ':')] = it }
            }
            return true
        }

        /** Back to the part with [fields], first by the form's own button, then by the browser's, and on again each time. */
        private suspend fun keptOnTheWayBack(
            fields: List<FormField>,
            values: Map<String, String>,
            address: String,
        ) {
            val apart = trace.currentUrl() != address
            val back = pressable(FormParts::leadsBack)
            if (back != null) {
                notingCovered { trace.click(back) }
                if (!compared(fields, values, "the form's own way back") || !onAgain(fields, values)) return
            }
            if (!apart) return
            try {
                trace.back()
            } catch (_: RunFailure) {
                return
            }
            if (compared(fields, values, "the browser's way back")) onAgain(fields, values)
        }

        /** Whether the part with [fields] is shown again; what it lost is told. */
        private suspend fun compared(
            fields: List<FormField>,
            values: Map<String, String>,
            way: String,
        ): Boolean {
            settle(session, trace.now(), visibleLines(session))
            val now = fieldsOf(onward() ?: return false).associateBy { it.selector }
            val read = fields.filter { it.type !in UNREAD && it.selector in values }
            if (read.isEmpty() || read.none { it.selector in now }) return false
            compared += way
            val lost =
                read.filter { field ->
                    now[field.selector]?.let { it.value != values[field.selector] && it.value.isBlank() } == true
                }
            if (lost.isNotEmpty()) {
                trace.captureScreenshot()
                tell("back", "$way loses what was typed in ${lost.joinToString { "'${it.label.ifEmpty { it.type }}'" }}")
            }
            return true
        }

        private suspend fun onAgain(
            fields: List<FormField>,
            values: Map<String, String>,
        ): Boolean {
            val result = trace.sendForm(onward() ?: return false, fields, values)
            return result.moved || result.left
        }

        /** The last part shows a value under the name it was typed for, and no password. */
        private suspend fun lastPart() {
            val lines =
                session
                    .snapshot()
                    .visibleText
                    .lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
            val text = lines.joinToString("\n")
            val secret =
                trace.runtime.identity.password
                    .reveal()
            // Asked of the browser itself: what a page shows is read with every typed secret taken out.
            if (isShown(secret)) tell("secret", "the last part shows the password that was typed")
            val told = typed.entries.filter { it.key.isNotEmpty() && it.value.length >= MIN_TOLD }
            val (shown, missing) = told.partition { text.contains(it.value, ignoreCase = true) }
            if (shown.size < 2) return
            compared += "the last part"
            for ((name, value) in missing) {
                val at = lines.indexOfFirst { it.startsWith(name, ignoreCase = true) }
                if (at < 0) continue
                val stands = lines[at].drop(name.length).trim(' ', ':').ifEmpty { lines.getOrNull(at + 1).orEmpty() }
                tell("shown $name", "the last part shows '${stands.take(MAX_SHOWN)}' for '$name' where '$value' was typed")
            }
        }

        /** A failure would name the text that was asked for, so none gets out. */
        private suspend fun isShown(secret: String): Boolean =
            try {
                session.isTextVisible(secret)
            } catch (_: BrowserActionException) {
                false
            }

        /** Two presses at once on the first part lead to the second, as one does. */
        private suspend fun skipped() {
            // The fields of the part a press leads to; null when the first part stays or nothing can be told.
            suspend fun arrived(press: suspend (String) -> Unit): Set<String>? {
                trace.open(page)
                if (!trace.waitFor(submit, FORM_WAIT)) return null
                val fields = fieldsOf(submit)
                val values = valuesFor(fields)
                notingCovered { FormValues.fill(trace, fields, values) }
                val before = visibleLines(session)
                val since = trace.now()
                press(trace.selector(submit))
                settle(session, since, before)
                if (fields.any { session.isSelectorVisible(it.selector) }) return null
                val there = onward()?.let { fieldsOf(it).map { field -> field.selector }.toSet() }.orEmpty()
                return there - fields.map { it.selector }.toSet()
            }
            val once = arrived { button -> notingCovered { trace.paced("press $button") { session.clickSelector(button) } } } ?: return
            if (once.isEmpty()) return
            val twice =
                arrived { button -> notingCovered { trace.paced("double-click $button") { session.doubleClickSelector(button) } } }
                    ?: return
            compared += QUICK
            if (once.none { it in twice || session.isSelectorVisible(it) }) {
                trace.captureScreenshot()
                tell("skipped", "two quick presses on ${trace.describe(submit)} skip the part after it")
            }
        }

        private suspend fun onward(): String? = pressable { FormParts.leadsOn(it, within = true) }

        private suspend fun pressable(named: (String) -> Boolean): String? =
            session
                .snapshot()
                .elements
                .lastOrNull { it.role == "button" && named(it.name) }
                ?.let { "[data-petek-ref=\"${it.ref}\"]" }

        private fun tell(
            about: String,
            words: String,
        ) {
            found.putIfAbsent(about, words)
        }

        private fun outcome(parts: Int): ActionOutcome {
            val where = trace.addressOf(page)
            if (found.isEmpty()) {
                if (compared.isEmpty()) return notJudged(covered ?: "none of them can be opened again or shows what was typed")
                val end = stopped?.let { " The part after them was not sent: $it." }.orEmpty()
                val kept = if (compared.any { it != QUICK }) "kept what was typed" else "went on part by part"
                return succeeded(
                    "The form on $where $kept through ${parts + 1} parts (compared: ${compared.joinToString()}).$end",
                )
            }
            val told = found.values.joinToString("; ")
            return failed(FailureReason.PARTS_WRONG, "${found.size} problem(s) with the parts of the form on $where: $told.")
        }

        private fun notJudged(why: String) = succeeded("$NOT_JUDGED the parts of the form on ${trace.addressOf(page)}: $why.")
    }

    private companion object {
        const val MOST_PARTS = 6
        const val QUICK = "two quick presses"
        const val MIN_TOLD = 4
        const val MAX_SHOWN = 60

        /** Words any site takes for a name, a town or a user, long enough for the usual least length. */
        val PLAIN_WORDS = listOf("Kamran", "Leyla", "Nigar", "Anvar", "Sevda", "Tural", "Aysel", "Rashad")

        /** Nothing readable stands in these, or the page may keep it on purpose. */
        val UNREAD = setOf("password", "checkbox", "radio", "file", "range")
        val PLAIN_TYPES = setOf("text", "email", "textarea")
    }
}
