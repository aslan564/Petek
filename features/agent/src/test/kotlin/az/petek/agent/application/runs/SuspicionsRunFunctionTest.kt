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

import az.petek.agent.application.DefaultAgentLoop
import az.petek.agent.application.PlaceholderResolver
import az.petek.agent.application.PromptBuilder
import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.AgentVariableKeys
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.JsonDecisionProtocol
import az.petek.agent.domain.RepeatedStateLoopDetector
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.ChoiceSite
import az.petek.agent.testing.PlainAnswer
import az.petek.agent.testing.PlainSite
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.SessionOptions
import az.petek.browser.infrastructure.PlaywrightBrowserEngine
import az.petek.core.testing.SequentialIdGenerator
import az.petek.core.time.SystemHarnessClock
import az.petek.llm.domain.LlmException
import az.petek.llm.domain.LlmRequest
import az.petek.llm.testing.ScriptedLlmClient
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.net.URI
import kotlin.time.Duration.Companion.seconds

/**
 * `suspicions` with real Chromium on [ChoiceSite]. The scripted model claims the same mistake on the healthy and on the broken
 * page: only code tells them apart.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Execution(ExecutionMode.CONCURRENT)
class SuspicionsRunFunctionTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory

    @BeforeAll
    fun startEngine() = runBlocking<Unit> { sessions = engine.start(BrowserEngineConfig()) }

    @AfterAll
    fun stopEngine() {
        runBlocking { engine.stop() }
    }

    private class Ran(
        val outcome: ActionOutcome,
        val requests: List<LlmRequest>,
        val steps: List<String>,
        val writes: Int,
    )

    /** Runs the model's [answers] one by one, then `done`; `<Name>` in an answer stands for the number of the element called so. */
    private fun suspecting(
        vararg answers: String,
        defects: Set<String> = emptySet(),
    ): Ran =
        runBlocking {
            ChoiceSite().use { site ->
                site.defects = defects
                on(site.baseUrl, *answers).let { Ran(it.outcome, it.requests, it.steps, site.writes.get()) }
            }
        }

    private fun on(
        site: URI,
        vararg answers: String,
        page: String = "/jobs",
        seen: (BrowserSession) -> BrowserSession = { it },
    ): Ran =
        runBlocking {
            val session = seen(sessions.open(SessionOptions("tester", site, defaultTimeout = 5.seconds)))
            var turn = 0
            val llm =
                ScriptedLlmClient { request ->
                    val page = request.messages.last().content
                    val answer = answers.getOrElse(turn++) { """{"reason":"r","tool":"done","summary":"looked"}""" }
                    json(NAMED.replace(answer) { numberOf(it.groupValues[1], page) })
                }
            try {
                val fixture =
                    RunFunctionFixture(AgentTestData.itEmployee, contractSite = false, session = {
                        session
                    }, hunter = { it.hunter(llm) }, siteHosts = setOf("127.0.0.1", "localhost"), timedBy = SystemHarnessClock())
                val outcome = fixture.run("suspicions", mapOf("page" to page))
                Ran(outcome, llm.requests, fixture.steps.map { "${it.status} ${it.action} ${it.detail}" }, 0)
            } finally {
                session.close()
            }
        }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun numberOf(
        name: String,
        page: String,
    ): String = Regex("\\[(\\d+)][^\\n]*" + Regex.escape(name)).find(page)?.groupValues?.get(1) ?: error("no element \"$name\" on\n$page")

    private fun RunFunctionFixture.hunter(llm: ScriptedLlmClient): DefaultAgentLoop {
        val protocol = JsonDecisionProtocol(suspects = true)
        return DefaultAgentLoop(
            llm = llm,
            protocol = protocol,
            loopDetectorFactory = { RepeatedStateLoopDetector() },
            recorder = evidence,
            artifacts = artifacts,
            verification = verification,
            oracle = oracle,
            prompts = PromptBuilder(protocol),
            resolver = PlaceholderResolver(),
            clock = SystemHarnessClock(),
            ids = SequentialIdGenerator(),
        )
    }

    private fun confirmedOnlyWith(
        defect: String,
        words: String,
        vararg answers: String,
    ) {
        val healthy = suspecting(*answers).outcome
        withClue(healthy.summary) {
            healthy.status shouldBe ActionStatus.SUCCEEDED
            healthy.judged shouldBe true
            healthy.summary shouldContain "None of 1 suspicions"
        }
        val broken = suspecting(*answers, defects = setOf(defect)).outcome
        withClue(broken.summary) {
            broken.status shouldBe ActionStatus.FAILED
            broken.failureReason shouldBe FailureReason.UNEXPECTED_RESULT
            broken.summary shouldContain words
        }
    }

    @Test
    fun `a choice that stays after going back is told only where it stays`() =
        confirmedOnlyWith(
            "back",
            "still shows \"Failed\" as chosen",
            """{"reason":"r","tool":"select","ref":<Status>,"option":"Failed"}""",
            """{"reason":"r","tool":"suspect","relation":"back","text":"Failed","note":"stays after back"}""",
        )

    @Test
    fun `a choice in the address that a reload loses is told`() =
        confirmedOnlyWith(
            "reload",
            "does not show \"Failed\" any more",
            """{"reason":"r","tool":"select","ref":<Status>,"option":"Failed"}""",
            """{"reason":"r","tool":"suspect","relation":"reload","text":"Failed","note":"lost"}""",
        )

    @Test
    fun `rows below the least cost typed are told`() =
        confirmedOnlyWith(
            "least",
            "do not have \"Cost\" at_least \"100\"",
            """{"reason":"r","tool":"type","ref":<Least cost>,"text":"100","submit":true}""",
            """{"reason":"r","tool":"suspect","relation":"rows_obey","column":"Cost","compare":"at_least","value":"100","note":"n"}""",
        )

    @Test
    fun `a row that the search for its own name does not find is told`() =
        confirmedOnlyWith(
            "search",
            "a row says \"Anna Petrova\", but the search for exactly that finds nothing",
            """{"reason":"r","tool":"type","ref":<Search>,"text":"Anna Petrova","submit":true}""",
            """{"reason":"r","tool":"suspect","relation":"finds","text":"Anna Petrova","note":"n"}""",
        )

    @Test
    fun `a count that is not the number of rows is told`() {
        val choose = """{"reason":"r","tool":"select","ref":<Status>,"option":"Failed"}"""
        val broken =
            suspecting(
                choose,
                """{"reason":"r","tool":"suspect","relation":"count","text":"5 results","note":"n"}""",
                defects = setOf("count"),
            ).outcome

        broken.summary shouldContain "the page says \"5 results\", but shows 2 rows"
        suspecting(choose, """{"reason":"r","tool":"suspect","relation":"count","text":"2 results","note":"n"}""")
            .outcome.summary shouldContain "None of 1 suspicions"
    }

    @Test
    fun `a total that is not the sum of its column is told`() {
        val choose = """{"reason":"r","tool":"select","ref":<Status>,"option":"Done"}"""
        val broken =
            suspecting(
                choose,
                """{"reason":"r","tool":"suspect","relation":"sum","text":"Total: 647.00","column":"Cost","note":"n"}""",
                defects = setOf("sum"),
            ).outcome

        broken.summary shouldContain "\"Cost\" adds up to 1295.25"
        suspecting(choose, """{"reason":"r","tool":"suspect","relation":"sum","text":"Total: 1295.25","column":"Cost","note":"n"}""")
            .outcome.summary shouldContain "None of 1 suspicions"
    }

    @Test
    fun `a button whose request the server breaks on is told`() =
        confirmedOnlyWith(
            "breaks",
            "/api/report",
            """{"reason":"r","tool":"click","ref":<Show report>}""",
            """{"reason":"r","tool":"suspect","relation":"breaks","note":"n"}""",
        )

    @Test
    fun `what the model only thinks is no finding, and it is told why code cannot tell`() {
        val ran =
            suspecting(
                """{"reason":"r","tool":"select","ref":<Status>,"option":"Failed"}""",
                """{"reason":"r","tool":"suspect","relation":"rows_obey","column":"Status","compare":"is","value":"Done","note":"n"}""",
                """{"reason":"r","tool":"done","summary":"The page is broken","success":false}""",
                defects = setOf("sum"),
            )

        withClue(ran.outcome.summary) {
            ran.outcome.status shouldBe ActionStatus.SUCCEEDED
            ran.outcome.judged shouldBe false
        }
        ran.requests
            .last()
            .messages
            .last()
            .content shouldContain "Code cannot tell: \"Done\" was neither typed nor chosen"
    }

    @Test
    fun `the same choice may be made again for the next suspicion, since the page is opened anew`() {
        val choose = """{"reason":"r","tool":"select","ref":<Status>,"option":"Failed"}"""
        val suspicions =
            listOf("back", "reload").map { """{"reason":"r","tool":"suspect","relation":"$it","text":"Failed","note":"n"}""" } +
                """{"reason":"r","tool":"suspect","relation":"rows_obey","column":"Status","compare":"is","value":"Failed","note":"n"}""" +
                """{"reason":"r","tool":"suspect","relation":"count","text":"2 results","note":"n"}"""

        val outcome = suspecting(*suspicions.flatMap { listOf(choose, it) }.toTypedArray()).outcome

        outcome.summary shouldContain "None of 4 suspicions"
    }

    @Test
    fun `nothing is changed on the site, and a claim that needs a held request is not judged`() {
        val ran =
            suspecting(
                """{"reason":"r","tool":"click","ref":<Rename first>}""",
                """{"reason":"r","tool":"suspect","relation":"breaks","note":"n"}""",
                """{"reason":"r","tool":"click","ref":<Delete all>}""",
            )

        ran.writes shouldBe 0
        ran.outcome.judged shouldBe false
        ran.steps.any { "which this step holds back" in it } shouldBe true
        ran.requests
            .last()
            .messages
            .last()
            .content shouldContain "INVALID: It may change or end something"
    }

    @Test
    fun `a model that cannot answer is no page without mistakes`() {
        val site = ChoiceSite()
        val outcome =
            runBlocking {
                val session = sessions.open(SessionOptions("tester", site.baseUrl, defaultTimeout = 5.seconds))
                val llm = ScriptedLlmClient { throw LlmException.Unavailable("no login") }
                try {
                    RunFunctionFixture(AgentTestData.itEmployee, contractSite = false, session = {
                        session
                    }, hunter = { it.hunter(llm) }, siteHosts = setOf("127.0.0.1", "localhost"), timedBy = SystemHarnessClock())
                        .run("suspicions", mapOf("page" to "/jobs"))
                } finally {
                    session.close()
                    site.close()
                }
            }

        outcome.status shouldBe ActionStatus.ERROR
        outcome.failureReason shouldBe FailureReason.LLM_UNAVAILABLE
    }

    @Test
    fun `without an AI the step is not judged`() {
        val outcome =
            runBlocking {
                RunFunctionFixture(AgentTestData.itEmployee, contractSite = false).run(
                    "suspicions",
                    mapOf("page" to "/jobs"),
                )
            }

        outcome.judged shouldBe false
    }

    private fun click(name: String) = """{"reason":"r","tool":"click","ref":<$name>}"""

    private fun type(
        name: String,
        text: String,
    ) = """{"reason":"r","tool":"type","ref":<$name>,"text":"$text","submit":true}"""

    private fun suspect(
        relation: String,
        text: String = "",
        more: String = "",
    ) = """{"reason":"r","tool":"suspect","relation":"$relation","text":"$text"$more,"note":"n"}"""

    private fun page(body: String) =
        PlainAnswer("<!doctype html><html lang=\"en\"><title>Jobs</title><body><h1>Jobs</h1>$body</body></html>")

    private fun table(vararg rows: List<String>) =
        rows.joinToString("", "<table><thead><tr><th>Name</th><th>Cost</th></tr></thead><tbody>", "</tbody></table>") { row ->
            row.joinToString("", "<tr>", "</tr>") { "<td>$it</td>" }
        }

    private val people = listOf(listOf("Boris Ivanov", "120.50"), listOf("Anna Petrova", "80.00"), listOf("Clara Bow", "15.25"))

    /** For tests written as one expression: a test that returns something is not run. */
    private fun PlainSite.tried(look: (PlainSite) -> Unit) = use(look)

    /** Nothing may be said against a page that is right, whatever the model claims. */
    private fun Ran.saysNothingWrong(why: String = "") {
        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        withClue(steps) { steps.any { why in it } shouldBe true }
    }

    @Test
    fun `fields the browser fills in again on the way back, and a search that looks at names only, are no mistakes`() =
        PlainSite { path, query ->
            val asked = query["q"].orEmpty()
            val found = people.filter { asked.lowercase() in it[0].lowercase() }
            page(
                "<form action=/jobs><label>Search <input type=search name=q></label></form>" +
                    if (found.isEmpty()) "<p>No results</p>" else table(*found.toTypedArray()),
            ).takeIf { path == "/jobs" }
        }.tried { site ->
            on(site.baseUrl, type("Search", "Boris"), suspect("back", "Boris")).saysNothingWrong()
            on(site.baseUrl, type("Search", "120.50"), suspect("finds", "120.50")).saysNothingWrong()
            on(site.baseUrl, type("Search", "Boris Ivanov"), suspect("finds", "Boris Ivanov")).saysNothingWrong()
        }

    @Test
    fun `results drawn on a page of their own, a widget with the latest rows and a total with tax are no mistakes`() =
        PlainSite { path, query ->
            when (path) {
                "/jobs" -> {
                    page(
                        "<form action=/search><label>Search <input type=search name=q></label></form><p>Total orders: 57</p>" +
                            table(*people.toTypedArray()) + "<p>VAT: 38.82</p><p>Total: 254.57</p><a href=/all>View all</a>",
                    )
                }

                "/search" -> {
                    page(
                        "<p>Cart: 0 items</p>" +
                            people.filter { query["q"].orEmpty() in it[0] }.joinToString("") { "<div><h3>${it[0]}</h3><p>clerk</p></div>" },
                    )
                }

                else -> {
                    null
                }
            }
        }.tried { site ->
            on(site.baseUrl, type("Search", "Boris Ivanov"), suspect("finds", "Boris Ivanov")).saysNothingWrong()
            on(site.baseUrl, suspect("count", "Total orders: 57")).saysNothingWrong()
            on(site.baseUrl, suspect("sum", "Total: 254.57", ""","column":"Cost"""")).saysNothingWrong()
        }

    @Test
    fun `a field that has nothing to do with the address may forget what was typed`() =
        suspecting(
            """{"reason":"r","tool":"select","ref":<Status>,"option":"Failed"}""",
            type("newsletter", "Boris"),
            suspect("reload", "Boris"),
        ).saysNothingWrong()

    @Test
    fun `a page that breaks as it opens is told, not called whole`() =
        PlainSite { path, _ ->
            when (path) {
                "/jobs" -> page("<p>Figures</p><script>fetch('/api/figures')</script>")
                "/api/figures" -> PlainAnswer("boom", 500, "text/plain")
                else -> null
            }
        }.tried { site ->
            val outcome = on(site.baseUrl, suspect("breaks")).outcome
            withClue(outcome.summary) { outcome.status shouldBe ActionStatus.FAILED }
            outcome.summary shouldContain "/api/figures"
        }

    @Test
    fun `a page that asks for its rows by a request that is held back is not judged`() =
        PlainSite { path, query ->
            page(
                "<label>Search <input type=search id=q></label><div id=list>${table(*people.toTypedArray())}</div><script>" +
                    "const none = () => document.getElementById('list').innerHTML = '<p>No results</p>';" +
                    "fetch('/api/rows', {method: 'POST', body: String(Math.random())});" +
                    "document.getElementById('q').onkeydown = e => { if (e.key === 'Enter') " +
                    "fetch('/api/rows', {method: 'POST', body: e.target.value}).catch(none); };</script>",
            ).takeIf { path == "/jobs" && query.size < 2 }
        }.tried { site ->
            on(site.baseUrl, type("Search", "Boris Ivanov"), suspect("finds", "Boris Ivanov")).saysNothingWrong()
        }

    @Test
    fun `an address that does something is never asked for, whatever leads there`() =
        PlainSite { path, _ ->
            page(
                "<a href=/jobs/5/complete>✓ Five</a><a href=/jobs/6/remove target=_blank>Six</a>" +
                    "<form action=/jobs/7/refund><label>Reason <input name=why></label><button>Show</button></form>" +
                    "<label>Group <select onchange=\"location.href=this.value\"><option value=''>-" +
                    "<option value=/jobs/8/finish>Eight</select></label>" +
                    "<button onclick=\"location.href='/jobs/9/restart'\">Nine</button>",
            ).takeIf { path == "/jobs" }
        }.tried { site ->
            val ran =
                on(
                    site.baseUrl,
                    click("✓ Five"),
                    click("Six"),
                    type("Reason", "why not"),
                    """{"reason":"r","tool":"select","ref":<Group>,"option":"Eight"}""",
                    click("Nine"),
                    """{"reason":"r","tool":"navigate","url":"/jobs/10/complete"}""",
                    suspect("breaks"),
                )

            site.asked.filter { it.substringAfter("/jobs").startsWith("/") } shouldBe emptyList()
            ran.saysNothingWrong()
        }

    @Test
    fun `what was confirmed stays when the page can no longer be kept from changing something`() =
        PlainSite { path, _ ->
            when (path) {
                "/jobs" -> {
                    page(
                        "<button onclick=\"fetch('/api/x')\">Show</button>" +
                            "<button onclick=\"navigator.serviceWorker.register('/worker.js')\">Offline</button>" +
                            "<button onclick=\"fetch('/api/write', {method: 'POST'})\">Post it</button>",
                    )
                }

                "/worker.js" -> {
                    PlainAnswer("onactivate = e => e.waitUntil(clients.claim()); onfetch = () => {};", type = "text/javascript")
                }

                "/api/x" -> {
                    PlainAnswer("boom", 500, "text/plain")
                }

                else -> {
                    null
                }
            }
        }.tried { site ->
            val ran =
                on(
                    site.baseUrl,
                    click("Show"),
                    suspect("breaks"),
                    click("Offline"),
                    """{"reason":"r","tool":"pause","seconds":2}""",
                    click("Post it"),
                    click("Post it"),
                )

            withClue(ran.outcome.summary) { ran.outcome.status shouldBe ActionStatus.FAILED }
            site.asked.filter { it.startsWith("POST") } shouldBe emptyList()
            ran.outcome.summary shouldContain "1 suspicion(s) confirmed by code"
        }

    @Test
    fun `an address of the model's own that cannot be opened takes nothing back`() {
        val ran =
            suspecting(
                click("Show report"),
                suspect("breaks"),
                """{"reason":"r","tool":"navigate","url":"/jobs?least=>100"}""",
                click("Show report"),
                suspect("breaks"),
                defects = setOf("breaks"),
            )

        ran.outcome.summary shouldContain "2 suspicion(s) confirmed by code"
    }

    @Test
    fun `an id the tester only saw is not kept as its own`() {
        val site = ChoiceSite()
        runBlocking {
            val session = sessions.open(SessionOptions("tester", site.baseUrl, defaultTimeout = 5.seconds))
            val llm = ScriptedLlmClient { json("""{"reason":"r","tool":"done","summary":"looked","object_id":"17"}""") }
            try {
                val fixture =
                    RunFunctionFixture(AgentTestData.itEmployee, contractSite = false, session = {
                        session
                    }, hunter = { it.hunter(llm) }, siteHosts = setOf("127.0.0.1", "localhost"), timedBy = SystemHarnessClock())
                fixture.run("suspicions", mapOf("page" to "/jobs"))
                fixture.runtime.variables[AgentVariableKeys.LAST_OBJECT_ID] shouldBe null
            } finally {
                session.close()
                site.close()
            }
        }
    }

    private companion object {
        val NAMED = Regex("<([^>]+)>")
    }

    private fun obeyed(
        column: String,
        compare: String,
        value: String = "",
    ) = suspect("rows_obey", more = ""","column":"$column","compare":"$compare","value":"$value"""")

    private fun pick(
        name: String,
        option: String,
    ) = """{"reason":"r","tool":"select","ref":<$name>,"option":"$option"}"""

    private fun typeOnly(
        name: String,
        text: String,
    ) = """{"reason":"r","tool":"type","ref":<$name>,"text":"$text"}"""

    /**
     * A page with [controls] above a table of [heads] and [rows]. Its [script] shows the rows for which `show(row => …)` holds;
     * `cell(row, i)` is the text of a cell and `at(id)` an element.
     */
    private fun filtered(
        controls: String,
        heads: List<String>,
        rows: List<List<String>>,
        script: String,
    ): PlainSite {
        val answer =
            page(
                controls + "<table><thead><tr>" + heads.joinToString("") { "<th>$it</th>" } + "</tr></thead><tbody id=rows>" +
                    rows.joinToString("") { row -> row.joinToString("", "<tr>", "</tr>") { "<td>$it</td>" } } +
                    "</tbody></table><p id=none></p><script>const at = id => document.getElementById(id);" +
                    "const all = [...at('rows').rows]; const cell = (row, i) => row.cells[i].innerText;" +
                    "const show = fits => { const kept = all.filter(fits); at('rows').replaceChildren(...kept);" +
                    "at('none').textContent = kept.length ? '' : 'No results'; };" +
                    "const has = (text, part) => text.toLowerCase().includes(part.toLowerCase());" +
                    "const entered = (id, then) => at(id).onkeydown = e => { if (e.key === 'Enter') then(e.target.value) };" +
                    "$script</script>",
            )
        return PlainSite { path, _ -> answer.takeIf { path == "/jobs" } }
    }

    private val states = listOf(listOf("a1", "Failed"), listOf("b1", "Done"), listOf("c1", "Queued"))
    private val costs = listOf(listOf("c1", "20"), listOf("b1", "200"), listOf("a1", "300"))

    private fun Ran.saysWrong(words: String) {
        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.FAILED }
        outcome.summary shouldContain words
    }

    @Test
    fun `a search over several columns finds a row by any of them`() =
        filtered(
            "<input type=search id=q placeholder='Search by name or email'>",
            listOf("Name", "Email"),
            listOf(listOf("Anna Lee", "lee@x.example"), listOf("A. Petrova", "anna@x.example"), listOf("Dan Fox", "dan@x.example")),
            "entered('q', word => show(row => has(row.innerText, word)));",
        ).tried {
            on(
                it.baseUrl,
                type("Search by name", "anna"),
                obeyed("Name", "contains", "anna"),
            ).saysNothingWrong("nothing that was used names")
        }

    @Test
    fun `two ticks in one filter show the rows of both, and a tick taken back shows all`() =
        filtered(
            "<h2>Status</h2><label><input type=checkbox id=f>Failed</label><label><input type=checkbox id=d>Done</label>",
            listOf("Name", "Status"),
            states,
            "const go = () => show(row => !at('f').checked && !at('d').checked || at('f').checked && cell(row, 1) === 'Failed' ||" +
                "at('d').checked && cell(row, 1) === 'Done'); at('f').onchange = go; at('d').onchange = go;",
        ).tried {
            val failed = click("\"Failed\"")
            on(it.baseUrl, failed, click("\"Done\""), obeyed("Status", "is", "Failed")).saysNothingWrong("something else that was chosen")
            on(it.baseUrl, failed, failed, obeyed("Status", "is", "Failed")).saysNothingWrong("neither typed nor chosen")
            on(it.baseUrl, failed, obeyed("Status", "is", "Failed")).outcome.summary shouldContain "None of 1 suspicions"
        }

    @Test
    fun `a tick that shows other rows too is told`() =
        filtered(
            "<h2>Status</h2><label><input type=checkbox id=f>Failed</label><label><input type=checkbox>Queued</label>",
            listOf("Name", "Status"),
            states,
            "at('f').onchange = () => show(row => cell(row, 1) !== 'Done');",
        ).tried { on(it.baseUrl, click("\"Failed\""), obeyed("Status", "is", "Failed")).saysWrong("\"Queued\"") }

    @Test
    fun `a button that is out again chooses nothing`() =
        filtered(
            "<h2>Status</h2><button type=button id=f>Failed</button>",
            listOf("Name", "Status"),
            states,
            "let on = false; at('f').onclick = () => { on = !on; show(row => !on || cell(row, 1) === 'Failed');" +
                "history.replaceState(null, '', on ? '?s=1' : '?s=0'); };",
        ).tried {
            on(
                it.baseUrl,
                click("\"Failed\""),
                click("\"Failed\""),
                obeyed("Status", "is", "Failed"),
            ).saysNothingWrong("neither typed")
        }

    @Test
    fun `a least cost may be the very cost of a row, and is nothing before it is applied`() =
        filtered(
            "<label>Min cost <input id=m></label><button type=button id=a>Apply</button><button type=button id=s>Sort by name</button>",
            listOf("Name", "Cost"),
            costs,
            "at('a').onclick = () => show(row => Number(cell(row, 1)) >= Number(at('m').value));" +
                "at('s').onclick = () => { show(row => cell(row, 0) !== 'c1' || !at('s').dataset.x); at('rows').append(at('rows').rows[0]); };",
        ).tried {
            on(
                it.baseUrl,
                typeOnly("Min cost", "200"),
                click("Apply"),
                obeyed("Cost", "more", "200"),
            ).saysNothingWrong("cannot be compared for sure")
            on(
                it.baseUrl,
                typeOnly("Min cost", "100"),
                click("Sort by name"),
                obeyed("Cost", "at_least", "100"),
            ).saysNothingWrong("for another reason")
            on(it.baseUrl, typeOnly("Min cost", "100"), obeyed("Cost", "at_least", "100")).saysNothingWrong("for another reason")
        }

    @Test
    fun `rows that change for another choice say nothing about what was only typed`() =
        filtered(
            "<label>Min cost <input id=m></label><button type=button id=n>Newest two</button>",
            listOf("Name", "Cost"),
            costs,
            "at('n').onclick = () => show(row => cell(row, 0) !== 'a1');",
        ).tried {
            on(
                it.baseUrl,
                typeOnly("Min cost", "100"),
                click("Newest two"),
                obeyed("Cost", "at_least", "100"),
            ).saysNothingWrong("for another reason")
        }

    @Test
    fun `a choice that another button took over is judged no more`() =
        filtered(
            "<label>Status <select id=m><option>Any<option>Failed<option>Done</select></label><button type=button id=w>Finished work</button>",
            listOf("Name", "Status"),
            states,
            "const go = () => show(row => at('m').value === 'Any' || cell(row, 1) === at('m').value); at('m').onchange = go;" +
                "at('w').onclick = () => { at('m').value = 'Any'; show(row => cell(row, 1) !== 'Queued'); };",
        ).tried {
            on(
                it.baseUrl,
                pick("Status", "Failed"),
                click("Finished work"),
                obeyed("Status", "is", "Failed"),
            ).saysNothingWrong("nothing on the page shows")
        }

    @Test
    fun `one end of a range is judged by its own field`() =
        filtered(
            "<label>Min cost <input id=m></label><label>Max cost <input id=x></label>",
            listOf("Name", "Cost"),
            costs + listOf(listOf("d1", "900")),
            // The upper end lets a little more through than it says.
            "const go = () => show(row => Number(cell(row, 1)) >= Number(at('m').value || 0) &&" +
                "Number(cell(row, 1)) <= Number(at('x').value || 9999) + 60); at('m').onchange = go; at('x').onchange = go;",
        ).tried {
            val range = arrayOf(type("Min cost", "100"), type("Max cost", "250"))
            on(it.baseUrl, *range, obeyed("Cost", "at_most", "250")).saysWrong("\"300\"")
            on(it.baseUrl, *range, obeyed("Cost", "at_least", "100")).outcome.summary shouldContain "None of 1 suspicions"
        }

    @Test
    fun `an open connection keeps nothing else from being judged`() =
        filtered(
            "<label>Min cost <input id=m></label>",
            listOf("Name", "Cost"),
            costs,
            "try { new WebSocket('ws://' + location.host + '/live') } catch (_) {} at('m').onchange = () => show(row => cell(row, 0) !== 'a1');",
        ).tried { on(it.baseUrl, type("Min cost", "100"), obeyed("Cost", "at_least", "100")).saysWrong("\"20\"") }

    @Test
    fun `a filter by one date says nothing about another`() =
        filtered(
            "<label>Date from <input id=m></label>",
            listOf("Name", "Order date", "Delivery date"),
            listOf(
                listOf("c1", "2024-05-20", "2024-01-05"),
                listOf("b1", "2024-06-20", "2024-07-01"),
                listOf("a1", "2024-01-20", "2024-02-01"),
            ),
            "entered('m', day => show(row => cell(row, 1) >= day));",
        ).tried {
            on(
                it.baseUrl,
                type("Date from", "2024-05-01"),
                obeyed("Delivery date", "at_least", "2024-05-01"),
            ).saysNothingWrong("nothing that was used names")
        }

    @Test
    fun `a search by name need not find a manager, though a part of the name finds the row`() =
        filtered(
            "<label>Search by name <input type=search id=q></label>",
            listOf("Name", "Manager"),
            listOf(listOf("Boris Ivanov", "Boris Petrov"), listOf("Clara Bow", "Anna Lee"), listOf("Dan Fox", "Anna Lee")),
            "entered('q', word => show(row => has(cell(row, 0), word)));",
        ).tried {
            on(
                it.baseUrl,
                type("Search", "Boris Petrov"),
                suspect("finds", "Boris Petrov"),
            ).saysNothingWrong("looks at something else")
        }

    @Test
    fun `a search that asks only from eight letters on does not look at names because it shows all for a short word`() =
        filtered(
            "<label>Search <input type=search id=q></label>",
            listOf("Name", "Code"),
            listOf(listOf("Boris Ivanov", "AB-1"), listOf("Clara Bow", "AB-2")),
            "entered('q', word => show(row => word.length < 8 || cell(row, 1) === word));",
        ).tried { on(it.baseUrl, type("Search", "Boris Ivanov"), suspect("finds", "Boris Ivanov")).saysNothingWrong("may not look at") }

    @Test
    fun `a total over all there is does not follow a filter`() =
        filtered(
            "<p>Total cost: 9,000.00</p><label>Status <select id=m><option>Any<option>Failed</select></label>",
            listOf("Name", "Status", "Cost"),
            listOf(listOf("c1", "Failed", "20"), listOf("b1", "Failed", "200"), listOf("a1", "Done", "300")),
            "at('m').onchange = e => show(row => cell(row, 1) === e.target.value);",
        ).tried {
            on(
                it.baseUrl,
                pick("Status", "Failed"),
                suspect("sum", "Total cost: 9,000.00", ""","column":"Cost""""),
            ).saysNothingWrong("before the choice")
        }

    @Test
    fun `a reload may write a number in another way, or keep the rows without the word in the field`() {
        PlainSite { path, query ->
            val rows = people.filter { query["q"].orEmpty() in it[0] }
            page(
                "<label>Loan <input id=m></label><form action=/jobs><label>Search <input type=search name=q></label></form>" +
                    "${table(*rows.toTypedArray())}<script>const m = document.getElementById('m');" +
                    "const said = new URLSearchParams(location.search).get('amount');" +
                    "if (said) m.value = Number(said).toLocaleString('en-US');" +
                    "m.onkeydown = e => { if (e.key === 'Enter') history.pushState(null, '', '?amount=' + m.value) };" +
                    "document.querySelector('[name=q]').onkeydown = e => { if (e.key === 'Enter') { e.preventDefault();" +
                    "history.pushState(null, '', '?q=' + e.target.value); for (const row of document.querySelectorAll('tbody tr')) " +
                    "row.hidden = !row.innerText.includes(e.target.value) } };</script>",
            ).takeIf { path == "/jobs" }
        }.tried { site ->
            on(site.baseUrl, type("Loan", "10000"), suspect("reload", "10000")).outcome.summary shouldContain "None of 1 suspicions"
            on(site.baseUrl, type("Search", "Boris"), suspect("reload", "Boris")).saysNothingWrong("may still go by")
        }
    }

    @Test
    fun `a page of its own whose field is filled in again on the way back is no mistake`() =
        PlainSite { path, query ->
            page(
                "<form action=/found><label>Search <input type=search name=q value='${query["q"].orEmpty()}'></label></form><script>" +
                    "const q = document.querySelector('[name=q]'); q.oninput = () => { sessionStorage.q = q.value };" +
                    "if (performance.getEntriesByType('navigation')[0].type === 'back_forward') q.value = sessionStorage.q;</script>",
            ).takeIf { path == "/jobs" || path == "/found" }
        }.tried { site -> on(site.baseUrl, type("Search", "Boris"), suspect("back", "Boris")).saysNothingWrong("a page of its own") }

    @Test
    fun `rows that come by an open connection are not there when it is held back`() =
        filtered(
            "<label>Status <select id=m><option>Any<option>Failed</select></label>",
            listOf("Name", "Status"),
            states,
            "try { new WebSocket('ws://' + location.host + '/live') } catch (_) {}" +
                "at('m').onchange = e => history.pushState(null, '', '?status=' + e.target.value);",
        ).tried { on(it.baseUrl, pick("Status", "Failed"), obeyed("Status", "is", "Failed")).saysNothingWrong("open connection") }

    @Test
    fun `an address that does something is not asked for in a frame, on another host of the site, or when it is oddly written`() =
        PlainSite { path, _ ->
            page(
                "<iframe name=part src=/part></iframe><a href=/jobs/5/complete target=part>Five</a>" +
                    "<a href=\"/jobs/6/complete?next=a|b\">Six</a><a href=\"/jobs/7/complete?note=50%\">Seven</a>" +
                    "<a id=other>Eight</a><script>document.getElementById('other').href =" +
                    "location.href.replace('127.0.0.1', 'localhost') + '/8/complete'</script>",
            ).takeIf { path == "/jobs" } ?: PlainAnswer("<p>Part</p>").takeIf { path == "/part" }
        }.tried { site ->
            on(site.baseUrl, click("Five"), click("Six"), click("Seven"), click("Eight"), suspect("breaks")).saysNothingWrong()

            site.asked.filter { "complete" in it } shouldBe emptyList()
        }

    private fun choosing(
        name: String,
        vararg options: String,
    ) = "<label>$name <select id=m><option>Any" + options.joinToString("") { "<option>$it" } + "</select></label>"

    /** A healthy page, whose [script] tells which rows its filter shows: whatever is claimed, nothing may be said against it. */
    private fun healthy(
        controls: String,
        heads: String,
        rows: String,
        script: String,
        why: String,
        vararg answers: String,
    ) = filtered(controls, heads.split(", "), rows.split("; ").map { it.split(", ") }, script)
        .use { withClue("$controls $heads") { on(it.baseUrl, *answers).saysNothingWrong(why) } }

    private fun without(id: String) = "at('m').onchange = () => show(row => cell(row, 0) !== '$id');"

    @Test
    fun `a search or a filter is about a column only where the page says exactly that`() {
        val narrower = "nothing that was used names"
        healthy(
            "<input type=search id=m placeholder='Search customers'>",
            "Customer, City",
            "Anna Lee, x; Dan Fox, y; Boris, z",
            without("Boris"),
            narrower,
            type("Search customers", "anna"),
            obeyed("Customer", "contains", "anna"),
        )
        healthy(
            "<h2>Customers</h2><label>Search <input type=search id=m></label>",
            "Customers, City",
            "Anna Lee, x; Dan Fox, y; Boris, z",
            without("Boris"),
            narrower,
            type("Search", "anna"),
            obeyed("Customers", "contains", "anna"),
        )
        healthy(
            choosing("Payment status", "Completed", "Processing"),
            "Order, Status",
            "o1, Completed; o2, Processing; o3, Completed",
            without("o3"),
            narrower,
            pick("Payment status", "Completed"),
            obeyed("Status", "is", "Completed"),
        )
        healthy(
            "<label>Delivery date from <input id=m></label>",
            "Order, Date",
            "o1, 2024-05-20; o2, 2024-01-05; o3, 2024-02-10",
            without("o3"),
            narrower,
            type("Delivery date from", "2024-03-01"),
            obeyed("Date", "at_least", "2024-03-01"),
        )
    }

    @Test
    fun `a search may take words apart, and a number may be a part of another`() {
        val belongs = "may belong to"
        healthy(
            "<label>Name contains <input id=m></label>",
            "Name, City",
            "John Smith, x; John A. Smith, y; Fox, z",
            without("Fox"),
            belongs,
            type("Name contains", "John Smith"),
            obeyed("Name", "contains", "John Smith"),
        )
        healthy(
            "<label>Search by name contains <input id=m></label>",
            "Name, City",
            "Anna Petrova, x; Petrova Anna, y; Fox, z",
            without("Fox"),
            belongs,
            type("Search by name contains", "Anna Petrova"),
            obeyed("Name", "contains", "Anna Petrova"),
        )
        healthy(
            "<label>Name contains <input id=m></label>",
            "Name, City",
            "Aliyev, x; Əliyev, y; Fox, z",
            without("Fox"),
            belongs,
            type("Name contains", "Aliyev"),
            obeyed("Name", "contains", "Aliyev"),
        )
        healthy(
            "<label>ID <input id=m></label>",
            "ID, City",
            "10, x; 100, y; 7, z",
            without("7"),
            "may be enough",
            type("ID", "10"),
            obeyed("ID", "is", "10"),
        )
    }

    @Test
    fun `what cannot be chosen by itself may belong to what was chosen`() {
        for ((name, options, rows) in listOf(
            Triple("Status", "Open", "a, Open; b, In progress; c, Closed"),
            Triple("Crew", "Engineering", "a, Engineering; b, Backend; c, Closed"),
            Triple("Şöbə", "Texnologiya", "a, Texnologiya; b, Dəstək; c, Closed"),
            Triple("Rating", "4", "a, 4.0; b, 4.6; c, 2.0"),
        )) {
            healthy(
                choosing(name, options, "Closed"),
                "Name, $name",
                rows,
                without("c"),
                "may belong to",
                pick(name, options),
                obeyed(name, "is", options),
            )
        }
        filtered(choosing("Status", "Failed", "Done"), listOf("Name", "Status"), states, without("c1")).use {
            on(it.baseUrl, pick("Status", "Failed"), obeyed("Status", "is", "Failed")).saysWrong("\"Done\"")
        }
    }

    @Test
    fun `a range typed backwards may be turned round`() =
        healthy(
            "<label>Min cost <input id=l></label><label>Max cost <input id=x></label><button type=button id=m>Apply</button>",
            "Name, Cost",
            "a, 20; b, 200; c, 300; d, 900",
            "at('m').onclick = () => show(row => cell(row, 1) === '200' || cell(row, 1) === '300');",
            "typed backwards",
            typeOnly("Min cost", "300"),
            typeOnly("Max cost", "100"),
            click("Apply"),
            obeyed("Cost", "at_least", "300"),
        )

    @Test
    fun `a number of all there is does not follow a filter`() {
        for (line in listOf("Total 3 records", "All 3 items", "3 records")) {
            healthy(
                "<p>$line</p>" + choosing("Status", "Failed", "Done"),
                "Name, Status",
                "a, Failed; b, Failed; c, Done",
                without("c"),
                "before the choice",
                pick("Status", "Failed"),
                suspect("count", line),
            )
        }
    }

    @Test
    fun `a choice is not in force after All, before Apply, or beside one the page made itself`() {
        val chips = listOf("All", "Failed", "Done").joinToString("", "<h2>Status</h2>") { "<button type=button id=$it>$it</button>" }
        healthy(
            chips,
            "Name, Status",
            "a, Failed; b, Done; c, Queued",
            "for (const b of document.querySelectorAll('button')) b.onclick = () => show(row => b.id === 'All' || cell(row, 1) === b.id);",
            "neither typed nor chosen",
            click("\"Failed\""),
            click("\"All\""),
            obeyed("Status", "is", "Failed"),
        )
        healthy(
            "<label>Min cost <input id=l></label><button type=button id=m>Show archived</button>",
            "Name, Cost",
            "a, 20; b, 200; c, 300",
            "at('m').onclick = () => show(row => cell(row, 0) !== 'c');",
            "for another reason",
            typeOnly("Min cost", "100"),
            click("Show archived"),
            obeyed("Cost", "at_least", "100"),
        )
        healthy(
            "<h2>Status</h2><button type=button aria-pressed=true id=Done>Done</button>" +
                "<button type=button aria-pressed=false id=Failed>Failed</button>",
            "Name, Status",
            "a, Failed; b, Done; c, Queued; d, Done; e, Failed",
            "const on = b => b.getAttribute('aria-pressed') === 'true'; const go = () => show(row => " +
                "['Done', 'Failed'].some(id => on(at(id)) && cell(row, 1) === id)); go();" +
                "for (const b of document.querySelectorAll('button')) b.onclick = () => { b.setAttribute('aria-pressed', !on(b)); go(); };",
            "something else that was chosen",
            click("\"Failed\""),
            obeyed("Status", "is", "Failed"),
        )
    }

    @Test
    fun `a choice the page took back by itself is not in force, though its box or button still bears the name`() {
        val rows = "a, Failed; b, Done; c, Queued"
        healthy(
            "<h2>Status</h2><label><input type=checkbox id=f>Failed</label><label><input type=checkbox>Done</label>" +
                "<button type=button id=m>Whole list</button>",
            "Name, Status",
            rows,
            "at('f').onchange = () => show(row => cell(row, 1) === 'Failed');" +
                "at('m').onclick = () => { at('f').checked = false; show(() => true); };",
            "nothing on the page shows",
            click("\"Failed\""),
            click("Whole list"),
            obeyed("Status", "is", "Failed"),
        )
        healthy(
            "<h2>Status</h2><button type=button id=f>Failed</button><button type=button>Done</button>" +
                "<button type=button id=m>Whole list</button>",
            "Name, Status",
            rows,
            "at('f').onclick = () => show(row => cell(row, 1) === 'Failed'); at('m').onclick = () => show(() => true);",
            "nothing on the page shows",
            click("\"Failed\""),
            click("Whole list"),
            obeyed("Status", "is", "Failed"),
        )
    }

    @Test
    fun `an option that asks for what is empty may be chosen`() =
        filtered(
            choosing("Cost", "Is empty", "Is not empty"),
            listOf("Name", "Cost"),
            listOf(listOf("a", "20"), listOf("b", ""), listOf("c", "30"), listOf("d", "")),
            without("c"),
        ).tried { on(it.baseUrl, pick("Cost", "Is empty"), obeyed("Cost", "empty")).saysWrong("\"20\"") }

    /** The browser as if the page asked for a connection of its own whenever it is opened. */
    private class Connecting(
        private val real: BrowserSession,
    ) : BrowserSession by real {
        override suspend fun stoppedWrites(): List<String> = real.stoppedWrites() + "WEBSOCKET ws://127.0.0.1/live"
    }

    @Test
    fun `a page without a list is judged though it has an open connection`() =
        PlainSite { path, _ ->
            page("<button type=button onclick=\"fetch('/api/x')\">Load</button>").takeIf { path == "/jobs" }
                ?: PlainAnswer("boom", 500, "text/plain").takeIf { path == "/api/x" }
        }.tried { on(it.baseUrl, click("Load"), suspect("breaks"), seen = ::Connecting).saysWrong("/api/x") }

    @Test
    fun `a field that an open connection may fill in again loses nothing`() =
        PlainSite { path, _ ->
            page(
                "<label>Search <input id=q></label><script>const q = document.getElementById('q');" +
                    "q.onkeydown = e => { if (e.key === 'Enter') history.replaceState(null, '', '?q=' + q.value) }</script>",
            ).takeIf { path == "/jobs" }
        }.tried {
            val lost = arrayOf(type("Search", "Failed"), suspect("reload", "Failed"))
            on(it.baseUrl, *lost).saysWrong("does not show")
            on(it.baseUrl, *lost, seen = ::Connecting).saysNothingWrong("open connection")
        }

    @Test
    fun `a choice may stand for all that is above it, or for a group`() {
        for ((name, options, rows) in listOf(
            Triple("Level", listOf("Warning", "Debug", "Error"), "a, Warning; b, Error; c, Debug"),
            Triple("Capacity", listOf("4", "2", "8"), "a, 4; b, 8; c, 2"),
            Triple("Experience", listOf("Middle", "Junior", "Senior"), "a, Middle; b, Senior; c, Junior"),
            Triple("Availability", listOf("In stock", "Low stock", "Out of stock"), "a, In stock; b, Low stock; c, Out of stock"),
            Triple("Stock status", listOf("In stock", "Low stock", "Out of stock"), "a, In stock; b, Low stock; c, Out of stock"),
            Triple("Status", listOf("Open", "In progress", "Closed"), "a, Open; b, In progress; c, Closed"),
            Triple("Status", listOf("Shipped", "Delivered", "Draft"), "a, Shipped; b, Delivered; c, Draft"),
            Triple("Status", listOf("Cancelled", "Refunded", "Draft"), "a, Cancelled; b, Refunded; c, Draft"),
            Triple("Country", listOf("Germany", "Europe", "Peru"), "a, Germany; b, Europe; c, Peru"),
            Triple("Country level", listOf("B", "A", "C"), "a, B; b, A; c, C"),
            Triple("Type", listOf("Vehicle", "Car", "House"), "a, Vehicle; b, Car; c, House"),
        )) {
            healthy(
                choosing(name, *options.toTypedArray()),
                "Name, $name",
                rows,
                without("c"),
                "may take in others",
                pick(name, options.first()),
                obeyed(name, "is", options.first()),
            )
        }
        healthy(
            choosing("Status", "Done", "Failed"),
            "Name, Status",
            "Epic, Done; - child, Failed; Other, Done",
            without("Other"),
            "may be a part",
            pick("Status", "Failed"),
            obeyed("Status", "is", "Failed"),
        )
    }

    @Test
    fun `what is chosen out of sight counts too`() {
        val rows = "a, Failed; b, Done; c, Queued"
        val box = "<h2>Status</h2><label><input type=checkbox id=d checked>Done</label><label><input type=checkbox id=f>Failed</label>"
        val apply = "at('m').onclick = () => { show(row => cell(row, 1) !== 'Queued'); at('p').remove();"
        for (address in listOf("", "?status=done,failed")) {
            healthy(
                "<div id=p>$box</div><button type=button id=m>Apply</button><p id=mark></p>",
                "Name, Status",
                rows,
                "$apply at('mark').innerHTML = '<input aria-label=Chosen value=Failed>'; history.replaceState(null, '', '/jobs$address'); };",
                "something else that was chosen",
                click("\"Failed\""),
                click("Apply"),
                obeyed("Status", "is", "Failed"),
            )
        }
        healthy(
            "<h2>Status</h2><button type=button class=active>Done</button><button type=button id=m>Failed</button>",
            "Name, Status",
            rows,
            "at('m').onclick = () => { show(row => cell(row, 1) !== 'Queued'); history.replaceState(null, '', '?status=done,failed'); };",
            "something else that was chosen",
            click("\"Failed\""),
            obeyed("Status", "is", "Failed"),
        )
    }

    @Test
    fun `All in another filter ends no choice`() =
        healthy(
            "<h2>Status</h2><button type=button id=o>Open</button><button type=button id=f>Failed</button>" +
                "<h2>Country</h2><button type=button>All</button><button type=button>Peru</button>",
            "Name, Status",
            "a, Failed; b, Open; c, Queued",
            "at('o').onclick = () => show(row => cell(row, 1) === 'Open');" +
                "at('f').onclick = () => { show(row => cell(row, 1) !== 'Queued'); history.replaceState(null, '', '?s=failed'); };",
            "something else that was chosen",
            click("\"Open\""),
            click("\"All\""),
            click("\"Failed\""),
            obeyed("Status", "is", "Failed"),
        )

    @Test
    fun `a search may find other forms of a word and other ways to write a name`() {
        for ((sought, found) in listOf(
            "shoes" to "Running shoe",
            "companies" to "Big company",
            "Ali" to "Əli Kerimov",
            "Jon" to "John Fox",
            "Petrov" to "Петров",
            "tv" to "Television 40",
        )) {
            healthy(
                "<label>Name <input id=m></label>",
                "Name, City",
                "$sought, x; $found, y; Zeta, z",
                without("Zeta"),
                "may find more",
                type("Name", sought),
                obeyed("Name", "contains", sought),
            )
        }
    }

    @Test
    fun `a word of the column's own name sets no limit`() =
        healthy(
            "<label>Available from <input id=m></label>",
            "Flat, Available from",
            "a, 2024-02-01; b, 2024-04-10; c, 2024-09-01",
            without("c"),
            "does not say at_least",
            type("Available from", "2024-05-01"),
            obeyed("Available from", "at_least", "2024-05-01"),
        )

    @Test
    fun `a total of hours at a rate, of several columns, or of visitors who came twice, is no sum of the column`() {
        for ((heads, line, why) in listOf(
            Triple("Task, Hours, Rate", "Total: 9001", "other numbers"),
            Triple("Task, Width, Height", "Total: 9000", "other numbers"),
            Triple("Month, Expense, Income", "Total: 10", "other numbers"),
            Triple("Week, Monday, Tuesday", "Total: 290", "other numbers"),
            Triple("Day, Visitors, Orders", "Total: 120", "once"),
        )) {
            healthy(
                choosing("Status", "Failed") + "<p id=t></p>",
                heads,
                "a, 100, 50; b, 40, 100; c, 7, 9",
                "at('m').onchange = () => { show(row => cell(row, 0) !== 'c'); at('t').textContent = '$line'; };",
                why,
                pick("Status", "Failed"),
                suspect("sum", line, ""","column":"${heads.split(", ")[if ("Visitors" in heads) 1 else 2]}""""),
            )
        }
    }

    @Test
    fun `a reload may show fewer of the rows that were asked for`() =
        healthy(
            "<label>Search <input id=q></label><button type=button id=m>Load more</button><p id=said></p>",
            "Name, Status",
            "a, Failed; b, Failed; c, Done",
            "const few = () => show(row => cell(row, 0) === 'a'); if (location.search) few();" +
                "entered('q', word => { history.replaceState(null, '', '?q=' + word); few(); });" +
                "at('m').onclick = () => show(row => cell(row, 1) === 'Failed');",
            "may still go by",
            type("Search", "Failed"),
            click("Load more"),
            suspect("reload", "Failed"),
        )

    @Test
    fun `a reload is held to a choice that the address got with it, and to no other`() {
        val kept =
            listOf(
                Triple("Status", "Failed", "?page=1&status=3"),
                Triple("Status", "In progress", "?page=1&state=In%20progress"),
                Triple("Status", "Failed", "?filters=%7B%22state%22%3A%22Failed%22%7D&sort=name"),
                Triple("Вид", "Failed", "?statusId=3&page=1"),
                Triple("Size", "Large", "?size=large"),
                Triple("Status", "Failed", "?tab=failed"),
                Triple("Вид", "Failed", "#/list?page=1&filter=3"),
                Triple("Вид", "Failed", "#eyJzdGF0dXMiOiJGYWlsZWQifQ=="),
            )
        val forgotten =
            listOf(
                Triple("Status", "Failed", "?page=1&per_page=20"),
                Triple("Status", "Failed", "?pageIndex=0"),
                Triple("Status", "Failed", "?status="),
                Triple("Status", "Failed", "?view=list"),
                Triple("Status", "Failed", "?page=1&sort=name"),
                Triple("Status", "Failed", "?t=1735600000"),
                Triple("Filter by status", "Failed", "?sort_by=name"),
                Triple("Order status", "Failed", "?order=desc"),
                Triple("Status", "Failed", "?viewType=list"),
                Triple("Status", "Failed", "/estates/state"),
                Triple("Status", "Failed", "#searchResultsContainer"),
                Triple("Status", "Failed", "#search_results_container"),
                Triple("Status", "Failed", "#/departments"),
                Triple("Status", "Failed", "#search-results-container"),
                Triple("Department", "Jobs", "/?page=1"),
                Triple("Status", "Failed", "#/?page=1"),
                Triple("Status", "Failed", "#list"),
                Triple("Department", "Jobs", ""),
                Triple("Priority", "1", "?page=1"),
                Triple("Priority", "1", "?page%5Bnumber%5D=1&take=1&size=1"),
                Triple("Priority", "1", "#/list?page=1"),
                Triple("Priority", "1", ""),
            )
        for ((case, lost) in kept.map { it to true } + forgotten.map { it to false }) {
            val (field, choice, address) = case
            filtered(
                choosing(field, choice, "Other"),
                listOf("Name", field),
                listOf(listOf("a", choice), listOf("b", "Other"), listOf("c", choice)),
                (if (address.startsWith("#/list")) "if (!location.hash) history.replaceState(null, '', '#/list');" else "") +
                    "at('m').onchange = () => { show(row => cell(row, 1) === '$choice');" +
                    " history.replaceState(null, '', '/jobs$address'); };",
            ).tried {
                val ran = on(it.baseUrl, pick(field, choice), suspect("reload", choice))
                withClue("$field=$choice $address") {
                    if (lost) ran.saysWrong("any more") else ran.saysNothingWrong("the address does not say")
                }
            }
        }
    }

    @Test
    fun `a number beside a heading that counts its rows is no unit`() {
        for (count in listOf("2", "1,234", "10+")) {
            filtered(
                "<label>Min price <input id=m></label>",
                listOf("Name", "Price ($count)"),
                costs,
                "entered('m', () => show(row => cell(row, 0) !== 'a1'));",
            ).tried {
                on(it.baseUrl, type("Min price", "100"), obeyed("Price ($count)", "at_least", "100")).saysWrong("20")
            }
        }
    }

    @Test
    fun `an address that a later action wrote anew promises only what it says`() {
        for ((chosen, searched) in listOf("status=3" to "q=", "filter=Failed" to "filter=")) {
            healthy(
                choosing("Status", "Failed") + "<label>Search <input id=q></label>",
                "Name, Status",
                "anna, Failed; ben, Failed; cid, Done",
                "at('m').onchange = () => { show(row => cell(row, 1) === 'Failed'); history.replaceState(null, '', '?$chosen'); };" +
                    "entered('q', word => { show(row => cell(row, 0) === word); history.replaceState(null, '', '?$searched' + word); });",
                "the address does not say",
                pick("Status", "Failed"),
                type("Search", "anna"),
                suspect("reload", "Failed"),
            )
        }
    }

    @Test
    fun `a column in thousands is not held to a number that is not`() {
        for (unit in listOf("k", "000", "×1000", "1,000", "1000")) {
            healthy(
                "<label>Min salary <input id=m></label>",
                "Name, Salary ($unit)",
                "a, 60; b, 70; c, 20",
                without("c"),
                "different units",
                type("Min salary", "50000"),
                obeyed("Salary ($unit)", "at_least", "50000"),
            )
        }
    }

    @Test
    fun `items of all orders are no count of the orders`() =
        healthy(
            choosing("Status", "Failed") + "<p id=t></p>",
            "Order, Items",
            "a, 3; b, 4; c, 9",
            "at('m').onchange = () => { show(row => cell(row, 0) !== 'c'); at('t').textContent = '7 items'; };",
            "add up a column",
            pick("Status", "Failed"),
            suspect("count", "7 items"),
        )

    @Test
    fun `a search over the text of a column by its operator is held to it`() =
        filtered(
            "<label>Status contains <input id=m></label>",
            listOf("Name", "Status"),
            states,
            without("c1"),
        ).tried { on(it.baseUrl, type("Status contains", "Failed"), obeyed("Status", "contains", "Failed")).saysWrong("\"Done\"") }

    @Test
    fun `an option that may empty something is not chosen`() =
        filtered(
            "<label>With all <select id=m><option>Choose<option>Empty</select></label>",
            listOf("Name", "Status"),
            states,
            "at('m').onchange = () => fetch('/api/hit');",
        ).tried { site ->
            on(site.baseUrl, pick("With all", "Empty"))
            site.asked.filter { it.endsWith("/api/hit") } shouldBe emptyList()
        }
}
