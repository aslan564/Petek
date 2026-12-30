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

import az.petek.browser.domain.WindowPlace
import az.petek.campaign.domain.AssertionSpec.InView
import az.petek.core.testing.FakeHarnessClock
import az.petek.evidence.domain.EvidenceSource
import az.petek.evidence.domain.Verdict
import az.petek.oracle.testing.FakeTargetOracle
import az.petek.verification.testing.FakeTemplateRenderer
import az.petek.verification.testing.ScriptedSession
import az.petek.verification.testing.SimpleJsonFieldSelector
import az.petek.verification.testing.assertionInput
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/** `in_view`: what a visitor sees without scrolling, wholly in the window and under nothing. */
class InViewTest {
    private val clock = FakeHarnessClock()
    private val session = ScriptedSession(clock)
    private val evaluator = DefaultAssertionEvaluator(FakeTargetOracle(), FakeTemplateRenderer(), SimpleJsonFieldSelector(), clock)

    private suspend fun check(vararg places: WindowPlace): AssertionResult {
        session.fake.places += places
        return evaluator.evaluate(listOf(InView(null, "#pay", 2.seconds)), assertionInput(session)).single()
    }

    @Test
    fun `an element that comes into the window while the page settles passes`() =
        runTest {
            val result = check(WindowPlace(false), WindowPlace(true), WindowPlace(true, inside = true))

            result.verdict shouldBe Verdict.PASSED
            result.source shouldBe EvidenceSource.RECEIVER
            result.expected shouldBe "`#pay` in the window and not covered, within 2000 ms"
        }

    @Test
    fun `one that stays outside or covered fails and says so`() =
        runTest {
            check(WindowPlace(true)).observed shouldBe "on the page, but not wholly in the window"
            session.fake.places.clear()

            val covered = check(WindowPlace(true, inside = true, coveredBy = "<div> \"Cookies\""))

            covered.verdict shouldBe Verdict.FAILED
            covered.observed shouldBe "in the window, but covered by <div> \"Cookies\""
        }

    @Test
    fun `a session that cannot tell decides nothing`() =
        runTest {
            check().verdict shouldBe Verdict.INCONCLUSIVE
        }
}
