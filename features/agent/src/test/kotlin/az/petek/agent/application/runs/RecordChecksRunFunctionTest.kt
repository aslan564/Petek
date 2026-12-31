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

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.FailureReason
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.FakeVerification
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.BrowserTopology
import az.petek.browser.domain.SessionOptions
import az.petek.browser.infrastructure.PlaywrightBrowserEngine
import az.petek.core.testing.SequentialIdGenerator
import az.petek.core.time.SystemHarnessClock
import az.petek.evidence.testing.InMemoryArtifactStore
import az.petek.evidence.testing.InMemoryEvidence
import az.petek.oracle.testing.FakeTargetOracle
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

/**
 * `record_checks` against [RecordSite] in real Chromium: nothing to say about a healthy site, a word on each planted defect.
 * A test may wait for the checks started before its own, so it is given longer.
 */
@Timeout(value = 12, unit = TimeUnit.MINUTES)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RecordChecksRunFunctionTest {
    private val clock = SystemHarnessClock()
    private val engine = PlaywrightBrowserEngine(clock)
    private lateinit var sessions: BrowserSessionFactory
    private val scope = CoroutineScope(Dispatchers.IO)

    /** A check waits a lot, so several run at the same time, each on a site of its own. */
    private val atOnce = Semaphore(8)
    private val started = CompletableDeferred<Unit>()

    private class Checked(
        val outcome: ActionOutcome,
        /** All there ever was, the deleted ones too. */
        val things: List<RecordSite.Thing>,
        val deleted: List<Int>,
        /** How often everything was deleted at once. */
        val emptied: Int,
    )

    private val things = mapOf("page" to "/things/new", "submit" to "#save")
    private val notes = mapOf("page" to "/notes press #add", "submit" to "#keep")

    private val healthy = check(things)
    private val healthyLate = check(notes)
    private val refusesSigns = check(things, Defect.REFUSES_SIGNS)
    private val oneWord = check(things, Defect.TAKES_ONE_WORD)
    private val deleteForgets = check(things, Defect.DELETE_FORGETS_SORTING)
    private val deleteLeaves = check(things, Defect.DELETE_LEAVES_PAGE)
    private val deleteKeeps = check(things, Defect.DELETE_KEEPS)
    private val deleteBreaks = check(things, Defect.DELETE_BREAKS)
    private val inAColumn = check(things, Defect.STANDS_IN_A_COLUMN)
    private val asksWhich = check(things, Defect.ASKS_WHICH)
    private val approves = check(things, Defect.WAITS_FOR_APPROVAL)
    private val escapesTwice = check(things, Defect.ESCAPES_TWICE)
    private val cuts = check(things, Defect.CUTS_NAMES)
    private val losesLetters = check(things, Defect.LOSES_LETTERS)
    private val runsTags = check(things, Defect.RUNS_TAGS)
    private val gone = check(things, Defect.OWN_PAGE_GONE)
    private val otherValues = check(things, Defect.KEEPS_ANOTHER_NUMBER, Defect.SHOWS_ANOTHER_CHOICE)
    private val coversEdits = check(things, Defect.KEEPS_ANOTHER_NUMBER, Defect.COVERS_EDITS)
    private val losesEdits = check(things, Defect.LOSES_EDITS)
    private val losesEditsLate = check(notes, Defect.LOSES_EDITS)
    private val staysOldLate = check(notes, Defect.LIST_STAYS_OLD)
    private val pencils = check(things, Defect.BARE_PENCILS)
    private val leadsToList = check(things, Defect.LEADS_TO_LIST)
    private val locksNames = check(things, Defect.LOCKS_NAMES)
    private val locksAndLoses = check(things, Defect.LOCKS_NAMES, Defect.LOSES_EDITS)
    private val empties = check(things, Defect.EDIT_EMPTIES_NOTES)
    private val staysOld = check(things, Defect.LIST_STAYS_OLD)
    private val cancelSaves = check(things, Defect.CANCEL_SAVES)
    private val cancelKeepsText = check(notes, Defect.CANCEL_KEEPS_TEXT)
    private val cancelAsks = check(notes, Defect.CANCEL_ASKS)
    private val closeKeepsDraft = check(notes, Defect.CLOSE_KEEPS_DRAFT)
    private val escapeSaves = check(notes, Defect.ESCAPE_SAVES)
    private val escapeDead = check(notes, Defect.ESCAPE_DOES_NOTHING)
    private val takesAll =
        check(things, Defect.TAKES_BLANKS, Defect.TAKES_BELOW_ZERO, Defect.TAKES_TURNED_DATES, Defect.TAKES_NAME_TWICE)
    private val leavesOut = check(things + ("leave_out" to "below_zero"), Defect.TAKES_BELOW_ZERO)
    private val turnedOnly = check(things, Defect.TAKES_TURNED_DATES)
    private val elsewhere = check(notes, Defect.SAVES_ELSEWHERE)
    private val ownTag = check(things, Defect.NEEDS_OWN_TAG)
    private val invites = check(mapOf("page" to "/crew", "submit" to "#save"))
    private val breaks = check(things, Defect.BREAKS_ON_SIGNS, Defect.BREAKS_ON_LONG)
    private val takesTwice = check(things, Defect.SAYS_NO_RULE)
    private val replaces = check(things, Defect.SAME_NAME_REPLACES)
    private val sameAgainIsOne = check(things, Defect.SAME_AGAIN_IS_ONE)
    private val sameAgainReplaces = check(things, Defect.SAME_AGAIN_REPLACES)
    private val sameNameWritesOver = check(things, Defect.SAME_NAME_WRITES_OVER)
    private val sameAgainLeadsToList = check(things, Defect.SAME_AGAIN_REPLACES, Defect.LEADS_TO_LIST)
    private val breaksOnBrackets = check(things, Defect.BREAKS_ON_BRACKETS)
    private val editTakesBlanks = check(things, Defect.EDIT_TAKES_BLANKS)
    private val editTakesPlace = check(things, Defect.EDIT_TAKES_PLACE)
    private val editTakesBlanksAndNames = check(things, Defect.EDIT_TAKES_BLANKS, Defect.SAYS_NO_RULE)
    private val asksToWait = check(things, Defect.ASKS_TO_WAIT, Defect.SAYS_NO_RULE)
    private val saysMust = check(things, Defect.SAYS_WHAT_MUST_BE, Defect.SAYS_NO_RULE)
    private val sameNameEmpties = check(things, Defect.SAME_NAME_EMPTIES)
    private val editForgets = check(things, Defect.EDIT_REFUSAL_FORGETS)
    private val counts = check(things, Defect.COUNTS_ONE_AS_MANY)
    private val spreads = check(things, Defect.LONG_WORD_SPREADS)
    private val neverWraps = check(things, Defect.NEVER_WRAPS)
    private val covers = check(things, Defect.LONG_WORD_COVERS)
    private val refusalEmpties = check(things, Defect.REFUSAL_EMPTIES, Defect.REFUSAL_NAMES_CODE)
    private val keepsEmptied = check(things, Defect.KEEPS_EMPTIED)
    private val dropsFractions = check(things, Defect.DROPS_FRACTIONS)
    private val forgetsSorting = check(notes, Defect.EDIT_FORGETS_SORTING)
    private val notOurs =
        listOf("/users/new", "/payments/new", "/settings/webhooks").map { check(mapOf("page" to it, "submit" to "#save")) }

    @BeforeAll
    fun startEngine() =
        runBlocking<Unit> {
            sessions = engine.start(BrowserEngineConfig(topology = BrowserTopology.SHARED_SERVER))
            started.complete(Unit)
        }

    @AfterAll
    fun stopEngine() {
        scope.cancel()
        runBlocking { engine.stop() }
    }

    private fun check(
        args: Map<String, String>,
        vararg defects: Defect,
    ): Deferred<Checked> =
        scope.async {
            started.await()
            atOnce.withPermit {
                RecordSite(*defects).use { site ->
                    val session = sessions.open(SessionOptions("tester", URI(site.address), defaultTimeout = 5.seconds))
                    try {
                        val outcome = run(session, args)
                        // What was there before is as it was.
                        site.changed shouldNotContain 0
                        Checked(
                            outcome,
                            (site.things + site.deleted).distinct().sortedBy { it.id },
                            site.deleted.map { it.id },
                            site.emptied.get(),
                        )
                    } finally {
                        session.close()
                    }
                }
            }
        }

    private suspend fun run(
        session: BrowserSession,
        args: Map<String, String>,
    ): ActionOutcome {
        val evidence = InMemoryEvidence()
        val registry =
            RunFunctions.standard(
                FakeTargetOracle(),
                FakeVerification(),
                evidence,
                InMemoryArtifactStore(),
                clock,
                SequentialIdGenerator(),
            )
        val runtime = AgentTestData.runtime(session, siteHosts = setOf("127.0.0.1"))
        return registry.find("record_checks", runtime.target)!!.execute(runtime, args, AgentTestData.step())
    }

    private fun outcomeOf(check: Deferred<Checked>): ActionOutcome = runBlocking { check.await().outcome }

    private fun ActionOutcome.shouldTell(
        reason: FailureReason,
        vararg words: String,
    ) = withClue(summary) {
        status shouldBe ActionStatus.FAILED
        failureReason shouldBe reason
        for (word in words) summary shouldContain word
        summary shouldContain "${words.size} problem(s)"
    }

    private fun ActionOutcome.shouldBeClean() =
        withClue(summary) {
            status shouldBe ActionStatus.SUCCEEDED
            summary shouldNotContain "could not judge"
            summary shouldNotContain "Not tried"
        }

    @Test
    fun `a healthy site gives no finding and every part is judged`() {
        outcomeOf(healthy).shouldBeClean()

        val made = runBlocking { healthy.await().things }.drop(1)
        withClue(made.map { it.name }) {
            // The first one, later renamed, the one of a long word, the one with a fraction, the one with a bracket and the two an edit is tried on; the blank, long, negative, turned and doubled ones were all refused.
            made.size shouldBe 6
            made.first().amount shouldBe "1208.5"
            made.first().kind shouldBe "steel"
        }
    }

    @Test
    fun `an edit link that is only a picture is found by its address`() {
        outcomeOf(pencils).shouldBeClean()
    }

    @Test
    fun `a record is changed from its own row where its form leads back to the list, and nobody else's is`() {
        outcomeOf(leadsToList).shouldBeClean()
        withClue(outcomeOf(leadsToList).summary) { outcomeOf(leadsToList).summary shouldNotContain "no edit form was found" }
    }

    @Test
    fun `where a name cannot be changed another text of the record is, and an edit that is lost is told`() {
        outcomeOf(locksNames).shouldBeClean()
        withClue(outcomeOf(locksNames).summary) { outcomeOf(locksNames).summary shouldNotContain "no edit form was found" }
        outcomeOf(locksAndLoses).shouldTell(FailureReason.EDIT_LOST, "its edit form holds the old one")
    }

    @Test
    fun `a long name of many words that widens the list is told, though a word of its own fits the screen`() {
        val summary = outcomeOf(neverWraps).summary
        withClue(summary) {
            summary shouldContain "a name of one long word makes the list"
            summary shouldContain "a name of 300 characters makes the list"
            summary shouldContain "wider than a 1280px screen"
        }
    }

    @Test
    fun `an edit keeps the rules the form for a new record has`() {
        outcomeOf(editTakesBlanks).shouldTell(FailureReason.RULE_BROKEN, "an edit took nothing but blanks for its name")
        outcomeOf(editTakesPlace).shouldTell(FailureReason.RECORD_WRONG, "an edit took the name of another record")
        outcomeOf(editForgets).shouldTell(FailureReason.UNEXPECTED_RESULT, "loses what was typed in 'Notes'")
    }

    @Test
    fun `a button that deletes more than the record is never pressed`() =
        runBlocking<Unit> {
            // Asked "Delete all" or "Delete", it takes the one that means the record alone.
            for ((check, deleted) in listOf(inAColumn to emptyList(), asksWhich to listOf(1))) {
                val done = check.await()
                withClue(done.outcome.summary) {
                    done.emptied shouldBe 0
                    done.deleted shouldBe deleted
                    // What was not pressed is named, and found nothing.
                    ("deleting it again" in done.outcome.summary.substringAfter("Not tried: ", "")) shouldBe deleted.isEmpty()
                    done.outcome.summary.substringBefore("Not tried: ") shouldNotContain "delet"
                }
            }
        }

    @Test
    fun `the check deletes its first record and nothing else, and tells what deleting leaves behind`() {
        val summary = outcomeOf(deleteForgets).summary
        withClue(summary) { summary shouldContain "deleting it from the list sorted by 'Name' puts the usual order back" }
        outcomeOf(deleteLeaves).shouldTell(FailureReason.RECORD_WRONG, "still opens after the site deleted it")
        outcomeOf(deleteKeeps).shouldTell(FailureReason.RECORD_WRONG, "the list still shows it after the site deleted it")
        outcomeOf(deleteBreaks).shouldTell(FailureReason.UNHEALTHY_PAGE, "the site answered with an error to deleting it")
        runBlocking { healthy.await().deleted } shouldBe listOf(1)
    }

    @Test
    fun `a site that takes one word for a name is judged with such names`() {
        outcomeOf(oneWord).shouldBeClean()
        withClue(outcomeOf(oneWord).summary) {
            runBlocking { oneWord.await().things }.drop(1).map { it.name.take(6) }.toSet() shouldBe setOf("petek-")
        }
    }

    @Test
    fun `a healthy site that saves late, lists later still and edits in a dialog gives no finding`() {
        outcomeOf(healthyLate).shouldBeClean()
        withClue(outcomeOf(healthyLate).summary) {
            runBlocking { healthyLate.await().things }.first { it.id != 0 }.name shouldContain "sıralandı"
        }
    }

    @Test
    fun `a name of one long word that spreads the list, or lies over what stands beside it, is told`() {
        outcomeOf(spreads).summary shouldContain "a name of one long word makes the list"
        outcomeOf(covers).summary shouldContain "in the list a long name and 'Edit' lie over each other"
    }

    @Test
    fun `a refusal that empties the form or speaks in names of the code is told`() {
        outcomeOf(refusalEmpties).shouldTell(
            FailureReason.UNEXPECTED_RESULT,
            "a refusal calls the field 'Name *' by its name in the code, 'ThingName'",
            "empties what was typed in",
            "an edit refused for its name",
        )
    }

    @Test
    fun `a text that comes back after it was taken out, and a fraction that is dropped, are told`() {
        outcomeOf(keepsEmptied).shouldTell(FailureReason.EDIT_LOST, "the site took 'Notes' without its text")
        outcomeOf(dropsFractions).shouldTell(FailureReason.UNEXPECTED_RESULT, "it took 1.5 in 'Amount', but holds '1' there")
    }

    @Test
    fun `an edit saved in a sorted list that puts the usual order back is told`() {
        outcomeOf(forgetsSorting).shouldTell(
            FailureReason.UNEXPECTED_RESULT,
            "saving an edit in the list sorted by 'Name' puts the usual order back",
        )
    }

    @Test
    fun `a site that takes plain names only is checked with one, and one that asks for approval is not judged`() {
        outcomeOf(refusesSigns).shouldBeClean()

        val outcome = outcomeOf(approves)
        outcome.status shouldBe ActionStatus.SUCCEEDED
        outcome.summary shouldContain "could not judge"
        outcome.summary shouldContain "no page shows the new record"
    }

    @Test
    fun `a name made safe twice is found on the record's page and in the list`() {
        outcomeOf(escapesTwice).shouldTell(
            FailureReason.RECORD_WRONG,
            "its own page shows it with its characters written as codes",
            "the list shows it with its characters written as codes",
        )
    }

    @Test
    fun `a name that is cut and one that lost its letters are found`() {
        val cut = outcomeOf(cuts)
        cut.failureReason shouldBe FailureReason.RECORD_WRONG
        cut.summary shouldContain "its own page shows only the beginning of it"
        cut.summary shouldContain "of the 300 characters typed into 'Name *' only the first ones are left"

        val lost = outcomeOf(losesLetters)
        lost.failureReason shouldBe FailureReason.RECORD_WRONG
        lost.summary shouldContain "lost letters or signs"
    }

    @Test
    fun `a second record of the same name may stand beside the first, but not take its place`() {
        outcomeOf(takesTwice).shouldBeClean()
        outcomeOf(replaces).shouldTell(FailureReason.UNEXPECTED_RESULT, "the list shows one of the two")
        // The very same sent again is a second press of the button to the site: nothing is lost.
        outcomeOf(sameAgainIsOne).shouldBeClean()
        for (loses in listOf(sameAgainReplaces, sameNameWritesOver, sameAgainLeadsToList)) {
            outcomeOf(loses).shouldTell(FailureReason.UNEXPECTED_RESULT, "the list shows one of the two")
        }
        // "Too many requests" and a page that says what "must" be done are no rule against a name.
        outcomeOf(asksToWait).shouldBeClean()
        outcomeOf(saysMust).shouldBeClean()
        outcomeOf(sameNameEmpties).shouldTell(FailureReason.UNEXPECTED_RESULT, "empties what was typed in")
        outcomeOf(editTakesBlanksAndNames).shouldTell(FailureReason.RULE_BROKEN, "an edit took nothing but blanks for its name")
    }

    @Test
    fun `a site that breaks on a bracket nobody closed, and one that counts one comment in the plural, are told`() {
        outcomeOf(breaksOnBrackets)
            .shouldTell(FailureReason.UNHEALTHY_PAGE, "answered with an error to a name with a bracket nobody closed, twice")
        outcomeOf(counts).shouldTell(FailureReason.UNEXPECTED_RESULT, "its own page counts one thing in the plural: \"1 comments\"")
    }

    @Test
    fun `tags in a name that the page runs are found`() {
        outcomeOf(runsTags).summary shouldContain "runs the tags typed into the name as its own"
    }

    @Test
    fun `a record whose own link leads nowhere is found`() {
        outcomeOf(gone).shouldTell(FailureReason.RECORD_WRONG, "answers 404")
    }

    @Test
    fun `another number and another choice than typed are found`() {
        val outcome = outcomeOf(otherValues)
        outcome.failureReason shouldBe FailureReason.RECORD_WRONG
        outcome.summary shouldContain "its edit form holds '1207' in 'Amount' where '1207.5' was typed"
        outcome.summary shouldContain "shows 'Oak wood' for 'Kind' where 'Cold steel' was chosen"
    }

    @Test
    fun `what was found stays told when the form that changes the record is covered`() {
        val outcome = outcomeOf(coversEdits)
        outcome.failureReason shouldBe FailureReason.RECORD_WRONG
        outcome.summary shouldContain "something lay over what is to be pressed"
    }

    @Test
    fun `a lost edit is found`() {
        outcomeOf(losesEdits).shouldTell(FailureReason.EDIT_LOST, "the site took a new name for it")
        outcomeOf(losesEditsLate).shouldTell(FailureReason.EDIT_LOST, "but the list shows the old one")
    }

    @Test
    fun `an edit that empties another field, a list that stays old and a cancel that saves are found`() {
        outcomeOf(empties).shouldTell(FailureReason.RECORD_WRONG, "an edit that left 'Notes' alone changed it")
        outcomeOf(staysOld).shouldTell(FailureReason.RECORD_WRONG, "the list still shows its old name")
        outcomeOf(staysOldLate).shouldTell(FailureReason.RECORD_WRONG, "the list still shows its old name")
        outcomeOf(cancelSaves).shouldTell(FailureReason.RECORD_WRONG, "was saved by pressing the button that cancels")
    }

    @Test
    fun `a cancelled text that stands in the edit form again is for a person to look at`() {
        outcomeOf(cancelKeepsText).shouldTell(FailureReason.UNEXPECTED_RESULT, "cancelled stands there again once the form is opened anew")
    }

    @Test
    fun `a cancel that asks first, and a draft kept by Close, are nothing wrong`() {
        for (check in listOf(cancelAsks, closeKeepsDraft)) {
            val outcome = outcomeOf(check)
            withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        }
    }

    @Test
    fun `Escape that saves, and Escape that does nothing, are found`() {
        outcomeOf(escapeSaves).shouldTell(FailureReason.RECORD_WRONG, "was saved by pressing Escape")
        outcomeOf(escapeDead).shouldTell(FailureReason.UNEXPECTED_RESULT, "Escape does not close the dialog")
    }

    @Test
    fun `what a site must not take by its own words is found when it takes it`() {
        outcomeOf(takesAll).shouldTell(
            FailureReason.RULE_BROKEN,
            "it took nothing but blanks in 'Name *', which the page marks as needed",
            "it took -2 in 'Amount', where the page says the least is 0",
            "it took an end before the start ('End date' before 'Start date')",
            "it took the same name twice although the page says 'A name must be unique.'",
            "an edit took nothing but blanks for its name",
        )
    }

    @Test
    fun `an end before the start is only unexpected where the page has no rule about it`() {
        outcomeOf(turnedOnly).shouldTell(FailureReason.UNEXPECTED_RESULT, "it took an end before the start")
    }

    @Test
    fun `a record is kept when the site shows it, although its request was not seen and its page reads like a refusal`() {
        val outcome = outcomeOf(elsewhere)

        withClue(outcome.summary) {
            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "was shown and kept as typed"
        }
    }

    @Test
    fun `a refusal that is answered like a success is no record of blanks`() {
        outcomeOf(ownTag).shouldBeClean()
    }

    @Test
    fun `a button that says it sends an invitation is not pressed`() {
        outcomeOf(invites).summary shouldContain "its button does more than save a record"
        runBlocking { invites.await().things }.size shouldBe 1
    }

    @Test
    fun `a number below zero is left out when the scenario tries it elsewhere`() {
        outcomeOf(leavesOut).shouldBeClean()
        runBlocking { leavesOut.await().things }.map { it.amount } shouldNotContain "-2"
    }

    @Test
    fun `a site that breaks on signs or on a long text is found`() {
        outcomeOf(breaks).shouldTell(
            FailureReason.UNHEALTHY_PAGE,
            "the site answered with an error to a new record with signs of all kinds, twice",
            "the site answered with an error to a name of 300 characters, twice",
        )
    }

    @Test
    fun `forms about people, money or messages are left alone`() {
        for (check in notOurs) {
            outcomeOf(check).summary shouldContain "could not judge"
            runBlocking { check.await().things }.size shouldBe 1
        }
    }
}
