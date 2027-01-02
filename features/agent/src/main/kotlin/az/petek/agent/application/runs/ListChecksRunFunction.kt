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
import az.petek.browser.domain.ClosedPageException
import az.petek.evidence.domain.StepStatus
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * `list_checks`: a tester works with the list or table of `page` as people do, and code compares what the page says with the
 * rows it shows. The `checks` asked (comma-separated; default all):
 *
 * - `counts`: "Showing 1-20 of 57" and "12 results" agree with the rows;
 * - `sort`: after a press of a column's heading, or a choice of a sorting, the rows are in that order ([ListOrder]);
 * - `filter`: every row left has the value chosen, none that has it is gone, a counter beside the choice is right (believed
 *   only where another counter of the same filter is), and taking the choice back brings the first list back; the rows obey a
 *   least and a most typed into two fields beside the list ([ListRangeTrials]);
 * - `search`: a word of a row finds that row, however it is written, and `%` or `_` finds only what has that sign;
 *   all of its name finds it too ([ListOddTrials]), and the emptied search shows the first rows again;
 * - `paging`: the next page shows other rows, the one before the first ones again, and all pages add up to the total;
 * - `state`: a choice that stands in the address is still made after a reload, after opening a row and going back, and after
 *   another choice; going back to an earlier search shows its own word, and a page past the last one says that it is empty;
 *   Back after a change shows the rows of before ([ListReturnTrials]).
 *
 * `list` may name the list by a CSS selector; without it the page's main list is taken. Where none was named and none can be
 * read, a search that only opens the same page again is asked for the way back between two searches: a fault there is told, and
 * nothing is called right.
 * `instead` may name more pages, comma-separated: when the list of `page` cannot be judged, theirs are tried one after another, in
 * the time that is left, until one can.
 *
 * It only reads: while it works the browser lets no request out that could change something, except those that ask what the page
 * asked by only being opened, and what needed one is not judged. A link or a button that reads like a deed is not pressed.
 * Every difference must show a second time on the list as it was at
 * first; a list that is not the same on two plain loads is not judged. What the page's own words contradict fails with
 * `rule_broken`; what only looks wrong with `unexpected_result`, for a person to look at.
 */
