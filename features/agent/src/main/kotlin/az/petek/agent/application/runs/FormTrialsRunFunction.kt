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
import az.petek.evidence.domain.NOT_JUDGED
import java.math.BigDecimal
import java.time.ZoneOffset

/**
 * `form_trials`: a tester fills in the form of the button `submit` on `page` once with `valid` values and then once per
 * `trial_1`, `trial_2`, …, and code compares what the site did with what each trial says must happen (2026-12-29). The
 * trials are written before the run, by the explorer from the page's own rules or by the scenario's author; nothing is
 * judged by a model here.
 *
 * ```
 * valid: "[id=\"amount\"] = 100 | [id=\"to\"] = EUR"
 * trial_1: "refused | [id=\"amount\"] = 9 | rule: Minimum 10"
 * trial_2: "accepted | [id=\"amount\"] = 200 | shows: 202.5 | changes: Balance by -202.5 | rule: 1.25 % fee"
 * trial_3: "typed | [id=\"amount\"] = 300 | shows: 303.75"
 * ```
 *
 * A trial names only the fields that differ from `valid`. `refused` breaks its rule when the site takes the form just
 * like the valid one; `accepted` when the site turns it down while it still takes the valid one; `typed` is not sent.
 * `shows` and `hides` are texts or numbers the page must show or not show afterwards (a number in any way of writing it),
 * `changes` is how much the number after a label must move. `today`, `today+3` and `today-1` stand for a date.
 *
 * A form or number that breaks a `rule`, words found on the page, fails with `rule_broken`. What breaks only the
 * author's own idea of what is right, or a calculation, fails with `unexpected_result`, for a person to look at. Without a valid form that
 * was clearly accepted nothing is said about `refused` and `accepted`.
 */
