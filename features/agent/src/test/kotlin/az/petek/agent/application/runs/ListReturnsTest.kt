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
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.SessionOptions
import az.petek.browser.infrastructure.PlaywrightBrowserEngine
import az.petek.core.time.SystemHarnessClock
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import kotlin.time.Duration.Companion.seconds

/** What `list_checks` says once a change of the list is taken back, and when a row is searched by all of its name. */
@Execution(ExecutionMode.CONCURRENT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListReturnsTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory

    @BeforeAll
    fun startEngine() = runBlocking<Unit> { sessions = engine.start(BrowserEngineConfig()) }

    @AfterAll
    fun stopEngine() = runBlocking { engine.stop() }

    private fun check(
        page: String,
        checks: String,
        vararg defects: String,
    ): ActionOutcome =
        runBlocking {
            val site = ListSite()
            site.defects = defects.toSet()
            val session = sessions.open(SessionOptions("tester", site.baseUrl, defaultTimeout = 5.seconds))
            try {
                RunFunctionFixture(AgentTestData.itEmployee, contractSite = false, session = { session })
                    .run("list_checks", mapOf("page" to page, "checks" to checks))
            } finally {
                session.close()
                site.close()
            }
        }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '`',
        textBlock = """
            /issues | search | a row by its whole name
            /issues | state  | going back from a search;emptying the search;going back from page 2
            /shop   | state  | going back from 'Tea'
            /app    | search | a row by its whole name
            /app    | state  | emptying the search
            /notes  | search | a row by its whole name
            /notes  | state  | going back from a search""",
    )
    fun `a list that comes back after every change has nothing wrong`(
        page: String,
        checks: String,
        said: String,
    ) {
        val outcome = check(page, checks)

        withClue("$page: ${outcome.summary}") { outcome.status shouldBe ActionStatus.SUCCEEDED }
        said.split(';').forEach { outcome.summary shouldContain it }
    }

    @ParameterizedTest(name = "{2} on {0}")
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '`',
        textBlock = """
            /issues | search | search knows single words | finds nothing
            /issues | state  | emptied search hides      | after the search is emptied
            /shop   | state  | back is ignored           | going back from 'Tea' leads to the first address again, but""",
    )
    fun `what does not come back, or is not found by its whole name, is for a person to look at`(
        page: String,
        checks: String,
        defect: String,
        said: String,
    ) {
        val outcome = check(page, checks, defect)

        outcome.summary shouldContain said
        outcome.failureReason shouldBe FailureReason.UNEXPECTED_RESULT
    }

    @Test
    fun `a search that shows more once it is emptied hides nothing`() {
        val outcome = check("/issues", "state", "emptied search widens")
        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        outcome.summary shouldContain "emptying the search"
    }

    @ParameterizedTest(name = "{2} on {0}")
    @CsvSource(
        delimiter = '|',
        textBlock = """
            /issues | state  | search wants a word
            /issues | state  | emptied search leaves the site
            /issues | search | numbers before names
            /shop   | state  | address is rewritten""",
    )
    fun `a search that wants a word, a number before a name and an address that is only rewritten or another site are no fault`(
        page: String,
        checks: String,
        kind: String,
    ) {
        val outcome = check(page, checks, kind)
        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
    }
}
