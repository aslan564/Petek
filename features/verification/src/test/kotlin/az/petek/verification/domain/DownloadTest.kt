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

import az.petek.browser.domain.BrowserContextLostException
import az.petek.browser.domain.DownloadedFile
import az.petek.browser.testing.FakeBrowserSession
import az.petek.campaign.domain.AssertionSpec.Download
import az.petek.core.testing.FakeHarnessClock
import az.petek.evidence.domain.EvidenceSource
import az.petek.evidence.domain.Verdict
import az.petek.oracle.testing.FakeTargetOracle
import az.petek.verification.testing.FakeTemplateRenderer
import az.petek.verification.testing.SimpleJsonFieldSelector
import az.petek.verification.testing.assertionInput
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/** `download`: whether the step brought the file, by its name and size. */
class DownloadTest {
    private val clock = FakeHarnessClock()
    private val session = FakeBrowserSession("a01", clock)
    private val evaluator = DefaultAssertionEvaluator(FakeTargetOracle(), FakeTemplateRenderer(), SimpleJsonFieldSelector(), clock)
    private val spec = Download("""report-\d{4}\.xlsx$""", 10, 5.seconds)

    private fun file(
        name: String,
        bytes: Long = 5120,
        failure: String? = null,
    ) = DownloadedFile(name, bytes, null, clock.now(), failure)

    private suspend fun check() = evaluator.evaluate(listOf(spec), assertionInput(session).copy(actionStartedAt = clock.now())).single()

    @Test
    fun `the asked file passes, also among others and when it comes a moment later`() =
        runTest {
            launch {
                delay(2.seconds)
                session.downloaded = listOf(file("logo.png"), file("report-2026.xlsx"))
            }

            val result = check()

            result.verdict shouldBe Verdict.PASSED
            result.source shouldBe EvidenceSource.RECEIVER
            result.observed shouldBe "report-2026.xlsx (5120 bytes)"
        }

    @Test
    fun `no file, another name, a too small file and a broken download fail and say what came`() =
        runTest {
            val cases =
                mapOf(
                    emptyList<DownloadedFile>() to "no file",
                    listOf(file("report.pdf")) to "report.pdf (5120 bytes)",
                    listOf(file("report-2026.xlsx", bytes = 0)) to "report-2026.xlsx (0 bytes)",
                    listOf(file("report-2026.xlsx", failure = "canceled")) to "report-2026.xlsx (not completed: canceled)",
                )
            cases.forEach { (files, observed) ->
                session.downloaded = files
                val result = check()
                result.verdict shouldBe Verdict.FAILED
                result.observed shouldBe observed
            }
        }

    @Test
    fun `a browser that is gone is never the site's fault, and only the first few files are named`() =
        runTest {
            session.downloaded = (1..12).map { file("other-$it.txt") }
            check().observed shouldBe (1..5).joinToString("; ") { "other-$it.txt (5120 bytes)" } + "; and 7 more"

            session.downloadsFail = BrowserContextLostException("Target crashed")
            check().verdict shouldBe Verdict.INCONCLUSIVE
        }

    @Test
    fun `only the asked name is waited for, and no check may wait longer than the browser does`() =
        runTest {
            check()

            session.downloadsAsked.map { it.first }.distinct() shouldBe listOf(spec.nameMatches)
            Download.MAX_WITHIN shouldBe DownloadedFile.LONGEST_WAIT
        }

    @Test
    fun `without the moment the action began nothing is judged`() =
        runTest {
            session.downloaded = listOf(file("report-2026.xlsx"))

            evaluator.evaluate(listOf(spec), assertionInput(session)).single().verdict shouldBe Verdict.INCONCLUSIVE
        }
}