internal class ListChecksRunFunction(
    private val engine: RunEngine,
    private val timeLimit: Duration = TIME_LIMIT,
) : RunFunction {
    override val name: String = RunFunctions.LIST_CHECKS

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            val page =
                args["page"]?.trim()?.takeIf(::isPath)
                    ?: throw RunFailure(
                        FailureReason.MISSING_PREREQUISITE,
                        "list_checks needs a page argument, a path of the site such as /orders",
                    )
            val checks =
                args["checks"]
                    .orEmpty()
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .ifEmpty { ALL_CHECKS }
                    .toSet()
            (checks - ALL_CHECKS.toSet()).ifEmpty { null }?.let {
                val known = ALL_CHECKS.joinToString()
                throw RunFailure(FailureReason.MISSING_PREREQUISITE, "list_checks knows $known, not ${it.joinToString()}")
            }
            val others =
                args["instead"]
                    .orEmpty()
                    .split(',')
                    .map { it.trim() }
                    .filter { isPath(it) && it != page }
            val limit = minOf(timeLimit, step.timeout / 2)
            val started = now()
            val outcome =
                try {
                    checkList(page, args["list"]?.trim()?.ifEmpty { null }, checks, limit)
                } catch (e: ClosedPageException) {
                    if (others.isEmpty()) throw e
                    // The reason tells the runner that the checks of the step would look at the page of the one before.
                    notJudged("${addressOf(page)} is closed to testers (${e.message?.trimEnd('.')})")
                        .copy(failureReason = FailureReason.BROWSER_ERROR)
                }
            if (outcome.judged) outcome else insteadOf(outcome, page, others.distinct(), checks) { limit - started.elapsedUntil(now()) }
        }

    /** The first of [others] whose list can be judged, in the time that is [left]; [outcome], that of [page], when none can. */
    private suspend fun RunTrace.insteadOf(
        outcome: ActionOutcome,
        page: String,
        others: List<String>,
        checks: Set<String>,
        left: () -> Duration,
    ): ActionOutcome {
        val tried = mutableListOf(outcome.summary.substringAfter(": "))
        for (other in others) {
            val limit = left()
            if (limit < LEAST_TIME) {
                note("look at the list of $other instead", StepStatus.SKIPPED, "no time was left for it")
                break
            }
            val then =
                try {
                    checkList(other, null, checks, limit)
                } catch (e: RunFailure) {
                    // The next page would stand behind the same check.
                    if (e.reason == FailureReason.BOT_CHECK) throw e
                    notJudged("${addressOf(other)} did not open (${e.message.trimEnd('.')})")
                } catch (e: BrowserContextLostException) {
                    throw e
                } catch (e: BrowserActionException) {
                    notJudged("${addressOf(other)} could not be worked with (${e.message?.trimEnd('.')})")
                }
            if (then.judged) {
                val why = "It was looked at instead of ${addressOf(page)}: ${tried.joinToString(" ").trimEnd('.')}."
                note("look at the list of $other instead", StepStatus.PASSED, why)
                // A found problem stands alone: the reports would read these words as a part of it.
                return if (then.succeeded) then.copy(summary = "${then.summary} $why") else then
            }
            tried += then.summary.substringAfter(": ")
        }
        return if (tried.size ==
            1
        ) {
            outcome
        } else {
            couldNotJudge("the list", tried.joinToString(" ")).copy(failureReason = outcome.failureReason)
        }
    }

    private suspend fun RunTrace.checkList(
        page: String,
        named: String?,
        checks: Set<String>,
        limit: Duration,
    ): ActionOutcome {
        val driver = ListDriver(this, page, named)
        val base = driver.first() ?: return notJudged("${addressOf(page)} shows no list")
        // One row has no order, but a search and the choices beside it can still be asked.
        val least =
            if (base.isEmptyList || base.isSearchOnly) {
                0
            } else if (base.facts.search == null) {
                2
            } else {
                1
            }
        if (base.facts.rows.size < least) return notJudged("the list of ${addressOf(page)} has fewer than two rows")
        return try {
            driver.hold()?.let { why -> return notJudged(why) }
            judge(driver, base, checks, limit)
        } finally {
            driver.release()
        }
    }

    private suspend fun RunTrace.judge(
        driver: ListDriver,
        base: ListView,
        checks: Set<String>,
        limit: Duration,
    ): ActionOutcome {
        val journal = ListJournal(addressBarePath(base.address))
        val all = ListTrials(this, driver, base, journal, checks).all()
        val started = now()
        val left = mutableListOf<String>()
        for (trial in all) {
            if ((now().monotonicNanos - started.monotonicNanos) > limit.inWholeNanoseconds) {
                left += trial.name
                continue
            }
            try {
                attempt(driver, trial, journal)
            } catch (e: ListChanged) {
                // What was found before was seen twice on the same list; nothing more can be told from here on.
                note("compare the list with its first look", StepStatus.SKIPPED, e.message)
                journal.changed = true
                break
            } catch (e: RunFailure) {
                val guarded = e.reason == FailureReason.BOT_CHECK
                if (guarded && journal.findings.isEmpty()) throw e
                note(trial.name, StepStatus.SKIPPED, e.message)
                if (!guarded) continue
                // Every page stands behind the check now; what was found before was seen twice all the same.
                left += all.drop(all.indexOf(trial)).map { it.name }
                break
            } catch (e: BrowserActionException) {
                note(trial.name, StepStatus.SKIPPED, e.message)
            }
        }
        val rest =
            (if (left.isEmpty()) "" else " Not tried to the end: ${left.joinToString()}.") +
                if (journal.changed) " Then the list changed on its own, so the rest was not judged." else ""
        val where = journal.page
        if (journal.findings.isNotEmpty()) {
            val said = journal.findings.take(MAX_LISTED).joinToString("; ") { it.text }
            noteProblems(journal.findings.map { it.text })
            // Said apart: the reports would read it as a part of the last problem.
            if (rest.isNotEmpty()) note("what was not judged", StepStatus.SKIPPED, rest.trim())
            val reason = if (journal.findings.any { it.ruled }) FailureReason.RULE_BROKEN else FailureReason.UNEXPECTED_RESULT
            val what = if (base.isSearchOnly) "The search of $where, where no list could be read" else "The list of $where"
            return failed(reason, "$what, seen twice each: $said.")
        }
        if (journal.changed) return notJudged("the list of $where is not the same on two loads")
        if (base.isSearchOnly) {
            val looked = if (journal.judged.isEmpty()) "" else "; only ${journal.judged.joinToString()} was looked at, and it is right"
            return notJudged("$where shows no list that can be read$looked")
        }
        if (journal.judged.isEmpty()) return notJudged("nothing of the list of $where can be compared")
        return succeeded("The list of $where does what it says: ${journal.judged.joinToString()}.$rest")
    }

    /** Makes [trial] and, when it finds something, makes it once more: only what shows both times is told. */
    private suspend fun RunTrace.attempt(
        driver: ListDriver,
        trial: ListTrial,
        journal: ListJournal,
    ) {
        val judged = journal.judged.toSet()
        val found = trial.run()
        if (heldBack(driver, trial)) return journal.keep(judged)
        if (found.isEmpty()) return
        val again = trial.run()
        if (heldBack(driver, trial)) return journal.keep(judged)
        val both = again.filter { finding -> found.any { it.key == finding.key } }
        if (both.isEmpty()) return note(trial.name, StepStatus.SKIPPED, "seen once only: ${found.joinToString("; ") { it.text }}")
        captureScreenshot()
        journal.findings += both.filter { new -> journal.findings.none { it.key == new.key } }
    }

    /** Whether something the page needed did not get out, so nothing it shows now counts. */
    private suspend fun RunTrace.heldBack(
        driver: ListDriver,
        trial: ListTrial,
    ): Boolean {
        val stopped = driver.stopped()
        if (stopped.isEmpty()) return false
        note(trial.name, StepStatus.SKIPPED, "not judged, it wanted to send ${stopped.distinct().joinToString()}")
        return true
    }

    private fun addressBarePath(address: String): String = ShownList.pathOf(address)

    /** An address of the site under test: a browser reads `//host` and `/\host` as another site, and skips a tab between. */
    private fun isPath(address: String): Boolean =
        address.startsWith("/") && address.getOrNull(1).let { it != '/' && it != '\\' } && address.none(Char::isISOControl)

    private fun notJudged(why: String) = couldNotJudge("the list", "$why.")

    companion object {
        const val COUNTS = "counts"
        const val SORT = "sort"
        const val FILTER = "filter"
        const val SEARCH = "search"
        const val PAGING = "paging"
        const val STATE = "state"
        val ALL_CHECKS = listOf(COUNTS, SORT, FILTER, SEARCH, PAGING, STATE)
        private val TIME_LIMIT = 5.minutes
        private const val MAX_LISTED = 8

        /** Less time than this judges nothing of another list. */
        private val LEAST_TIME = 1.minutes
    }
}

/** The list is not the one the step began with, so nothing can be compared with that any more. */
internal class ListChanged : RuntimeException("the list is not the same on two loads")

/** Something the page's list does wrong. [ruled]: the page's own words contradict it. */
internal data class ListFinding(
    val key: String,
    val text: String,
    val ruled: Boolean = true,
)

internal class ListTrial(
    val name: String,
    val run: suspend () -> List<ListFinding>,
)

/** What the trials found and what they could judge. */
internal class ListJournal(
    val page: String,
) {
    val findings = mutableListOf<ListFinding>()
    val judged = LinkedHashSet<String>()
    var changed = false

    /** Only what was [known] before counts as judged. */
    fun keep(known: Set<String>) {
        judged.retainAll(known)
    }
}