internal class FormTrialsRunFunction(
    private val engine: RunEngine,
) : RunFunction {
    override val name: String = RunFunctions.FORM_TRIALS

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            val page = needed(args, "page")
            val submit = needed(args, "submit")
            val trials = args.filterKeys { TRIAL.matches(it) }.values.map(::trial)
            if (trials.isEmpty()) throw RunFailure(FailureReason.MISSING_PREREQUISITE, "$name needs a trial_1 argument")
            val fields =
                formOn(page, submit) ?: return@execute succeeded("$NOT_JUDGED the form: $submit was not shown on ${addressOf(page)}.")
            val signsUp = FormValues.signsUp(fields) && !signedIn()
            val form = Form(page, submit, valuesOf(args["valid"].orEmpty().split(BETWEEN)), signsUp)
            try {
                judge(form, trials)
            } finally {
                // The last form taken may have signed this browser in as somebody the run does not know.
                if (signsUp) runtime.session.forgetSignIn()
            }
        }

    private enum class Expected { REFUSED, ACCEPTED, TYPED }

    private class Change(
        val label: String,
        val by: BigDecimal,
    )

    private class Trial(
        val expected: Expected,
        val values: Map<String, String>,
        val shows: List<String>,
        val hides: List<String>,
        val changes: List<Change>,
        val rule: String?,
    )

    private class Form(
        val page: String,
        val submit: String,
        val valid: Map<String, String>,
        val signsUp: Boolean,
    ) {
        var sent = 0
    }

    /** What a trial left on the page: everything readable now, and what the site did when the form was sent. */
    private class Seen(
        val text: String,
        val flashed: Set<String>,
        val result: FormResult?,
        /** The numbers after each label, before and after. */
        val moves: List<Pair<Set<BigDecimal>?, Set<BigDecimal>?>>,
        val typed: String,
    )

    /** One thing that is not as a trial says; [ruled] when the page's own words say it must be. */
    private class Broken(
        val ruled: Boolean,
        val words: String,
    )

    private suspend fun RunTrace.judge(
        form: Form,
        trials: List<Trial>,
    ): ActionOutcome {
        val broken = mutableListOf<Broken>()
        var judged = 0
        val sends = trials.any { it.expected != Expected.TYPED }
        val filled = if (sends) attempt(form, emptyMap(), send = true)?.result else null
        val takes = filled != null && (filled.confirmed || filled.done)
        for (trial in trials) {
            // A filter sent as it stands changes nothing; what the page shows for other values can be compared all the same.
            val looked = trial.expected == Expected.ACCEPTED && filled?.refused == false && (trial.shows + trial.hides).isNotEmpty()
            if (trial.expected != Expected.TYPED && !takes && !looked) continue
            val seen = attempt(form, trial.values, trial.expected != Expected.TYPED, trial.changes) ?: continue
            judged++
            if (!takes && seen.result != null && (seen.result.refused || !runtime.session.isSelectorVisible(form.submit) || heldBack())) {
                judged--
                continue
            }
            val found = wrong(form, trial, seen, filled.takeIf { takes })
            if (found.isNotEmpty()) captureScreenshot()
            broken += found
        }
        val untried = trials.size - judged
        val rest =
            if (untried == 0) {
                ""
            } else {
                " $untried of ${trials.size} trials said nothing: a field was not found, or the valid form was not clearly accepted" +
                    filled?.let { " (${it.describe()})" }.orEmpty() + "."
            }
        val where = addressOf(form.page)
        if (broken.isEmpty()) {
            return succeeded(
                if (judged ==
                    0
                ) {
                    "$NOT_JUDGED the form on $where:$rest"
                } else {
                    "$where did as $judged trials of its form say.$rest"
                },
            )
        }
        val reason = if (broken.any { it.ruled }) FailureReason.RULE_BROKEN else FailureReason.UNEXPECTED_RESULT
        // What the page's own words settle comes first.
        val words = broken.sortedByDescending { it.ruled }.joinToString("; ") { it.words }
        return failed(reason, "${broken.size} problem(s) with the form on $where: $words.$rest")
    }

    /** The browser itself kept the form back, for a field it calls wrong. */
    private suspend fun RunTrace.heldBack(): Boolean = runtime.session.isSelectorVisible(WRONG_FIELD)

    private suspend fun RunTrace.wrong(
        form: Form,
        trial: Trial,
        seen: Seen,
        filled: FormResult?,
    ): List<Broken> {
        val rule = trial.rule?.let { " although the page says '$it'" }.orEmpty()
        val ruled = trial.rule != null
        val result = seen.result
        if (result != null && filled != null) {
            if (trial.expected == Expected.REFUSED) {
                return if (result.takenLike(
                        filled,
                    )
                ) {
                    listOf(Broken(ruled, "it took ${seen.typed}$rule (${result.describe()})"))
                } else {
                    emptyList()
                }
            }
            if (result.turnedDown) {
                // The first form may have taken the only place there was: then the valid one is turned down now, too.
                val again = attempt(form, emptyMap(), send = true)?.result
                if (again == null || again.turnedDown) return emptyList()
                return listOf(Broken(ruled, "it turned down ${seen.typed}$rule (${result.describe()})"))
            }
        }
        val because = trial.rule?.let { ", the page says '$it'" }.orEmpty()
        val all = seen.text + "\n" + seen.flashed.joinToString("\n")
        val missing =
            trial.shows.filterNot { shows(all, it) }.map { Broken(false, "after ${seen.typed} it does not show '$it'$because") }
        val left = trial.hides.filter { contains(seen.text, it) }.map { Broken(false, "after ${seen.typed} it still shows '$it'$because") }
        val moved =
            trial.changes.zip(seen.moves).filter { result == null || filled != null }.mapNotNull { (change, move) ->
                val (before, after) = move
                if (before == null || after == null || SiteNumbers.apart(before, after, change.by)) return@mapNotNull null
                val by = change.by.toPlainString()
                Broken(
                    false,
                    "after ${seen.typed} '${change.label}' went from ${before.first().toPlainString()} to " +
                        "${after.first().toPlainString()} instead of changing by $by$because",
                )
            }
        return missing + left + moved
    }

    /** The form once more with [instead] in place of some valid values, sent when [send]; null when it is not there. */
    private suspend fun RunTrace.attempt(
        form: Form,
        instead: Map<String, String>,
        send: Boolean,
        changes: List<Change> = emptyList(),
    ): Seen? {
        if (form.signsUp) act("forget the sign-in") { runtime.session.forgetSignIn() }
        val fields = formOn(form.page, form.submit) ?: return null
        val mark = now().wall.toEpochMilli().toString(MARK_RADIX) + form.sent++
        val account = if (form.signsUp) FormValues.newAccount(fields, runtime.identity, mark) else emptyMap()
        // Only what the trials name is typed: what else stands in the form is the page's own.
        val required = FormValues.of(fields.filter { it.required && it.value.isEmpty() }, runtime.identity, now(), "Pətək", form.signsUp)
        val given = inForm(fields, form.valid)
        val changed = inForm(fields, instead)
        // Without the field a trial is about, the form sent would be the valid one, or another box of the same name.
        if (changed.size < instead.size) return null
        val values = required + given + account.filterKeys { it in required || it in given } + changed
        val before = changes.map { numberAfter(it.label) }
        val typed = named(fields, changed.ifEmpty { given })
        if (send) {
            val result = sendForm(form.submit, fields, values)
            val moves = changes.indices.map { before[it] to numberAfter(changes[it].label) }
            return Seen(readable(values), emptySet(), result, settledMoves(form, changes, moves), typed)
        }
        val old = visibleLines(runtime.session)
        val since = now()
        FormValues.fill(this, fields, values)
        fields.lastOrNull { it.selector in values && it.type !in CHOSEN }?.let { press(it.selector, "Tab") }
        val (_, shown) = settle(runtime.session, since, old)
        return Seen(readable(values), shown, null, changes.indices.map { before[it] to numberAfter(changes[it].label) }, typed)
    }

    /** A page that shows its number only when opened again is opened again, once, when a number did not move as it should. */
    private suspend fun RunTrace.settledMoves(
        form: Form,
        changes: List<Change>,
        moves: List<Pair<Set<BigDecimal>?, Set<BigDecimal>?>>,
    ): List<Pair<Set<BigDecimal>?, Set<BigDecimal>?>> {
        fun right(at: Int): Boolean {
            val (before, after) = moves[at]
            return before == null || (after != null && SiteNumbers.apart(before, after, changes[at].by))
        }
        if (changes.indices.all(::right)) return moves
        open(form.page)
        waitFor(form.submit, FORM_WAIT)
        return changes.indices.map { at ->
            val later = numberAfter(changes[at].label)
            val before = moves[at].first
            if (!right(at) && before != null && later != null &&
                SiteNumbers.apart(before, later, changes[at].by)
            ) {
                before to later
            } else {
                moves[at]
            }
        }
    }

    /** The page's texts and what stands in its fields, but for what was typed. */
    private suspend fun RunTrace.readable(values: Map<String, String>): String {
        val snapshot = runtime.session.snapshot()
        val fields = snapshot.elements.mapNotNull { it.value }.filter { it.isNotBlank() && it !in values.values }
        return (listOf(snapshot.visibleText, snapshot.dialogText) + fields).joinToString("\n")
    }

    /** The first number after [label] on its line, else on the next one. */
    private suspend fun RunTrace.numberAfter(label: String): Set<BigDecimal>? {
        val lines =
            runtime.session
                .snapshot()
                .visibleText
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        val at = lines.indexOfFirst { it.contains(label, ignoreCase = true) }
        if (at < 0) return null
        val behind = lines[at].substring(lines[at].indexOf(label, ignoreCase = true) + label.length)
        return SiteNumbers.of(behind).firstOrNull() ?: lines.getOrNull(at + 1)?.let { SiteNumbers.of(it).firstOrNull() }
    }

    /** [values] by the selectors the page's own form is read with; a field that is not in the form, or not told from others, is left out. */
    private fun RunTrace.inForm(
        fields: List<FormField>,
        values: Map<String, String>,
    ): Map<String, String> =
        values
            .mapNotNull { (selector, value) ->
                val field =
                    fields.firstOrNull { it.selector == selector } ?: fields.filter { same(it, selector) }.let { called ->
                        called.singleOrNull() ?: called.singleOrNull { it.label == NAME.find(selector)?.groupValues?.get(1) }
                    } ?: return@mapNotNull null
                field.selector to dated(value)
            }.toMap()

    private fun same(
        field: FormField,
        selector: String,
    ): Boolean {
        if (field.selector == selector) return true
        val id = ID.find(selector)?.groupValues?.get(1)
        if (id != null) return field.selector == "#$id"
        // A field without a name, an id or a label is only known by its kind.
        KIND.find(selector)?.let { return field.type == it.groupValues[1] }
        val name = NAME.find(selector)?.groupValues?.get(1) ?: return false
        return field.label == name || field.names == name || field.names.startsWith("$name ")
    }

    private fun RunTrace.dated(value: String): String {
        val days = TODAY.matchEntire(value.trim())?.groupValues?.get(1) ?: return value
        return now()
            .wall
            .atOffset(ZoneOffset.UTC)
            .toLocalDate()
            .plusDays(days.toLongOrNull() ?: 0)
            .toString()
    }

    private fun named(
        fields: List<FormField>,
        values: Map<String, String>,
    ): String =
        values.entries
            .joinToString(", ") { (selector, value) ->
                val field = fields.first { it.selector == selector }
                val shown = if (field.type == "password") "***" else value.take(MAX_VALUE)
                "'$shown' in '${field.label.ifEmpty { field.type }}'"
            }.ifEmpty { "the valid form" }

    /** A site that says it is done has taken the form even when it says so in other words than to the valid one. */
    private fun FormResult.takenLike(filled: FormResult): Boolean = sameAs(filled) || (done && !refused && filled.done)

    private fun shows(
        text: String,
        wanted: String,
    ): Boolean {
        if (contains(text, wanted)) return true
        val number = SiteNumbers.of(wanted).singleOrNull() ?: return false
        return SiteNumbers.shows(text, number)
    }

    private fun contains(
        text: String,
        wanted: String,
    ): Boolean = SPACES.replace(text, " ").contains(SPACES.replace(wanted, " ").trim(), ignoreCase = true)

    private fun needed(
        args: Map<String, String>,
        key: String,
    ): String = args[key]?.trim()?.ifEmpty { null } ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "$name needs a $key argument")

    private fun trial(text: String): Trial {
        val parts = text.split(BETWEEN).map { it.trim() }
        val expected =
            Expected.entries.firstOrNull { it.name.equals(parts.first(), ignoreCase = true) }
                ?: throw RunFailure(
                    FailureReason.MISSING_PREREQUISITE,
                    "a trial starts with refused, accepted or typed, not '${parts.first()}'",
                )

        fun told(word: String) =
            parts.filter { it.startsWith("$word: ") }.map { it.removePrefix("$word: ").trim() }.filter { it.isNotEmpty() }
        return Trial(
            expected,
            valuesOf(parts.drop(1).filterNot { part -> WORDS.any { part.startsWith("$it: ") } }),
            told("shows"),
            told("hides"),
            told("changes").mapNotNull { change ->
                change
                    .substringAfterLast(BY, "")
                    .trim()
                    .toBigDecimalOrNull()
                    ?.let { Change(change.substringBeforeLast(BY).trim(), it) }
            },
            told("rule").firstOrNull(),
        )
    }

    private fun valuesOf(parts: List<String>): Map<String, String> =
        parts.filter { IS in it }.associate { it.substringBefore(IS).trim() to it.substringAfter(IS).trim() }

    private companion object {
        val TRIAL = Regex("trial_\\d+")
        const val BETWEEN = " | "
        const val IS = " ="
        const val BY = " by "
        val WORDS = listOf("shows", "hides", "changes", "rule")
        val ID = Regex("^\\[id=\"(.*)\"]$")
        val KIND = Regex("^[a-z]+\\[type=\"([^\"]*)\"]$")
        val NAME = Regex("\\[name=\"([^\"]*)\"]$")
        val TODAY = Regex("today([+-]\\d{1,4})?")
        val SPACES = Regex("\\s+")
        val CHOSEN = setOf("select", "checkbox", "radio", "range")
        const val MARK_RADIX = 36
        const val WRONG_FIELD = "input:invalid, select:invalid, textarea:invalid"
        const val MAX_VALUE = 60
    }
}
