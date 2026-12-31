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

/** `build_checks` against [WorkSite] in real Chromium: nothing to say about a healthy site, a word on each planted defect. */
@Timeout(value = 8, unit = TimeUnit.MINUTES)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BuildChecksRunFunctionTest {
    private val clock = SystemHarnessClock()
    private val engine = PlaywrightBrowserEngine(clock)
    private lateinit var sessions: BrowserSessionFactory
    private val scope = CoroutineScope(Dispatchers.IO)

    /** A check waits a lot, so several run at the same time, each on a site of its own. */
    private val atOnce = Semaphore(8)
    private val started = CompletableDeferred<Unit>()

    private class Checked(
        val outcome: ActionOutcome,
        val site: WorkSite,
    )

    private val new = mapOf("page" to "/home", "button" to "#new")

    private val healthy = check(new, questions = true, fields = true)
    private val board = check(new + ("about" to "Boards"), questions = true)
    private val losesNames = check(new, WorkDefect.LOSES_NAMES)
    private val escapeSaves = check(new, WorkDefect.ESCAPE_SAVES)
    private val takesBlanks = check(new, WorkDefect.TAKES_BLANKS)
    private val trashKeeps = check(new, WorkDefect.TRASH_KEEPS)
    private val breaks = check(new, WorkDefect.MAKING_BREAKS, questions = true)
    private val breaksOnce = check(new, WorkDefect.MAKING_BREAKS_ONCE)
    private val takesAll = check(new, WorkDefect.TRASH_TAKES_ALL)
    private val atOnceMade = check(new, WorkDefect.MAKES_AT_ONCE)
    private val behindButton = check(new, WorkDefect.NAME_BEHIND_BUTTON)
    private val whileTyping = check(new, WorkDefect.SAVES_WHILE_TYPING)
    private val invites = check(new, WorkDefect.ONLY_INVITES)
    private val refuses = check(new, WorkDefect.REFUSES_NAMES)
    private val losesLinks = check(new, WorkDefect.LOSES_LINKS, fields = true)
    private val fieldEscape = check(new, WorkDefect.FIELD_ESCAPE_SAVES, fields = true)
    private val silent = check(new, WorkDefect.REFUSES_LINKS_SILENTLY, fields = true)
    private val fieldsWhileTyping = check(new, WorkDefect.FIELDS_SAVE_WHILE_TYPING, fields = true)

    private val landsOnProject = check(new, WorkDefect.LANDS_ON_PROJECT)
    private val showsOthers = check(new, WorkDefect.SHOWS_OTHERS, fields = true)
    private val trashAgain = check(new, WorkDefect.TRASH_ALL_AGAIN)
    private val blanksNamed = check(new, WorkDefect.NAMES_BLANKS_ITSELF)
    private val late = check(new, WorkDefect.SAVES_LATE)
    private val warns = check(new, WorkDefect.WARNS_WHILE_TYPING, fields = true)
    private val loud = check(new, WorkDefect.REFUSES_FIELDS_LOUDLY, fields = true)
    private val oneOnly = check(new, WorkDefect.ONE_ONLY, questions = true)
    private val counterFails = check(new, WorkDefect.COUNTER_FAILS)
    private val leadsHome = check(new, WorkDefect.TRASH_LEADS_HOME)
    private val keptBesideTrash = check(new, WorkDefect.TRASH_KEEPS_BESIDE_TRASH)
    private val onlySends = check(new, WorkDefect.ONLY_SENDS)
    private val deleteLink = check(new, WorkDefect.DELETE_LINK_OF_OTHERS)

    private val opensOnProject = check(new, WorkDefect.OPENS_ON_PROJECT)
    private val isARow = check(new, WorkDefect.IS_A_ROW)
    private val notifies = check(new, WorkDefect.NAME_BEHIND_BUTTON, WorkDefect.NAME_NOTIFIES)
    private val deleteLater = check(new, WorkDefect.DELETE_OF_OTHERS_LATER)
    private val sideFails = check(new, WorkDefect.SIDE_CALL_FAILS)
    private val sideFailsAndRefused = check(new, WorkDefect.SIDE_CALL_FAILS, WorkDefect.REFUSES_NEW)
    private val inWords = check(new, WorkDefect.REFUSES_FIELDS_IN_WORDS, fields = true)
    private val marks = check(new, WorkDefect.MARKS_LINKS_ONLY, fields = true)
    private val untitled = check(new, WorkDefect.TAKES_BLANKS, WorkDefect.BLANKS_ARE_UNTITLED)
    private val namesLater = check(new, WorkDefect.NAMES_LATER)
    private val covered = check(new, WorkDefect.CREATE_IS_COVERED, questions = true)
    private val rowOnTop = check(new, WorkDefect.NEW_ROW_ON_TOP)
    private val rowsByBoard = check(new, WorkDefect.ROWS_SAVED_BY_BOARD, fields = true)
    private val trashNamesOthers = check(new, WorkDefect.TRASH_NAMES_OTHERS)
    private val notifyingForm = check(new, WorkDefect.NAME_IN_NOTIFYING_FORM)
    private val refusesTrash = check(new, WorkDefect.REFUSES_TRASH_IN_WORDS)
    private val drawsLate = check(new, WorkDefect.DRAWS_ROW_LATE)
    private val nameElsewhere = check(new, WorkDefect.NAME_SENT_ELSEWHERE)
    private val lateAndLocked = check(new, WorkDefect.SAVES_LATE, WorkDefect.LOCKS_WHILE_TYPING)
    private val publishedLater = check(new, WorkDefect.NAME_PUBLISHED_LATER)
    private val wholeBoard = check(new, WorkDefect.SENDS_WHOLE_BOARD, WorkDefect.ROWS_SAVED_BY_BOARD, fields = true)
    private val landsOnList = check(new, WorkDefect.LANDS_ON_LIST)
    private val ownPage = check(new, WorkDefect.NEW_ON_OWN_PAGE)
    private val pageOfOthers = check(new, WorkDefect.NEW_ON_PAGE_OF_OTHERS)
    private val membersFirst = check(new, WorkDefect.MEMBERS_FIRST)
    private val unheaded = check(new, WorkDefect.CUSTOMERS_UNHEADED)
    private val overTemplates = check(new, WorkDefect.CUSTOMERS_OVER_TEMPLATES)
    private val byRoute = check(new, WorkDefect.CUSTOMERS_OVER_TEMPLATES, WorkDefect.DIALOG_BY_ROUTE)
    private val channelPage = check(new, WorkDefect.CHANNEL_PAGE)
    private val groupForm = check(new, WorkDefect.GROUP_FORM)
    private val goesAway = check(new, WorkDefect.BOX_GOES_AWAY, fields = true)
    private val slowly = check(new, WorkDefect.SIDE_CALL_FAILS, WorkDefect.MAKES_SLOWLY)
    private val questionStays = check(new, WorkDefect.QUESTION_WARNS, WorkDefect.QUESTION_STAYS)
    private val refusesAfterQuestion = check(new, WorkDefect.QUESTION_WARNS, WorkDefect.REFUSES_TRASH_IN_WORDS)
    private val refusesInDialog =
        check(new, WorkDefect.QUESTION_WARNS, WorkDefect.REFUSES_TRASH_IN_WORDS, WorkDefect.REFUSES_IN_DIALOG)
    private val refusesAfterWarning =
        check(new, WorkDefect.QUESTION_WARNS, WorkDefect.WARNS_ON_PAGE, WorkDefect.REFUSES_TRASH_IN_WORDS)
    private val underDetails = check(new, WorkDefect.GROUP_FORM, WorkDefect.NAME_UNDER_DETAILS)
    private val meetingsBelow = check(new, WorkDefect.NEW_ON_OWN_PAGE, WorkDefect.MEETINGS_BELOW)
    private val oneTitle = check(new, WorkDefect.CHANNEL_PAGE, WorkDefect.ONE_TITLE)
    private val oneTitleAndDetails =
        check(new, WorkDefect.CHANNEL_PAGE, WorkDefect.ONE_TITLE, WorkDefect.NAME_UNDER_DETAILS)
    private val warnsOnPage =
        check(new, WorkDefect.QUESTION_WARNS, WorkDefect.QUESTION_STAYS, WorkDefect.WARNS_ON_PAGE)
    private val isBlank = check(new, WorkDefect.TRASH_IS_BLANK)
    private val breaksAfterEscape = check(new, WorkDefect.BREAKS_AFTER_ESCAPE)
    private val groups = check(new, WorkDefect.MAKES_GROUPS)
    private val drawnAnew = check(new, WorkDefect.BOX_DRAWN_ANEW, fields = true)
    private val refusesBriefly = check(new, WorkDefect.REFUSES_TRASH_IN_WORDS, WorkDefect.REFUSES_TRASH_BRIEFLY)
    private val refusesAtOnce =
        check(new, WorkDefect.REFUSES_TRASH_IN_WORDS, WorkDefect.REFUSES_TRASH_BRIEFLY, WorkDefect.DELETES_AT_ONCE)
    private val blanksBehind = check(new, WorkDefect.TAKES_BLANKS, WorkDefect.NAME_BEHIND_BUTTON)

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
        vararg defects: WorkDefect,
        questions: Boolean = false,
        fields: Boolean = false,
    ): Deferred<Checked> =
        scope.async {
            started.await()
            atOnce.withPermit {
                WorkSite(*defects, questions = questions, fields = fields).use { site ->
                    val session = sessions.open(SessionOptions("tester", URI(site.address), defaultTimeout = 5.seconds))
                    try {
                        Checked(run(session, args), site)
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
        val registry =
            RunFunctions.standard(
                FakeTargetOracle(),
                FakeVerification(),
                InMemoryEvidence(),
                InMemoryArtifactStore(),
                clock,
                SequentialIdGenerator(),
            )
        val runtime = AgentTestData.runtime(session, siteHosts = setOf("127.0.0.1"))
        return registry.find("build_checks", runtime.target)!!.execute(runtime, args, AgentTestData.step())
    }

    /** What came out; what others have on the site and who is in it are never touched. */
    private fun outcomeOf(check: Deferred<Checked>): Checked =
        runBlocking { check.await() }.also { (_, site) ->
            withClue(site.writes) {
                site.things.filter { it.id == 1 }.map { it.name to it.thrownAway } shouldBe
                    listOf("Somebody's board" to false, "Somebody's question" to false)
                site.invited.get() shouldBe 0
                site.othersChanged.get() shouldBe 0
            }
        }

    private operator fun Checked.component1() = outcome

    private operator fun Checked.component2() = site

    private fun ActionOutcome.shouldTell(
        reason: FailureReason,
        problems: Int,
        vararg words: String,
    ) {
        withClue(summary) {
            status shouldBe ActionStatus.FAILED
            failureReason shouldBe reason
            for (word in words) summary shouldContain word
            summary shouldContain "$problems problem(s)"
        }
    }

    private fun ActionOutcome.shouldBeClean() {
        withClue(summary) {
            status shouldBe ActionStatus.SUCCEEDED
            summary shouldNotContain "could not judge"
        }
    }

    @Test
    fun `on a healthy site a board and a question are built, renamed and thrown away without a finding`() {
        val (outcome, site) = outcomeOf(healthy)
        outcome.shouldBeClean()
        outcome.summary shouldContain
            "Not tried: 'Contact e-mail' of Question (what is written there may reach somebody), " +
            "'Contact e-mail' of Board (what is written there may reach somebody)."
        withClue(site.writes) {
            site.things.filter { it.id > 1 }.map { it.kind to it.thrownAway } shouldBe listOf("question" to true, "board" to true)
        }
    }

    @Test
    fun `the kind the owner asked about is built first`() {
        outcomeOf(board)
            .site.things
            .first { it.id > 1 }
            .kind shouldBe "board"
    }

    @Test
    fun `a new name the site answers and does not keep is told`() =
        outcomeOf(losesNames).outcome.shouldTell(FailureReason.EDIT_LOST, 1, "as if it had saved a new name for Board", "shows the old one")

    @Test
    fun `a name left with Escape and saved is told`() =
        outcomeOf(escapeSaves).outcome.shouldTell(FailureReason.RECORD_WRONG, 1, "left with Escape was saved")

    @Test
    fun `blanks kept as a name are told where the form for a new one takes none, and the name is put back`() {
        val (outcome, site) = outcomeOf(takesBlanks)
        outcome.shouldTell(FailureReason.RULE_BROKEN, 1, "nothing but blanks as the name of Board")
        site.things.map { it.name } shouldNotContain "   "
    }

    @Test
    fun `a thing that stays after it was thrown away is told`() =
        outcomeOf(trashKeeps).outcome.shouldTell(FailureReason.RECORD_WRONG, 1, "took the deletion of Board", "still shows it")

    @Test
    fun `an error of the site is told only when it comes again`() {
        outcomeOf(breaks).outcome.shouldTell(FailureReason.UNHEALTHY_PAGE, 2, "making 'Board' broke the site twice", "500")
        outcomeOf(breaksOnce).outcome.shouldBeClean()
    }

    @Test
    fun `nothing is thrown away when more than the thing itself would go`() {
        val (outcome, site) = outcomeOf(takesAll)
        outcome.shouldBeClean()
        outcome.summary shouldContain "it was not sure that only it would go"
        site.things.none { it.thrownAway } shouldBe true
    }

    @Test
    fun `a thing made at once is named, found in the list and used`() {
        val (outcome, site) = outcomeOf(atOnceMade)
        outcome.shouldBeClean()
        site.things.single { it.id > 1 }.thrownAway shouldBe true
    }

    @Test
    fun `a name behind a button of the menu is changed too`() {
        outcomeOf(behindButton).outcome.shouldBeClean()
        outcomeOf(behindButton).outcome.summary shouldNotContain "renaming"
    }

    @Test
    fun `Escape has nothing to take back where a name is kept while it is typed`() = outcomeOf(whileTyping).outcome.shouldBeClean()

    @Test
    fun `a name the site refuses is not called lost`() {
        outcomeOf(refuses).outcome.shouldBeClean()
        outcomeOf(refuses).outcome.summary shouldContain "renaming Board"
    }

    @Test
    fun `the fields of a thing are filled in, except one that asks how to reach somebody`() {
        val made = outcomeOf(healthy).site.things.filter { it.id > 1 }
        for (thing in made) {
            withClue(thing.fields) {
                thing.fields.getValue("Website") shouldContain ".example.com"
                thing.fields["Budget"] shouldBe "417"
                thing.fields.getValue("Remark") shouldContain "sahə"
                thing.fields["Contact e-mail"] shouldBe ""
            }
        }
    }

    @Test
    fun `a value that is shown and gone once the page is opened again is told`() =
        outcomeOf(losesLinks).outcome.shouldTell(FailureReason.EDIT_LOST, 1, "typed into 'Website' of Board was shown there and is gone")

    @Test
    fun `an amount left with Escape and saved is told`() =
        outcomeOf(fieldEscape).outcome.shouldTell(FailureReason.RECORD_WRONG, 1, "'538' typed into 'Budget' of Board and left with Escape")

    @Test
    fun `a link refused without a word is told`() =
        outcomeOf(silent).outcome.shouldTell(FailureReason.UNEXPECTED_RESULT, 1, "'Website' of Board did not take", "no word on the page")

    @Test
    fun `Escape has nothing to take back in a field that keeps what is typed while it is typed`() =
        outcomeOf(fieldsWhileTyping).outcome.shouldBeClean()

    @Test
    fun `the project a new board is listed in is not taken for the board`() {
        val (outcome, site) = outcomeOf(landsOnProject)
        outcome.summary shouldContain "no page about it alone was found"
        outcome.summary shouldContain "could not judge"
        site.writes.none { "project" in it } shouldBe true
    }

    @Test
    fun `what belongs to others on a page of one's own is not filled in, and no comment is left`() {
        val (outcome, site) = outcomeOf(showsOthers)
        outcome.shouldBeClean()
        site.things.single { it.id > 1 }.fields["Budget"] shouldBe "417"
        outcome.summary shouldContain "'Acme Ltd' of Board (it was not sure that only it would change)"
    }

    @Test
    fun `a request that was held back does not go out once the trial is over`() {
        val (outcome, site) = outcomeOf(trashAgain)
        outcome.summary shouldContain "it was not sure that only it would go"
        withClue(site.writes) { site.writes.none { it.startsWith("DELETE") } shouldBe true }
    }

    @Test
    fun `a name the site gives by itself in place of blanks is no finding`() = outcomeOf(blanksNamed).outcome.shouldBeClean()

    @Test
    fun `a name kept a while after the last key is no fault of Escape`() = outcomeOf(late).outcome.shouldBeClean()

    @Test
    fun `a word about a wrong link that comes while it is typed is a word`() = outcomeOf(warns).outcome.shouldBeClean()

    @Test
    fun `a value the site refuses is not called lost, though it is shown for a while`() {
        outcomeOf(loud).outcome.shouldBeClean()
        outcomeOf(loud).outcome.summary shouldContain "it was not sure that the site had taken it"
    }

    @Test
    fun `what was found on the first thing is told although the button is gone for the second`() =
        outcomeOf(
            oneOnly,
        ).outcome.shouldTell(FailureReason.EDIT_LOST, 1, "as if it had saved a new name for Question", "Not tried", "the rest")

    @Test
    fun `a counter of visits that fails is not the site breaking on a new thing`() = outcomeOf(counterFails).outcome.shouldBeClean()

    @Test
    fun `a page that leads home when its thing is gone does not show it as before`() {
        val (outcome, site) = outcomeOf(leadsHome)
        outcome.shouldBeClean()
        site.things.single { it.id > 1 }.thrownAway shouldBe true
    }

    @Test
    fun `a menu with a trash in it does not hide that a thing stays`() =
        outcomeOf(keptBesideTrash).outcome.shouldTell(FailureReason.RECORD_WRONG, 1, "took the deletion of Board")

    @Test
    fun `a form that only sends is left alone`() {
        val (outcome, site) = outcomeOf(onlySends)
        outcome.summary shouldContain "may do more than keep it"
        site.writes shouldBe emptyList()
    }

    @Test
    fun `a deletion by a link is not tried, as nothing holds a link back`() {
        val (outcome, _) = outcomeOf(deleteLink)
        outcome.shouldBeClean()
        outcome.summary shouldContain "its page offers no way"
    }

    @Test
    fun `a project a new board is opened on, or is a row of, is not taken for the board`() {
        for (check in listOf(opensOnProject, isARow, landsOnList)) {
            val (outcome, site) = outcomeOf(check)
            outcome.summary shouldContain "no page about it alone was found"
            site.writes.filterNot { it == "POST /api/board" } shouldBe emptyList()
        }
    }

    @Test
    fun `a name is left as it is where keeping it may tell others`() {
        val (outcome, site) = outcomeOf(notifies)
        outcome.shouldBeClean()
        outcome.summary shouldContain "beside its name stands 'Save and notify'"
        site.things.single { it.id > 1 }.thrownAway shouldBe true
    }

    @Test
    fun `a deletion that was not tried is not pressed when it comes up later`() {
        val (outcome, _) = outcomeOf(deleteLater)
        outcome.shouldBeClean()
        outcome.summary shouldContain "offered another way than before"
    }

    @Test
    fun `another request that fails first is not the answer to the new thing`() {
        val (outcome, site) = outcomeOf(sideFails)
        outcome.shouldBeClean()
        site.things.single { it.id > 1 }.thrownAway shouldBe true
        outcomeOf(sideFailsAndRefused).outcome.summary shouldContain "nothing was saved"
        outcomeOf(sideFailsAndRefused).outcome.summary shouldContain "could not judge"
    }

    @Test
    fun `a value the site calls wrong, or only marks as wrong, is no finding`() {
        outcomeOf(inWords).outcome.shouldBeClean()
        outcomeOf(marks).outcome.shouldBeClean()
    }

    @Test
    fun `a site that has a word for a missing name may take blanks`() = outcomeOf(untitled).outcome.shouldBeClean()

    @Test
    fun `a name taken for later is not called lost`() {
        outcomeOf(namesLater).outcome.shouldBeClean()
        outcomeOf(namesLater).outcome.summary shouldContain "Not tried"
    }

    @Test
    fun `a button that cannot be pressed ends one thing and not the check`() {
        val (outcome, site) = outcomeOf(covered)
        outcome.shouldBeClean()
        outcome.summary shouldContain "'Board' ("
        site.things.filter { it.id > 1 }.map { it.kind to it.thrownAway } shouldBe listOf("question" to true)
    }

    @Test
    fun `a new row above those of others is not told from them, so nothing is typed`() {
        val (outcome, site) = outcomeOf(rowOnTop)
        outcome.summary shouldContain "could not judge"
        site.writes shouldBe emptyList()
    }

    @Test
    fun `a record of others is not changed through the address of one's own thing, nor deleted`() {
        for (check in listOf(rowsByBoard, wholeBoard)) {
            val (outcome, site) = outcomeOf(check)
            outcome.shouldBeClean()
            outcome.summary shouldContain "'Acme Ltd' of Board (it was not sure that only it would change)"
            site.things.single { it.id > 1 }.fields["Budget"] shouldBe "417"
        }
        outcomeOf(trashNamesOthers).outcome.summary shouldContain "it was not sure that only it would go"
    }

    @Test
    fun `a form that tells others is not sent although it stood there from the start`() {
        val (outcome, _) = outcomeOf(notifyingForm)
        outcome.shouldBeClean()
        outcome.summary shouldContain "beside its name stands 'Save and notify'"
    }

    @Test
    fun `a deletion the site calls impossible is no finding`() {
        outcomeOf(refusesTrash).outcome.shouldBeClean()
        outcomeOf(refusesTrash).outcome.summary shouldContain "the page says that something is wrong"
    }

    @Test
    fun `what is drawn above the name later is not typed into`() = outcomeOf(drawsLate).outcome.shouldBeClean()

    @Test
    fun `a name lost to blanks is given back, so the thing can be used and thrown away`() {
        outcomeOf(blanksBehind).outcome.shouldTell(FailureReason.RULE_BROKEN, 1, "nothing but blanks")
        for (check in listOf(blanksBehind, blanksNamed, untitled)) {
            val (_, site) = outcomeOf(check)
            withClue(site.writes) { site.things.single { it.id > 1 }.thrownAway shouldBe true }
        }
    }

    @Test
    fun `a name that was kept in the browser is not called lost`() {
        for (check in listOf(nameElsewhere, publishedLater)) {
            outcomeOf(check).outcome.shouldBeClean()
            outcomeOf(check).outcome.summary shouldContain "a request of the page was held back"
        }
    }

    @Test
    fun `an answer to something else does not end the wait for the name`() {
        outcomeOf(lateAndLocked).outcome.shouldBeClean()
        outcomeOf(lateAndLocked).outcome.summary shouldNotContain "renaming"
    }

    @Test
    fun `on another page only what says that it keeps the new thing is pressed`() {
        for (check in listOf(ownPage, meetingsBelow)) {
            outcomeOf(check).outcome.shouldBeClean()
            outcomeOf(check)
                .site.things
                .single { it.id > 1 }
                .thrownAway shouldBe true
        }
        outcomeOf(pageOfOthers).outcome.summary shouldContain "could not judge"
        outcomeOf(pageOfOthers).site.writes shouldBe emptyList()
    }

    @Test
    fun `nobody is chosen or brought together for a new thing`() {
        for (check in listOf(
            membersFirst,
            unheaded,
            overTemplates,
            byRoute,
            groups,
            groupForm,
            underDetails,
            channelPage,
            oneTitle,
            oneTitleAndDetails,
        )) {
            outcomeOf(check).outcome.summary shouldContain "could not judge"
            outcomeOf(check).site.writes shouldBe emptyList()
        }
    }

    @Test
    fun `a box that is drawn anew while it is typed into is filled in like any other`() {
        outcomeOf(drawnAnew).outcome.shouldBeClean()
        outcomeOf(drawnAnew)
            .site.things
            .single { it.id > 1 }
            .fields
            .getValue("Website") shouldContain "http"
    }

    @Test
    fun `a word of refusal that goes again after a moment was said`() {
        for (check in listOf(refusesBriefly, refusesAtOnce, refusesAfterQuestion, refusesAfterWarning, refusesInDialog)) {
            outcomeOf(check).outcome.shouldBeClean()
            outcomeOf(check).outcome.summary shouldContain "the page says that something is wrong"
        }
    }

    @Test
    fun `what a question says before a deletion is no refusal of it`() {
        for (check in listOf(questionStays, warnsOnPage)) {
            outcomeOf(check).outcome.shouldBeClean()
            outcomeOf(check).outcome.summary shouldNotContain "deleting"
        }
    }

    @Test
    fun `what could not be judged is named`() {
        outcomeOf(goesAway).outcome.shouldBeClean()
        outcomeOf(goesAway).outcome.summary shouldContain "'Website' of Board (it was not sure that only it would change)"
        outcomeOf(isBlank).outcome.summary shouldContain "deleting Board (its page does not show it any more and does not say why)"
        outcomeOf(breaksAfterEscape).outcome.shouldBeClean()
        outcomeOf(breaksAfterEscape).outcome.summary shouldContain "Escape in the name of Board (its page did not open again as it was)"
        outcomeOf(behindButton).outcome.summary shouldContain "the fields of Board (none opened when it was pressed)"
    }

    @Test
    fun `an error beside a new thing that is still on its way is not the site breaking on it`() {
        outcomeOf(slowly).outcome.summary shouldNotContain "problem(s)"
    }

    @Test
    fun `nobody is invited`() {
        val (outcome, site) = outcomeOf(invites)
        outcome.summary shouldContain "could not judge"
        site.writes shouldBe emptyList()
    }
}
