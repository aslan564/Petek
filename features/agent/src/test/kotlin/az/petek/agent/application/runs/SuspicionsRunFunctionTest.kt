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
@Execution(ExecutionMode.CONCURRENT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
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
    ): Ran =
        runBlocking {
            val session = sessions.open(SessionOptions("tester", site, defaultTimeout = 5.seconds))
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
                    }, hunter = { it.hunter(llm) }, siteHosts = setOf("127.0.0.1"), timedBy = SystemHarnessClock())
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
                    }, hunter = { it.hunter(llm) }, siteHosts = setOf("127.0.0.1"), timedBy = SystemHarnessClock())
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

    /** Nothing may be said against a page that is right, whatever the model claims. */
    private fun Ran.saysNothingWrong() = withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }

    @Test
    fun `fields the browser fills in again on the way back, and a search that looks at names only, are no mistakes`() =
        PlainSite { path, query ->
            val asked = query["q"].orEmpty()
            val found = people.filter { asked.lowercase() in it[0].lowercase() }
            page(
                "<form action=/jobs><label>Search <input type=search name=q></label></form>" +
                    if (found.isEmpty()) "<p>No results</p>" else table(*found.toTypedArray()),
            ).takeIf { path == "/jobs" }
        }.use { site ->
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
        }.use { site ->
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
        }.use { site ->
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
        }.use { site ->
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
        }.use { site ->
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
        }.use { site ->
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
                    }, hunter = { it.hunter(llm) }, siteHosts = setOf("127.0.0.1"), timedBy = SystemHarnessClock())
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
}
