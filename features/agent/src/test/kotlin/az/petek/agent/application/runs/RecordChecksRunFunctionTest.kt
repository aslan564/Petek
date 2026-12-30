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
import java.net.URI
import kotlin.time.Duration.Companion.seconds

/** `record_checks` against [RecordSite] in real Chromium: nothing to say about a healthy site, a word on each planted defect. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RecordChecksRunFunctionTest {
    private val clock = SystemHarnessClock()
    private val engine = PlaywrightBrowserEngine(clock)
    private lateinit var sessions: BrowserSessionFactory
    private val scope = CoroutineScope(Dispatchers.IO)

    /** A check waits a lot, so several run at the same time, each on a site of its own. */
    private val atOnce = Semaphore(5)
    private val started = CompletableDeferred<Unit>()

    private class Checked(
        val outcome: ActionOutcome,
        val things: List<RecordSite.Thing>,
    )

    private val things = mapOf("page" to "/things/new", "submit" to "#save")
    private val notes = mapOf("page" to "/notes press #add", "submit" to "#keep")

    private val healthy = check(things)
    private val healthyLate = check(notes)
    private val refusesSigns = check(things, Defect.REFUSES_SIGNS)
    private val approves = check(things, Defect.WAITS_FOR_APPROVAL)
    private val escapesTwice = check(things, Defect.ESCAPES_TWICE)
    private val cuts = check(things, Defect.CUTS_NAMES)
    private val losesLetters = check(things, Defect.LOSES_LETTERS)
    private val runsTags = check(things, Defect.RUNS_TAGS)
    private val gone = check(things, Defect.OWN_PAGE_GONE)
    private val otherValues = check(things, Defect.KEEPS_ANOTHER_NUMBER, Defect.SHOWS_ANOTHER_CHOICE)
    private val losesEdits = check(things, Defect.LOSES_EDITS)
    private val losesEditsLate = check(notes, Defect.LOSES_EDITS)
    private val staysOldLate = check(notes, Defect.LIST_STAYS_OLD)
    private val empties = check(things, Defect.EDIT_EMPTIES_NOTES)
    private val staysOld = check(things, Defect.LIST_STAYS_OLD)
    private val cancelSaves = check(things, Defect.CANCEL_SAVES)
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
                        Checked(outcome, site.things.toList())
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
            // The first one, later renamed; the blank, long, negative, turned and doubled ones were all refused.
            made.size shouldBe 1
            made.single().amount shouldBe "1208.5"
            made.single().kind shouldBe "steel"
        }
    }

    @Test
    fun `a healthy site that saves late, lists later still and edits in a dialog gives no finding`() {
        outcomeOf(healthyLate).shouldBeClean()
        runBlocking { healthyLate.await().things }.single { it.id != 0 }.name shouldContain "dəyişdi"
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
