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
import az.petek.agent.testing.ListSite
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.ClosedPageException
import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.RequestsUnknownException
import az.petek.browser.domain.SessionOptions
import az.petek.browser.infrastructure.PlaywrightBrowserEngine
import az.petek.core.time.HarnessTimestamp
import az.petek.core.time.SystemHarnessClock
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * `list_checks` with real Chromium on [ListSite]: nothing on a healthy list, and each planted defect by its own words. A
 * check waits a lot, so several run at the same time, each on a site of its own.
 */
@Execution(ExecutionMode.CONCURRENT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListChecksRunFunctionTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory

    @BeforeAll
    fun startEngine() = runBlocking<Unit> { sessions = engine.start(BrowserEngineConfig()) }

    @AfterAll
    fun stopEngine() {
        runBlocking { engine.stop() }
    }

    private fun check(
        page: String,
        checks: String = "",
        vararg defects: String,
    ): ActionOutcome = on(ListSite(), page, checks, *defects)

    private fun on(
        site: ListSite,
        page: String,
        checks: String = "",
        vararg defects: String,
        others: String = "",
    ): ActionOutcome = within(site, page, checks, *defects, others = others)!!

    private fun checkWithin(
        page: String,
        checks: String = "",
        vararg defects: String,
        around: (BrowserSession) -> BrowserSession = { it },
        within: Duration = 5.minutes,
    ): ActionOutcome? = within(ListSite(), page, checks, *defects, around = around, within = within)

    private fun within(
        site: ListSite,
        page: String,
        checks: String = "",
        vararg defects: String,
        around: (BrowserSession) -> BrowserSession = { it },
        within: Duration = 5.minutes,
        others: String = "",
        timeout: Duration = 30.minutes,
        list: String = "",
    ): ActionOutcome? =
        runBlocking {
            site.defects = defects.toSet()
            site.opened.clear()
            val session = sessions.open(SessionOptions("tester", site.baseUrl, defaultTimeout = 5.seconds))
            try {
                val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false, session = { around(session) })
                val args = mapOf("page" to page, "checks" to checks, "instead" to others, "list" to list)
                withTimeoutOrNull(within) { fixture.run("list_checks", args, timeout) }
            } finally {
                session.close()
                site.close()
            }
        }

    @Test
    fun `a list that cannot be judged gives its place to the next one that can, and the outcome says so`() {
        val site = ListSite()
        val outcome = on(site, "/plain", "counts", others = "/plain,/mail-none,/issues")

        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        outcome.judged shouldBe true
        outcome.summary shouldContain "The list of /issues does what it says: its count"
        outcome.summary shouldContain "It was looked at instead of /plain: /plain shows no list."
    }

    @Test
    fun `a page closed to testers gives its place to the next one too`() {
        val closed = { real: BrowserSession ->
            object : BrowserSession by real {
                override suspend fun navigate(pathOrUrl: String) {
                    if ("/plain" in pathOrUrl) throw ClosedPageException("/plain is closed to testers")
                    real.navigate(pathOrUrl)
                }
            }
        }
        val outcome = within(ListSite(), "/plain", "counts", around = closed, others = "/issues")!!

        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        outcome.summary shouldContain "is closed to testers"
        within(ListSite(), "/plain", "counts", around = closed)!!.judged shouldBe false
        // Nothing was opened, so the checks of the step would look at the page of the one before.
        val none = within(ListSite(), "/plain", "counts", around = closed, others = "/plain?all=1")!!
        withClue(none.summary) { none.failureReason shouldBe FailureReason.BROWSER_ERROR }
    }

    @Test
    fun `a browser that was replaced as the list opened does not end its checks`() {
        val replaced = { real: BrowserSession ->
            object : BrowserSession by real {
                override suspend fun mutations(since: HarnessTimestamp): List<ObservedMutation> =
                    throw RequestsUnknownException("the browser was opened again meanwhile", real.mutations(since))
            }
        }
        val outcome = within(ListSite(), "/issues", "counts", around = replaced)!!

        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        outcome.judged shouldBe true
    }

    @Test
    fun `a defect of the list looked at instead fails the step, and a list that can be judged is not left`() {
        val broken = on(ListSite(), "/plain", "counts,paging", "wrong total", others = "/issues")
        val kept = on(ListSite(), "/issues", "counts", others = "/plain")

        withClue(broken.summary) { broken.status shouldBe ActionStatus.FAILED }
        broken.summary shouldContain "The list of /issues, seen twice each: "
        // The reports read what follows a problem as a part of it.
        broken.summary shouldNotContain "instead"
        kept.summary shouldNotContain "instead"
    }

    @Test
    fun `a bot check before another list ends the step as one, and nothing more is opened behind it`() {
        val opened = CopyOnWriteArrayList<String>()
        val guarded: (BrowserSession) -> BrowserSession = { real ->
            object : BrowserSession by real {
                override suspend fun navigate(pathOrUrl: String) {
                    opened += pathOrUrl
                    if ("guarded" in pathOrUrl) throw RunFailure(FailureReason.BOT_CHECK, "a bot check stays")
                    real.navigate(pathOrUrl)
                }
            }
        }
        val outcome = within(ListSite(), "/plain", "counts", around = guarded, others = "/guarded,/issues")!!

        outcome.failureReason shouldBe FailureReason.BOT_CHECK
        opened.none { "issues" in it } shouldBe true
    }

    @Test
    fun `what was found before a bot check stays is told, and alone`() {
        val opened =
            java.util.concurrent.atomic
                .AtomicInteger()

        fun guarded(after: Int): (BrowserSession) -> BrowserSession =
            { real ->
                object : BrowserSession by real {
                    override suspend fun navigate(pathOrUrl: String) {
                        if (opened.incrementAndGet() > after) throw RunFailure(FailureReason.BOT_CHECK, "a bot check stays")
                        real.navigate(pathOrUrl)
                    }
                }
            }
        val alone = on(ListSite(), "/issues", "counts,paging", "wrong total")
        val whole = within(ListSite(), "/issues", "counts,paging", "wrong total", around = guarded(Int.MAX_VALUE))!!
        val openings = opened.getAndSet(0)
        val cut = within(ListSite(), "/issues", "counts,paging,search,state", "wrong total", around = guarded(openings))!!
        opened.set(0)
        val before = within(ListSite(), "/issues", "counts", "wrong total", around = guarded(1))!!

        whole.summary shouldBe alone.summary
        cut.failureReason shouldBe FailureReason.RULE_BROKEN
        cut.summary shouldBe alone.summary
        before.failureReason shouldBe FailureReason.BOT_CHECK
    }

    @Test
    fun `a trial that cannot go on does not end those after it`() {
        val stuck: (BrowserSession) -> BrowserSession = { real ->
            object : BrowserSession by real {
                override suspend fun goBack(): Boolean = false
            }
        }
        val outcome =
            within(ListSite(), "/notes", "state,paging", "blank past the end", around = stuck)!!

        outcome.summary shouldContain "page 999 of it is blank"
    }

    @Test
    fun `an address that a browser reads as another site is no page of this one`() {
        for (address in listOf("//other.test/x", "/\\other.test/x", "/\t/other.test/x")) {
            on(ListSite(), address).failureReason shouldBe FailureReason.MISSING_PREREQUISITE
            on(ListSite(), "/plain", "counts", others = address).summary shouldBe "could not judge the list: /plain shows no list."
        }
    }

    @Test
    fun `another list that does not open is passed over, and none is begun without time for it`() {
        val broken: (BrowserSession) -> BrowserSession = { real ->
            object : BrowserSession by real {
                override suspend fun navigate(pathOrUrl: String) {
                    if ("broken" in pathOrUrl) throw BrowserActionException("the connection was reset")
                    real.navigate(pathOrUrl)
                }
            }
        }
        val passed = within(ListSite(), "/plain", "counts", around = broken, others = "/broken,/issues")!!
        val late = within(ListSite(), "/plain", "counts", others = "/issues", timeout = 90.seconds)!!

        passed.summary shouldContain "/broken could not be worked with"
        passed.judged shouldBe true
        late.summary shouldBe "could not judge the list: /plain shows no list."
    }

    @Test
    fun `when none of the lists can be judged each says why`() {
        val outcome = on(ListSite(), "/plain", "counts", others = "/plain?second=1")

        outcome.judged shouldBe false
        outcome.summary shouldContain "/plain shows no list. /plain?second=1 shows no list."
    }

    @Test
    fun `a healthy list made on the server has nothing wrong, and everything about it is judged`() {
        val site = ListSite()
        val outcome = on(site, "/issues")

        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        for (judged in listOf(
            "its count",
            "the filter 'Open'",
            "the counters",
            "taking a filter back",
            "the filter 'Open' after a reload",
            "after going back",
            "sorting by 'Title'",
            "sorting by 'Cost'",
            "sorting by 'Created'",
            "its pages",
            "page 2 after a reload",
            "the search",
        )) {
            outcome.summary shouldContain judged
        }
        site.writes.get() shouldBe 0
    }

    @Test
    fun `a healthy list made in the browser has nothing wrong`() {
        val outcome = check("/app")

        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        for (judged in listOf(
            "the filter 'Open'",
            "'Newest first'",
            "'Title Z-A'",
            "sorting by 'Title'",
            "sorting by 'Cost'",
            "the search",
        )) {
            outcome.summary shouldContain judged
        }
    }

    @Test
    fun `healthy cards with a sponsored one on top have nothing wrong`() {
        val outcome = check("/shop")

        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        for (judged in listOf("the filter 'Tea'", "taking a filter back", "'Price: low to high'", "'Newest'", "after going back")) {
            outcome.summary shouldContain judged
        }
    }

    @Test
    fun `a healthy list whose sortings are links of a closed menu has nothing wrong`() {
        val outcome = check("/notes")

        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        for (judged in listOf(
            "'Name'",
            "'Reverse alphabetically'",
            "'Earliest due date'",
            "a search in a chosen list",
            "a choice after another",
            "a page after the last",
        )) {
            outcome.summary shouldContain judged
        }
    }

    @Test
    fun `a search that takes every sign for a gap is no search that takes a percent sign for anything`() {
        val outcome = check("/notes", "search", "splits on signs")
        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
    }

    @ParameterizedTest(name = "{1} on /notes")
    @CsvSource(
        delimiter = '|',
        textBlock = """
            sort   | name goes backwards    | sorted by 'Name' it shows
            sort   | undated first          | begins with rows that have no date
            state  | search forgets sorting | a search forgets
            state  | sorting forgets search | forgets the search for
            state  | filter forgets search  | forgets the search for
            state  | search forgets author  | a search forgets 'Author:
            state  | sorting forgets tag    | forgets 'wood'
            state  | a kind stays           | choosing 'Small' and then 'All kinds' again leaves out
            state  | choice hides what is searched | with 'Small' chosen leaves out 1 of the
            state  | search turns the order | chosen turns the order of the
            state  | remembers the last word | leaves
            search | percent finds all      | rows without that sign
            search | accents keep case      | searching for 'FAÇADE' shows 0 rows, for 'façade' 1
            paging | blank past the end     | page 999 of it is blank""",
    )
    fun `what a list's address forgets, or a sorting nobody expects, is for a person to look at`(
        checks: String,
        defect: String,
        said: String,
    ) {
        val outcome = check("/notes", checks, defect)

        outcome.summary shouldContain said
        outcome.failureReason shouldBe FailureReason.UNEXPECTED_RESULT
    }

    @Test
    fun `what the address of an empty list forgets is told, and an empty list that forgets nothing is fine`() {
        val healthy = check("/notes", "", "nothing in it")
        withClue(healthy.summary) { healthy.status shouldBe ActionStatus.SUCCEEDED }
        healthy.summary shouldContain "a search in a chosen list"

        val outcome = check("/notes", "", "nothing in it", "search forgets author", "sorting forgets search")
        outcome.summary shouldContain "a search forgets 'Author:"
        outcome.summary shouldContain "forgets the search for"
    }

    @Test
    fun `a list of one thing is searched for a second word, so the way back between two searches is judged there too`() {
        val healthy = check("/notes", "state", "one thing only")
        withClue(healthy.summary) { healthy.status shouldBe ActionStatus.SUCCEEDED }
        healthy.summary shouldContain "the search field after going back"

        val outcome = check("/notes", "state", "one thing only", "remembers the last word")
        outcome.summary shouldContain "leaves 'petek' in the search field"
        outcome.failureReason shouldBe FailureReason.UNEXPECTED_RESULT
    }

    @Test
    fun `a field the browser itself fills with what was typed last, or that stays empty, is no fault of the page`() {
        val fills = "browser fills the field"
        for ((page, kind) in listOf("/notes" to fills, "/marks" to fills, "/marks" to "empties the field")) {
            val outcome = check(page, "state", kind)
            withClue("$page, $kind: ${outcome.summary}") { outcome.status shouldNotBe ActionStatus.FAILED }
            // Nobody can tell the browser's own doing from a page that forgot its field, so it is not called right either.
            outcome.summary shouldNotContain "the search field after going back"
        }
    }

    @Test
    fun `a page after the last that says in unforeseen words that nothing is there is not judged`() {
        for (kind in listOf("says it in the past", "counts its rows", "counts apart")) {
            val outcome = check("/notes", "paging", kind, "blank past the end".takeIf { "counts" in kind }.orEmpty())
            withClue(outcome.summary) { outcome.status shouldNotBe ActionStatus.FAILED }
            outcome.summary shouldNotContain "after the last"
        }
        check("/notes", "paging").summary shouldContain "a page after the last"
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["looks another way", "a long row of numbers"])
    fun `a blank page after the last is told whatever else changes or stands on the page`(kind: String) {
        check("/notes", "paging", "blank past the end", kind).summary shouldContain "page 999 of it is blank"
    }

    @Test
    fun `a page with a search and no list that can be read is asked for the way back only`() {
        val outcome = check("/marks", "", "remembers the last word")
        outcome.summary shouldContain "going back from the search for 'tester' to the one for 'petek' leaves 'tester' in the search field"
        outcome.failureReason shouldBe FailureReason.UNEXPECTED_RESULT

        outcome.summary shouldContain "no list could be read"

        val healthy = check("/marks")
        healthy.judged shouldBe false
        healthy.summary shouldContain "shows no list that can be read; only the search field after going back was looked at"

        val asked = check("/marks", "sort,search")
        asked.summary shouldContain "shows no list"
        asked.judged shouldBe false
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["search leads elsewhere", "no search in so many words"])
    fun `without a list only a search that opens the same page again is typed into`(kind: String) {
        val site = ListSite()
        val outcome = on(site, "/marks", "", "remembers the last word", kind)

        outcome.judged shouldBe false
        site.typed.toList() shouldBe emptyList()
    }

    @Test
    fun `the search of a list is asked when a script sends it, and not when it asks another site`() {
        for (kind in listOf("search by script", "a form without an address")) {
            val outcome = check("/notes", "search,state", kind)
            withClue("$kind: ${outcome.summary}") { outcome.status shouldBe ActionStatus.SUCCEEDED }
            outcome.summary shouldContain "the search field after going back"
        }
        for (kind in listOf("search leads elsewhere", "a button leads elsewhere")) {
            val site = ListSite()
            withClue(kind) {
                on(site, "/notes", "search,state", kind).summary shouldNotContain "the search"
                site.typed.toList() shouldBe emptyList()
            }
        }
    }

    @Test
    fun `where only a search can be asked, a right one leads on to another list and a wrong one stands alone`() {
        val healthy = on(ListSite(), "/marks", "", others = "/notes")
        withClue(healthy.summary) { healthy.status shouldBe ActionStatus.SUCCEEDED }
        healthy.summary shouldContain "The list of /notes does what it says"
        healthy.summary shouldContain "instead of /marks: /marks shows no list that can be read"

        val broken = on(ListSite(), "/marks", "", "remembers the last word", others = "/notes")
        broken.failureReason shouldBe FailureReason.UNEXPECTED_RESULT
        broken.summary shouldContain "The search of /marks"
        broken.summary shouldNotContain "/notes"
    }

    @Test
    fun `a list that was named and is not there is not judged by another search`() {
        val outcome = within(ListSite(), "/marks", "", "remembers the last word", list = "#orders")!!

        outcome.judged shouldBe false
        outcome.summary shouldContain "shows no list"
    }

    @Test
    fun `a word every row says, such as the place it is in, is not what a row is searched by`() {
        val outcome = check("/issues", "search", "place first")
        withClue(outcome.summary) { outcome.status shouldNotBe ActionStatus.FAILED }
    }

    @Test
    fun `a search over another column than the first finds the row, so it is no miss`() {
        val outcome = check("/issues", "search", "search by owner")
        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
    }

    @ParameterizedTest(name = "{2} on {0}")
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '`',
        textBlock = """
            /issues | sort   | numbers as words    | sorted by 'Cost' (descending, as the page says) it shows
            /issues | sort   | never descending    | sorted by 'Title' (descending, as the page says) it shows
            /app    | sort   | sorts nothing       | sorted by 'Cost' it shows
            /app    | sort   | newest is oldest    | sorted by 'Newest first' it shows
            /app    | sort   | sorting loses a row | it leaves out 1 of its 23 rows
            /shop   | sort   | prices as words     | sorted by 'Price: low to high' it shows
            /issues | filter | filter keeps others | it still shows
            /issues | filter | filter loses rows   | 'Closed'
            /issues | filter | wrong counter       | 'Closed' promises
            /app    | filter | count stays         | says "23 results", but shows
            /app    | filter | filter needs all    | chosen and taken back it shows
            /issues | counts | wrong total         | but its pages have 23 rows together
            /issues | paging | page overlaps       | again, which was on page 1
            /issues | paging | same page           | shows the same 7 rows as page 1
            /issues | paging | previous stays      | back to the page before shows other rows
            /shop   | filter | address is not read | but after a reload it shows other rows""",
    )
    fun `a planted defect is found`(
        page: String,
        check: String,
        defect: String,
        said: String,
    ) {
        val checks = mapOf("counts" to "counts,paging", "filter" to "filter,state").getOrDefault(check, check)
        val outcome = check(page, checks, defect)

        outcome.summary shouldContain said
        outcome.status shouldBe ActionStatus.FAILED
    }

    @Test
    fun `a search that misses a shown row, or depends on capitals, is for a person to look at`() {
        val missed = check("/issues", "search", "search misses")
        missed.summary shouldContain "does not find"
        missed.failureReason shouldBe FailureReason.UNEXPECTED_RESULT

        check("/app", "search", "one as many").summary shouldContain "for one row it counts one thing in the plural: \"1 results\""

        val capitals = check("/issues", "search", "search by case")
        capitals.summary shouldContain "searching for"
        capitals.failureReason shouldBe FailureReason.UNEXPECTED_RESULT
    }

    @Test
    fun `a search is sent by the button whose title says so`() {
        check("/issues", "search", "search misses", "several buttons").summary shouldContain "does not find"
    }

    @Test
    fun `a search that knows titles only misses nothing when it does not find an owner`() {
        val outcome = check("/issues", "search", "owner first")

        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
    }

    @Test
    fun `a list that differs between two loads, or a page without one, is not judged`() {
        val live = check("/issues", "", "live list")
        live.summary shouldContain "not the same on two loads"
        live.judged shouldBe false

        val plain = check("/plain")
        plain.summary shouldContain "shows no list"
        plain.judged shouldBe false
    }

    @Test
    fun `nothing that writes gets out, and what needed it is not judged`() {
        val app = ListSite()
        val saving = on(app, "/app", "filter", "saves the filter")
        withClue(saving.summary) { saving.status shouldBe ActionStatus.SUCCEEDED }
        saving.summary shouldNotContain "'Open'"
        app.writes.get() shouldBe 0

        val admin = ListSite()
        on(admin, "/admin").status shouldBe ActionStatus.SUCCEEDED
        admin.writes.get() shouldBe 0
    }

    @Test
    fun `an unknown check or a missing page is told`() {
        check("/issues", "colour").summary shouldContain "list_checks knows counts, sort, filter, search, paging, state, not colour"
        check("issues").failureReason shouldBe FailureReason.MISSING_PREREQUISITE
    }

    @Test
    fun `a link that deletes, edits or empties is never pressed, whatever stands beside it`() {
        val site = ListSite()
        val outcome = on(site, "/mail")

        site.deeds.toList() shouldBe emptyList()
        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        outcome.summary shouldContain "the filter 'Waiting' after a reload"
        outcome.summary shouldNotContain "after going back"
        outcome.summary shouldNotContain "Empty trash"
    }

    @Test
    fun `a row is opened only by a link that is known to open it`() {
        val site = ListSite()
        val outcome = on(site, "/jobs")

        site.deeds.toList() shouldBe emptyList()
        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        outcome.summary shouldContain "the filter 'Waiting' after a reload"
        outcome.summary shouldNotContain "after going back"
    }

    @Test
    fun `a filter is sent by its own button, and by none when nobody can tell which that is`() {
        val site = ListSite()
        val outcome = on(site, "/bin")
        site.deeds.toList() shouldBe emptyList()
        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        outcome.summary shouldContain "the filter 'Waiting'"

        val unnamed = ListSite()
        val nameless = on(unnamed, "/bin", "", "nameless buttons")
        unnamed.deeds.toList() shouldBe emptyList()
        withClue(nameless.summary) { nameless.judged shouldBe false }
    }

    @Test
    fun `a visit that is counted beside a filter does not keep it from being judged`() {
        val outcome = check("/app", "filter", "counts visits")

        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        outcome.summary shouldContain "the filter 'Open'"
    }

    @Test
    fun `a list that asks for its rows where counters listen too, and stands still when held, is not judged`() {
        val outcome = check("/app", "filter", "asks for events by a post")

        withClue(outcome.summary) { outcome.judged shouldBe false }
    }

    @Test
    fun `a page with a live connection is judged without it, and what only the connection does is not`() {
        val live = check("/app", "filter", "live updates")
        withClue(live.summary) { live.status shouldBe ActionStatus.SUCCEEDED }
        live.summary shouldContain "the filter 'Open'"

        val needed = check("/app", "filter", "live updates", "filters by the socket")
        withClue(needed.summary) { needed.judged shouldBe false }
    }

    @Test
    fun `a letter that left the filter because it was opened is not missed, and under Unread none is opened`() {
        val opening = ListSite()
        val seen = on(opening, "/mail", "filter,state", "subjects open")
        withClue(seen.summary) { seen.status shouldBe ActionStatus.SUCCEEDED }
        seen.summary shouldContain "the filter 'Waiting' after going back"
        opening.opened.isEmpty() shouldBe false

        val untouched = ListSite()
        val unread = on(untouched, "/mail", "filter,state", "subjects open", "unread words")
        withClue(unread.summary) { unread.status shouldBe ActionStatus.SUCCEEDED }
        untouched.opened.toList() shouldBe emptyList()
    }

    @Test
    fun `newest is not judged by a due date`() {
        val outcome = check("/app", "sort", "due dates")

        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        outcome.summary shouldNotContain "Newest first"
    }

    @Test
    fun `a sum below the rows is no row in any alphabet, and a list that is cut off is partial`() =
        runBlocking<Unit> {
            val site = ListSite()
            val session = sessions.open(SessionOptions("tester", site.baseUrl, defaultTimeout = 5.seconds))
            try {
                session.navigate("/mail")
                val letters = session.listFacts()!!
                letters.rows.map { it.cells.first().text } shouldBe
                    listOf("Invoice for May", "Total care plan", "Lunch", "New badge", "Parking", "Roof works")
                letters.partial shouldBe false

                session.navigate("/many")
                session.listFacts()!!.partial shouldBe true
            } finally {
                session.close()
                site.close()
            }
        }

    /** Notes when writes were let out again; its reload fails when [broken]. */
    private class Watched(
        private val real: BrowserSession,
        private val broken: Boolean,
    ) : BrowserSession by real {
        val done = CopyOnWriteArrayList<String>()

        override suspend fun navigate(pathOrUrl: String) {
            done += pathOrUrl
            real.navigate(pathOrUrl)
        }

        override suspend fun reload() = if (broken) throw BrowserActionException("the page did not answer") else real.reload()

        override suspend fun releaseWrites() {
            real.releaseWrites()
            done += "released"
        }
    }

    @Test
    fun `the tester can write again when the page cannot be left by a reload`() {
        lateinit var session: Watched

        checkWithin("/app", "filter", "saves the filter", around = { Watched(it, broken = true).also { one -> session = one } })!!
            .status shouldBe ActionStatus.SUCCEEDED

        session.done.takeLast(2) shouldBe listOf("about:blank", "released")
    }

    @Test
    fun `the tester can write again when the step is cancelled`() {
        lateinit var session: Watched

        checkWithin("/issues", around = { Watched(it, broken = false).also { one -> session = one } }, within = 6.seconds) shouldBe null

        session.done.last() shouldBe "released"
    }
}
