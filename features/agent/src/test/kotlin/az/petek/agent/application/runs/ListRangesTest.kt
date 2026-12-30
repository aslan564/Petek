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
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import kotlin.time.Duration.Companion.seconds

/** Whether the rows of a list obey the least and the most `list_checks` types beside it. */
@Execution(ExecutionMode.CONCURRENT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListRangesTest {
    private val engine = PlaywrightBrowserEngine(SystemHarnessClock())
    private lateinit var sessions: BrowserSessionFactory

    @BeforeAll
    fun startEngine() = runBlocking<Unit> { sessions = engine.start(BrowserEngineConfig()) }

    @AfterAll
    fun stopEngine() = runBlocking { engine.stop() }

    private fun check(vararg defects: String): ActionOutcome =
        runBlocking {
            val site = ListSite()
            site.defects = defects.toSet()
            val session = sessions.open(SessionOptions("tester", site.baseUrl, defaultTimeout = 5.seconds))
            try {
                RunFunctionFixture(AgentTestData.itEmployee, contractSite = false, session = { session })
                    .run("list_checks", mapOf("page" to "/stock", "checks" to "filter"))
            } finally {
                session.close()
                site.close()
            }
        }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "", "plain number fields", "applies while typing", "rows without links", "fields that keep digits", "cards",
            "applies on change",
            "applies on blur",
            "applies late", "sends the form on change", "a price per metre too", "writes prices shorter at first",
        ],
    )
    fun `a list that obeys its range has nothing wrong`(kind: String) {
        val outcome = check(kind)

        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        outcome.summary.lowercase() shouldContain "'price' from"
        outcome.summary shouldContain "a range that ends before it begins"
    }

    @ParameterizedTest
    @ValueSource(strings = ["refuses turned ranges", "shows the range turned", "turns ranges with a word"])
    fun `a range the wrong way round that is refused, or shown the right way, is taken with a word`(kind: String) {
        val outcome = check(kind)

        withClue(outcome.summary) { outcome.status shouldBe ActionStatus.SUCCEEDED }
        outcome.summary shouldContain "'Price' from"
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["cards on sale", "prices by the thousand", "a range of dates", "fields that snap to tens", "cards from a price"],
    )
    fun `numbers that may mean something else than the fields do are not judged`(kind: String) {
        val outcome = check(kind)

        outcome.summary shouldContain "can be compared"
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '`',
        textBlock = """
            knows no most      | rows outside of that         | UNEXPECTED_RESULT
            range loses rows   | rows that belong there       | UNEXPECTED_RESULT
            turns ranges       | is taken without a word      | UNEXPECTED_RESULT
            stops at the comma | ,000' is read as from        | UNEXPECTED_RESULT""",
    )
    fun `rows that do not obey the range, and numbers read otherwise than typed, are told`(
        defect: String,
        said: String,
        reason: FailureReason,
    ) {
        val outcome = check(defect)

        withClue(outcome.summary) { outcome.failureReason shouldBe reason }
        outcome.summary shouldContain said
    }
}
