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
import az.petek.agent.application.runs.FormTrial.Expected
import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.ContactPolicy
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.StepContext
import az.petek.browser.domain.ClosedPageException
import az.petek.browser.domain.FormField
import az.petek.evidence.domain.StepStatus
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
 * was clearly accepted nothing is said about `refused` and `accepted`. A site may take a form without a request or a word
 * that it is done; then what the valid form left on the page ([FormTrace]) is what a bad one must not leave, and only when
 * the page tells some other form apart from it. A text that stood on the page before proves nothing.
 *
 * A trial that would type an address or a phone number of somebody outside the test team is left out ([ContactPolicy]).
 */
internal class FormTrialsRunFunction(
    private val engine: RunEngine,
    private val accounts: AccountForms,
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
            val trials = args.filterKeys { TRIAL.matches(it) }.values.map(FormTrial::read)
            if (trials.isEmpty()) throw RunFailure(FailureReason.MISSING_PREREQUISITE, "$name needs a trial_1 argument")
            val fields =
                formOn(page, submit) ?: return@execute couldNotJudge("the form", "$submit was not shown on ${addressOf(page)}.")
            // Whoever is signed in stays so: a form that adds an account is then the site's own.
            val signsUp = accounts.opens(this, page, fields)
            val form = Form(page, submit, FormTrial.values(args["valid"].orEmpty()), signsUp)
            accounts.around(this, signsUp) { judge(form, trials) }
        }

    private class Form(
        val page: String,
        val submit: String,
        val valid: Map<String, String>,
        val signsUp: Boolean,
    ) {
        var sent = 0

        /** The page answered some form in another way than the valid one, so what it says to that one means something. */
        var tellsApart = false
        var emptyAsked = false

        /** How often the form could not be filled in or sent, as something lay over it. */
        var blocked = 0
    }

    /** What a trial left on the page: everything readable now, and what the site did when the form was sent. */
    private class Seen(
        val text: String,
        val shown: ShownBefore,
        val result: FormResult?,
        val trace: FormTrace?,
        /** The browser itself kept the form back, for a field it calls wrong. */
        val heldBack: Boolean,
        /** The numbers after each label, before and after. */
        val moves: List<Pair<Set<BigDecimal>?, Set<BigDecimal>?>>,
        val typed: String,
    )

    /** One thing that is not as a trial says; [ruled] when the page's own words say it must be. */
    private class Broken(
        val ruled: Boolean,
        val words: String,
    )

    /** How the site takes the valid form: [surely] by what it answered, else by the [trace] it left. */
    private class Taken(
        val result: FormResult,
        val trace: FormTrace?,
        val surely: Boolean,
        val noise: Set<String>,
    )

    /** What a trial came to; one that is not [told] said nothing. */
    private class Verdict(
        val broken: List<Broken>,
        val told: Boolean,
    )

    /** A number that a trial expects, that always stood on the page, and what the page showed then. */
    private class Unseen(
        val trial: FormTrial,
        val wanted: String,
        val seen: Seen,
    )

    private suspend fun RunTrace.judge(
        form: Form,
        trials: List<FormTrial>,
    ): ActionOutcome {
        val broken = mutableListOf<Broken>()
        val told = mutableSetOf<FormTrial>()
        val (tried, strangers) = trials.partition { stranger(it.values) == null }
        val sends = tried.any { it.expected != Expected.TYPED }
        val first = if (sends) uncovered(form) { attempt(form, emptyMap(), send = true) } else null
        val taken = first?.let { taken(form, it) }
        val filled = first?.result
        val places = mutableSetOf<String>()
        val unseen = mutableListOf<Unseen>()
        for (trial in tried) {
            // A filter sent as it stands changes nothing; what the page shows for other values can be compared all the same.
            val looked = trial.expected == Expected.ACCEPTED && filled?.refused == false && (trial.shows + trial.hides).isNotEmpty()
            if (trial.expected != Expected.TYPED && taken == null && !looked) continue
            val (seen, verdict) =
                try {
                    val seen =
                        uncovered(form) { attempt(form, trial.values, trial.expected != Expected.TYPED, trial.changes) } ?: continue
                    if (taken == null && seen.result != null &&
                        (seen.result.refused || !runtime.session.isSelectorVisible(form.submit) || seen.heldBack)
                    ) {
                        continue
                    }
                    seen to wrong(form, trial, seen, taken)
                } catch (_: ClosedPageException) {
                    // What the trials before it found is told all the same; this one is counted as not judged.
                    continue
                }
            if (verdict.broken.isEmpty()) {
                places += trial.shows.filter { seen.shown.find(it) == ShownBefore.Found.NEW }.mapNotNull(seen.shown::placeOf)
                // The site may have turned it down, so what it shows is not this trial's result.
                if (trial.expected != Expected.REFUSED && seen.result?.turnedDown != true) {
                    trial.shows.filter { seen.shown.find(it) == ShownBefore.Found.OLD }.mapTo(unseen) { Unseen(trial, it, seen) }
                }
            }
            if (verdict.told) told += trial
            if (verdict.broken.isNotEmpty()) captureScreenshot()
            broken += verdict.broken
        }
        for (one in unseen) {
            broken += otherNumber(one, places) ?: continue
            told += one.trial
        }
        val judged = told.size
        val rest = leftOut(strangers) + untold(tried.size - judged, trials.size, filled) + covered(form)
        val where = addressOf(form.page)
        if (broken.isEmpty()) {
            if (judged == 0) return couldNotJudge("the form on $where", rest.trim())
            return succeeded("$where did as $judged trials of its form say.$rest")
        }
        val reason = if (broken.any { it.ruled }) FailureReason.RULE_BROKEN else FailureReason.UNEXPECTED_RESULT
        // What the page's own words settle comes first.
        val words = broken.sortedByDescending { it.ruled }.joinToString("; ") { it.words }
        return failed(reason, "${broken.size} problem(s) with the form on $where: $words.$rest")
    }

    /** What [attempt] saw, null when something lay over the form: the other trials say what they say all the same. */
    private suspend fun RunTrace.uncovered(
        form: Form,
        attempt: suspend () -> Seen?,
    ): Seen? =
        try {
            attempt()
        } catch (e: ControlCoveredException) {
            note("try the form", StepStatus.SKIPPED, e.message)
            form.blocked++
            null
        }

    private fun covered(form: Form): String =
        if (form.blocked == 0) "" else " Something lay over what is to be pressed ${form.blocked} time(s)."

    private fun untold(
        untried: Int,
        all: Int,
        filled: FormResult?,
    ): String =
        if (untried == 0) {
            ""
        } else {
            " $untried of $all trials said nothing: a field was not found, what must be shown stood there before, or the valid form " +
                "was not clearly accepted" + filled?.let { " (${it.describe()})" }.orEmpty() + "."
        }

    private fun RunTrace.leftOut(strangers: List<FormTrial>): String =
        if (strangers.isEmpty()) {
            ""
        } else {
            " ${strangers.size} trials were left out, as they write to somebody outside the test team: " +
                strangers.joinToString { "'${stranger(it.values)}'" } + "."
        }

    /** The first of [values] that is an address or a phone number of somebody who is not of the test team. */
    private fun RunTrace.stranger(values: Map<String, String>): String? =
        values.values.firstOrNull { contacts().refusal(NOBODYS.replace(it, " ")) != null }

    private fun RunTrace.contacts() = ContactPolicy(runtime.identity, runtime.roster, runtime.testMail)

    /** How the site took the valid form, null when it is not clear that it did. */
    private suspend fun RunTrace.taken(
        form: Form,
        valid: Seen,
    ): Taken? {
        val result = valid.result ?: return null
        if (result.confirmed || result.done) return Taken(result, null, surely = true, emptySet())
        val trace = valid.trace?.takeIf { it.clear && !valid.heldBack } ?: return null
        val noise = if (result.moved) emptySet() else noise(form)
        return trace.without(noise).takeIf { it.clear }?.let { Taken(result, it, surely = false, noise) }
    }

    /** What the page changes by itself, while nobody sends anything and from one time it is opened to the next. */
    private suspend fun RunTrace.noise(form: Form): Set<String> {
        suspend fun words() = linesOf(runtime.session.snapshot()).mapNotNull { wordsOf(it) }.toSet()
        if (formOn(form.page, form.submit) == null) return emptySet()
        val once = words()
        val (_, moving) = settle(runtime.session, now(), visibleLines(runtime.session))
        val later = words()
        if (formOn(form.page, form.submit) == null) return emptySet()
        val again = words()
        return moving.mapNotNull { wordsOf(it) }.toSet() + ((once + later + again) - once.intersect(later).intersect(again))
    }

    /** What a bad form came to beside the valid one. */
    private enum class Like { TAKEN, REFUSED, UNCLEAR }

    private suspend fun RunTrace.compare(
        form: Form,
        seen: Seen,
        taken: Taken,
    ): Like {
        val trace = taken.trace
        if (taken.surely || trace == null) return if (seen.result?.takenLike(taken.result) == true) Like.TAKEN else Like.REFUSED
        val like = leftBy(form, seen, trace, taken.noise)
        // The next step is an answer of its own; a text may be the same to everybody, so an empty form is asked, too.
        val clear = like != Like.TAKEN || trace.nextStep || form.tellsApart || emptyIsToldApart(form, trace, taken.noise)
        return if (clear) like else Like.UNCLEAR
    }

    /** [seen] beside the [valid] form's trace; one that was clearly refused shows that the page tells forms apart. */
    private fun leftBy(
        form: Form,
        seen: Seen,
        valid: FormTrace,
        noise: Set<String>,
    ): Like {
        val trace = seen.trace?.without(noise) ?: return Like.UNCLEAR
        if (!seen.heldBack && trace.sameAs(valid)) return Like.TAKEN
        val stayed = valid.address != null && seen.result?.moved == false
        if (seen.result?.refused != true && trace.clear && !stayed && !seen.heldBack) return Like.UNCLEAR
        // Of a form the browser kept back the site knows nothing: it tells something only beside a page that named what was typed.
        if (valid.echoes || !seen.heldBack) form.tellsApart = true
        return Like.REFUSED
    }

    private suspend fun RunTrace.emptyIsToldApart(
        form: Form,
        valid: FormTrace,
        noise: Set<String>,
    ): Boolean {
        if (form.emptyAsked) return false
        form.emptyAsked = true
        val fields = formOn(form.page, form.submit).orEmpty()
        val texts = fields.filter { it.type !in CHOSEN && it.type != "password" }
        if (texts.isEmpty()) return false
        uncovered(form) { attempt(form, texts.associate { it.selector to "" }, send = true) }?.let { leftBy(form, it, valid, noise) }
        return form.tellsApart
    }

    private suspend fun RunTrace.wrong(
        form: Form,
        trial: FormTrial,
        seen: Seen,
        taken: Taken?,
    ): Verdict {
        val rule = trial.rule?.let { " although the page says '$it'" }.orEmpty()
        val ruled = trial.rule != null
        val result = seen.result
        if (result != null && taken != null) {
            if (trial.expected == Expected.REFUSED) {
                val like = compare(form, seen, taken)
                if (like != Like.TAKEN) return Verdict(emptyList(), told = like == Like.REFUSED)
                return Verdict(listOf(Broken(ruled, "it took ${seen.typed}$rule (${result.describe()})")), told = true)
            }
            if (turnedDown(seen, taken)) {
                // The first form may have taken the only place there was: then the valid one is turned down now, too.
                val again = uncovered(form) { attempt(form, emptyMap(), send = true) }
                if (again == null || turnedDown(again, taken)) return Verdict(emptyList(), told = false)
                return Verdict(listOf(Broken(ruled, "it turned down ${seen.typed}$rule (${result.describe()})")), told = true)
            }
        }
        val because = trial.rule?.let { ", the page says '$it'" }.orEmpty()
        val found = trial.shows.associateWith(seen.shown::find)
        val missing =
            found.filterValues { it == ShownBefore.Found.NONE }.keys.map {
                Broken(false, "after ${seen.typed} it does not show '$it'$because")
            }
        val left =
            trial.hides.filter { ShownBefore.stillShows(seen.text, it) }.map {
                Broken(false, "after ${seen.typed} it still shows '$it'$because")
            }
        // A trace says that the form was taken, not that whatever it asks for is done already.
        val changes = if (result == null || taken?.surely == true) trial.changes.zip(seen.moves) else emptyList()
        val moved =
            changes.mapNotNull { (change, move) ->
                val (before, after) = move
                if (before == null || after == null || SiteNumbers.apart(before, after, change.by)) return@mapNotNull null
                val by = change.by.toPlainString()
                Broken(
                    false,
                    "after ${seen.typed} '${change.label}' went from ${before.first().toPlainString()} to " +
                        "${after.first().toPlainString()} instead of changing by $by$because",
                )
            }
        val told =
            (result != null && taken != null && (taken.surely || taken.trace?.nextStep == true || form.tellsApart)) ||
                trial.hides.isNotEmpty() ||
                changes.any { (_, move) -> move.first != null } ||
                found.values.any { it != ShownBefore.Found.OLD }
        return Verdict(missing + left + moved, told)
    }

    private fun turnedDown(
        seen: Seen,
        taken: Taken,
    ): Boolean {
        val result = seen.result ?: return false
        if (taken.surely) return result.turnedDown
        val trace = seen.trace?.without(taken.noise)
        return trace?.clear != true && (result.refused || result.turnedDown || seen.heldBack)
    }

    /**
     * The page names [Unseen.wanted] in its rules, so finding it there says nothing. But where other trials' numbers came up
     * another number stands now: that is this trial's result, and it is wrong.
     */
    private fun otherNumber(
        unseen: Unseen,
        places: Set<String>,
    ): Broken? {
        val rule = unseen.trial.rule ?: return null
        val wanted = ShownBefore.numberIn(unseen.wanted) ?: return null
        val (line, number) = unseen.seen.shown.numberAt(places) ?: return null
        if (SiteNumbers.shows(line, wanted) || unseen.trial.shows.any { ShownBefore.shows(line, it) }) return null
        return Broken(
            false,
            "after ${unseen.seen.typed} it shows '${number.first().toPlainString()}' in '${line.take(MAX_VALUE)}' instead of " +
                "'${unseen.wanted}', the page says '$rule'",
        )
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
        val given = inForm(fields, form.valid).mapValues { (selector, value) -> ofTheTeam(fields, selector, value) ?: return null }
        val changed = inForm(fields, instead)
        // Without the field a trial is about, the form sent would be the valid one, or another box of the same name.
        if (changed.size < instead.size) return null
        val values = required + given + account.filterKeys { it in required || it in given } + changed
        val before = changes.map { numberAfter(it.label) }
        val stood = readable(values).lines()
        val typed = named(fields, changed.ifEmpty { given })
        if (send) {
            val result = sendForm(form.submit, fields, values)
            val moves = changes.indices.map { before[it] to numberAfter(changes[it].label) }
            val text = readable(values)
            val heldBack = !result.moved && heldBack(form, values)
            // A list is known by its option's name on the page, not only by its value.
            val names =
                fields.filter { it.selector in values }.mapNotNull {
                    it.optionLabels.getOrNull(
                        it.options.indexOf(values[it.selector]),
                    )
                }
            return Seen(
                text,
                ShownBefore(stood.trimmed(), text.lines().trimmed(), result.shown),
                result,
                FormTrace.of(result, values.values + names),
                heldBack,
                settledMoves(form, changes, moves),
                typed,
            )
        }
        val old = visibleLines(runtime.session)
        val since = now()
        notingCovered { FormValues.fill(this, fields, values) }
        fields.lastOrNull { it.selector in values && it.type !in CHOSEN }?.let { press(it.selector, "Tab") }
        val (_, shown) = settle(runtime.session, since, old)
        val text = readable(values)
        val moves = changes.indices.map { before[it] to numberAfter(changes[it].label) }
        return Seen(text, ShownBefore(stood.trimmed(), text.lines().trimmed(), shown), null, null, heldBack = false, moves, typed)
    }

    private fun List<String>.trimmed() = map { it.trim() }.filter { it.isNotEmpty() }

    /** Whether the browser called a field wrong and kept the form: a form that was taken and emptied asks for its fields again, too. */
    private suspend fun RunTrace.heldBack(
        form: Form,
        values: Map<String, String>,
    ): Boolean {
        if (!runtime.session.isSelectorVisible(FormField.INVALID)) return false
        val now = runtime.session.formFields(form.submit).orEmpty()
        return now.filter { it.selector in values && it.type !in CHOSEN && it.type != "password" }.all {
            it.value ==
                values[it.selector]?.trim()
        }
    }

    /** A valid value as it may be typed: somebody else's address or number becomes the tester's own, null when that is not possible. */
    private fun RunTrace.ofTheTeam(
        fields: List<FormField>,
        selector: String,
        value: String,
    ): String? {
        if (contacts().refusal(value) == null) return value
        return when (FormValues.kindOf(fields.first { it.selector == selector })) {
            "email" -> runtime.identity.email
            "tel" -> runtime.identity.phone
            else -> null
        }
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

    private fun needed(
        args: Map<String, String>,
        key: String,
    ): String = args[key]?.trim()?.ifEmpty { null } ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "$name needs a $key argument")

    private companion object {
        val TRIAL = Regex("trial_\\d+")

        /** Names kept free for examples (RFC 2606): no mail to them reaches anybody. The drafts write such addresses. */
        val NOBODYS = Regex("[A-Za-z0-9._%+-]+@example\\.(?:com|org|net)(?![A-Za-z0-9.-]*[A-Za-z0-9])", RegexOption.IGNORE_CASE)
        val ID = Regex("^\\[id=\"(.*)\"]$")
        val KIND = Regex("^[a-z]+\\[type=\"([^\"]*)\"]$")
        val NAME = Regex("\\[name=\"([^\"]*)\"]$")
        val TODAY = Regex("today([+-]\\d{1,4})?")
        val CHOSEN = setOf("select", "checkbox", "radio", "range")
        const val MARK_RADIX = 36
        const val MAX_VALUE = 60
    }
}
