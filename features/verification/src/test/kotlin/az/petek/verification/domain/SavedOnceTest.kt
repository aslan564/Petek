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

package az.petek.verification.domain

import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.RequestsUnknownException
import az.petek.browser.domain.TextRows
import az.petek.campaign.domain.AssertionSpec.SavedOnce
import az.petek.campaign.domain.AssertionSpec.VisibleText
import az.petek.core.testing.FakeHarnessClock
import az.petek.evidence.domain.EvidenceSource
import az.petek.evidence.domain.Verdict
import az.petek.oracle.testing.FakeTargetOracle
import az.petek.verification.testing.FakeTemplateRenderer
import az.petek.verification.testing.ScriptedSession
import az.petek.verification.testing.SimpleJsonFieldSelector
import az.petek.verification.testing.assertionInput
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** `saved_once`: a thing saved twice, or only shown and not kept, which no other check found (2026-12-29). */
class SavedOnceTest {
    private val clock = FakeHarnessClock()
    private val session = ScriptedSession(clock)
    private val page = session.fake
    private val evaluator = DefaultAssertionEvaluator(FakeTargetOracle(), FakeTemplateRenderer(), SimpleJsonFieldSelector(), clock)
    private val spec = SavedOnce(TEXT, 2.seconds)

    private suspend fun check() = evaluator.evaluate(listOf(spec), assertionInput(session)).single()

    private fun shown(
        rows: Int = 1,
        alike: Int = 1,
        view: String = "orders",
        partial: Boolean = false,
    ) {
        page.visibleTexts += TEXT
        page.rows[TEXT] = TextRows(rows, alike, view, partial)
    }

    private fun goneAfterReload(rows: TextRows = TextRows(0, 0, "orders")) {
        page.onReload = {
            page.visibleTexts -= TEXT
            page.rows[TEXT] = rows
        }
    }

    @Test
    fun `one row that is still there after a reload passes`() =
        runTest {
            shown()

            val result = check()

            result.verdict shouldBe Verdict.PASSED
            result.source shouldBe EvidenceSource.RECEIVER
            page.actions shouldContain "reload"
        }

    @Test
    fun `a list in a frame that begins again after the reload is not judged, one on the page is`() =
        runTest {
            for ((framed, verdict) in listOf(true to Verdict.PASSED, false to Verdict.FAILED)) {
                shown()
                page.rows[TEXT] = TextRows(1, 1, "", inFrame = framed)
                goneAfterReload(TextRows(0, 0, ""))
                check().verdict shouldBe verdict
            }
        }

    @Test
    fun `two rows that say the same fail, before or after the reload`() =
        runTest {
            shown(rows = 2, alike = 2)
            check().let {
                it.verdict shouldBe Verdict.FAILED
                it.observed shouldBe "2 rows that say the same"
            }

            shown()
            page.onReload = { shown(rows = 2, alike = 2) }
            check().verdict shouldBe Verdict.FAILED
        }

    @Test
    fun `a tester that itself sent the form twice proves no defect, one click that sent it twice does`() =
        runTest {
            shown(rows = 2, alike = 2)
            val start = clock.now()
            page.observedMutations += ObservedMutation("POST", "/orders", 201, clock.now())
            clock.advance(100.milliseconds)
            page.observedMutations += ObservedMutation("POST", "/orders", 201, clock.now())
            val input = assertionInput(session).copy(actionStartedAt = start)
            evaluator.evaluate(listOf(spec), input).single().verdict shouldBe Verdict.FAILED

            clock.advance(5.seconds)
            page.observedMutations += ObservedMutation("POST", "/orders", 201, clock.now())
            evaluator.evaluate(listOf(spec), input).single().let {
                it.verdict shouldBe Verdict.INCONCLUSIVE
                it.note!! shouldContain "POST /orders -> 201, 3 times"
            }
        }

