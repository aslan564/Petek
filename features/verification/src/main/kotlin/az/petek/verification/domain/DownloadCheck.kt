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

import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.DownloadedFile
import az.petek.campaign.domain.AssertionSpec
import az.petek.evidence.domain.Verdict
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** `download`: the step's own action brought a file with the asked name and size. The file's content is not looked at. */
internal class DownloadCheck {
    data class Outcome(
        val verdict: Verdict,
        val observed: String?,
        val note: String?,
    )

    suspend fun check(
        spec: AssertionSpec.Download,
        input: AssertionInput,
    ): Outcome {
        val session = input.session ?: return Outcome(Verdict.FAILED, null, "no browser session for this actor")
        val since = input.actionStartedAt ?: return Outcome(Verdict.INCONCLUSIVE, null, "when the step's action began is not known")
        val name = spec.nameMatches?.let(::Regex)
        var waited = Duration.ZERO
        var last = false
        while (true) {
            val began = TimeSource.Monotonic.markNow()
            val files =
                try {
                    session.downloads(since, spec.within - waited, name)
                } catch (e: BrowserActionException) {
                    return Outcome(Verdict.INCONCLUSIVE, null, "the downloaded files could not be read: ${e.message}")
                }
            files.firstOrNull { fits(it, name, spec.minBytes) }?.let { return Outcome(Verdict.PASSED, it.describe(), null) }
            waited += began.elapsedNow()
            if (last) return missing(files)
            // One that never ends takes all the time; another that came meanwhile is seen by looking once more.
            last = waited >= spec.within
            if (!last) {
                delay(POLL)
                waited += POLL
            }
        }
    }

    private fun fits(
        file: DownloadedFile,
        name: Regex?,
        minBytes: Int,
    ): Boolean = file.failure == null && file.bytes >= minBytes && (name == null || name.containsMatchIn(file.name))

    private fun missing(files: List<DownloadedFile>): Outcome =
        if (files.isEmpty()) {
            Outcome(Verdict.FAILED, "no file", "the step's action brought no file in time")
        } else {
            val more = (files.size - NAMED).takeIf { it > 0 }?.let { "; and $it more" }.orEmpty()
            Outcome(Verdict.FAILED, files.take(NAMED).joinToString("; ") { it.describe() } + more, "a file came, but not the one asked for")
        }

    private companion object {
        val POLL = 200.milliseconds
        const val NAMED = 5
    }
}
