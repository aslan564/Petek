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
 * `list` may name the list by a CSS selector; without it the page's main list is taken. Where no list can be read, a search that
 * only opens the same page again is asked for the way back between two searches: a fault there is told, and nothing is called right.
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
                args["page"]?.trim()?.takeIf { it.startsWith("/") }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "list_checks needs a page argument starting with '/'")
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
            val driver = ListDriver(this, page, args["list"]?.trim()?.ifEmpty { null })
            val base = driver.first() ?: return@execute notJudged("${addressOf(page)} shows no list")
            // One row has no order, but a search and the choices beside it can still be asked.
            val least =
                if (base.isEmptyList || base.isSearchOnly) {
                    0
                } else if (base.facts.search == null) {
                    2
                } else {
                    1
                }
            if (base.facts.rows.size < least) return@execute notJudged("the list of ${addressOf(page)} has fewer than two rows")
            try {
                driver.hold()?.let { why -> return@execute notJudged(why) }
                judge(driver, base, checks, minOf(timeLimit, step.timeout / 2))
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
            } catch (e: BrowserActionException) {
                note(trial.name, StepStatus.SKIPPED, e.message)
            }
        }
        val rest =
            (if (left.isEmpty()) "" else " No time was left for: ${left.joinToString()}.") +
                if (journal.changed) " Then the list changed on its own, so the rest was not judged." else ""
        val where = journal.page
        if (journal.findings.isNotEmpty()) {
            val said = journal.findings.take(MAX_LISTED).joinToString("; ") { it.text }
            note("problems found", StepStatus.FAILED, journal.findings.joinToString("; ") { it.text })
            val reason = if (journal.findings.any { it.ruled }) FailureReason.RULE_BROKEN else FailureReason.UNEXPECTED_RESULT
            val what = if (base.isSearchOnly) "The search of $where, where no list could be read" else "The list of $where"
            return failed(reason, "$what, seen twice each: $said.$rest")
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