    @Test
    fun `two rows prove nothing when the browser was replaced meanwhile, as the tester may have sent it twice`() =
        runTest {
            shown(rows = 2, alike = 2)
            page.mutationsFailure = RequestsUnknownException("the browser was opened again meanwhile", emptyList())

            val input = assertionInput(session).copy(actionStartedAt = clock.now())
            evaluator.evaluate(listOf(spec), input).single().verdict shouldBe Verdict.INCONCLUSIVE
        }

    @Test
    fun `a page that lost the thing is not called one with no place to keep it when the requests are not known`() =
        runTest {
            for (keeps in listOf(false, true)) {
                shown()
                goneAfterReload(TextRows(0, 0, ""))
                page.rows[TEXT] = TextRows(1, 1, "", keeps = keeps)
                page.mutationsFailure = RequestsUnknownException("the browser was opened again meanwhile", emptyList())

                val input = assertionInput(session).copy(actionStartedAt = clock.now())
                val result = evaluator.evaluate(listOf(spec), input).single()

                result.verdict shouldBe Verdict.PASSED
                result.note.orEmpty() shouldContain "the browser was opened again meanwhile"
            }
        }

    @Test
    fun `a row gone after the reload was never kept`() =
        runTest {
            shown()
            goneAfterReload()

            val result = check()

            result.verdict shouldBe Verdict.FAILED
            result.observed shouldBe "gone after a reload"
        }

    @Test
    fun `a page with no place to keep anything is a demo, one that sent the thing off lost it`() =
        runTest {
            shown()
            page.rows[TEXT] = TextRows(1, 1, "orders", keeps = false)
            goneAfterReload()
            check().let {
                it.verdict shouldBe Verdict.PASSED
                it.note!! shouldContain "no place to keep"
            }

            shown()
            page.rows[TEXT] = TextRows(1, 1, "orders", keeps = false)
            goneAfterReload()
            val start = clock.now()
            page.observedMutations += ObservedMutation("POST", "/orders", 303, clock.now())
            val input = assertionInput(session).copy(actionStartedAt = start)
            evaluator.evaluate(listOf(spec), input).single().verdict shouldBe Verdict.FAILED
        }

    @Test
    fun `what a reload cannot decide is said, not failed`() =
        runTest {
            shown(rows = 0, alike = 0)
            goneAfterReload()
            check().let {
                it.verdict shouldBe Verdict.PASSED
                it.note!! shouldContain "in no list"
            }

            shown()
            goneAfterReload(TextRows(0, 0, "sign in | (password)"))
            check().note!! shouldContain "another view"

            shown(partial = true)
            goneAfterReload()
            check().note!! shouldContain "only a part of its list"

            shown()
            page.onReload = {
                page.visibleTexts -= TEXT
                page.rows[TEXT] = TextRows(0, 0, "orders")
                page.url = "https://shop.test/login"
            }
            check().note!! shouldContain "another address"
        }

    @Test
    fun `a text never seen fails once, by the visible_text before it when there is one`() =
        runTest {
            check().observed shouldBe "not seen within 2000 ms"

            val both = evaluator.evaluate(listOf(VisibleText(TEXT, 1.seconds), spec), assertionInput(session))
            both.map { it.verdict } shouldBe listOf(Verdict.FAILED, Verdict.NOT_APPLICABLE)
            page.actions shouldNotContain "reload"
        }

    @Test
    fun `a text that was never sent is told as such, one that was sent is not`() =
        runTest {
            val specs = listOf(VisibleText(TEXT, 1.seconds), spec)
            val input = assertionInput(session).copy(actionStartedAt = clock.now())
            for (alone in listOf(false, true)) {
                val first = evaluator.evaluate(if (alone) listOf(spec) else specs, input).first()
                first.verdict shouldBe Verdict.FAILED
                first.note!! shouldContain "send nothing during this step"
            }
            // A text a step only looks for says nothing about what the step sends.
            evaluator.evaluate(specs.take(1), input).single().note shouldBe null

            page.observedMutations += ObservedMutation("POST", "/orders", 201, clock.now())
            evaluator.evaluate(specs, input).first().note shouldBe null
        }

    private companion object {
        const val TEXT = "Leyla ab12-1"
    }
}
