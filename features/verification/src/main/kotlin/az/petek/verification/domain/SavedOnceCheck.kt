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
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.RequestsUnknownException
import az.petek.browser.domain.TextRows
import az.petek.campaign.domain.AssertionSpec
import az.petek.evidence.domain.EvidenceSource
import az.petek.evidence.domain.Verdict
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * `saved_once`: what a step created is kept, and kept once (2026-12-29, two defects no other check found).
 *
 * - The text must be on the page within the window.
 * - Two rows of one list that say the same but for their numbers are one thing saved twice: FAILED. Unless the
 *   tester's page sent the same accepted request again more than [ONE_CLICK] after the first: then the tester itself
 *   submitted twice, which says nothing about the site: INCONCLUSIVE.
 * - The page is loaded again (never sending a form again). A text that stood in a list before and is gone now was only
 *   shown, not kept: FAILED.
 *
 * What the reload cannot decide is said in the note instead of being failed: a text that was in no list (a message), a
 * page that opened as another view (another address, heading, chosen tab, or a sign-in), one that shows only a part
 * of its list, or one that keeps nothing at all (it asked no server and stored nothing in the browser: a demo).
 */
internal class SavedOnceCheck {
    suspend fun check(
        spec: AssertionSpec.SavedOnce,
        rendered: AssertionSpec.SavedOnce,
        input: AssertionInput,
        lastVisibleText: AssertionResult?,
    ): AssertionResult {
        val result = Results(spec, rendered)
        val session = input.session ?: return result.of(Verdict.FAILED, null, "no browser session for this actor")
        val unseen = lastVisibleText?.takeIf { it.verdict == Verdict.FAILED }?.spec as? AssertionSpec.VisibleText
        if (unseen?.text == spec.text) {
            return result.of(Verdict.NOT_APPLICABLE, null, "the preceding visible_text already failed for this text")
        }
        if (!seen(session, rendered.text, spec.within)) {
            return result.of(Verdict.FAILED, "not seen within ${AssertionText.ms(spec.within)}", nothingSent(input))
        }
        val before =
            session.rowsWith(rendered.text)
                ?: return result.of(Verdict.INCONCLUSIVE, "seen", "this session cannot read the page's lists")
        if (before.alike > 1) return duplicate(result, before, input)

        val address = session.currentUrl()
        session.reload()
        val still = seen(session, rendered.text, spec.within)
        val after = session.rowsWith(rendered.text) ?: before
        if (after.alike > 1) return duplicate(result, after, input)
        if (still) return result.of(Verdict.PASSED, "there once, also after a reload", null)

        val wrote = wrote(input)
        val undecided =
            when {
                before.rows == 0 -> "the text stood in no list of the page"
                before.inFrame -> "it stood in a frame, which begins again at its first page"
                pathOf(session.currentUrl()) != pathOf(address) -> "the page opened at another address"
                after.view != before.view -> "the page opened another view"
                before.partial || after.partial -> "the page shows only a part of its list"
                before.keeps -> null
                wrote == null -> "the browser was opened again meanwhile, so nobody can tell whether the page sent it off"
                !wrote -> "the page has no place to keep anything, neither a server nor the browser"
                else -> null
            }
        if (undecided != null) {
            return result.of(Verdict.PASSED, "there once", "not judged after a reload, where the text was not seen: $undecided")
        }
        return result.of(
            Verdict.FAILED,
            "gone after a reload",
            "the page showed it in a list, but loading the page again did not: it was not kept",
        )
    }

    /**
     * Why a text that is not there says nothing about how the site keeps things: no request that writes left the page since the
     * step began. Null when one did, or when nobody can tell.
     */
    suspend fun nothingSent(input: AssertionInput): String? {
        val session = input.session ?: return null
        val since = input.actionStartedAt ?: return null
        return try {
            if (session.mutations(since).isNotEmpty()) return null
            val field = if (session.isSelectorVisible(HELD_BACK)) session.readAttribute("$HELD_BACK >> nth=0", "name").orEmpty() else null
            val why =
                when {
                    field == null -> ""
                    field.isEmpty() -> ": the browser held the form back, as a field of it is empty or wrong"
                    else -> ": the browser held the form back, as its field '$field' is empty or wrong"
                }
            "the page was seen to send nothing during this step, so there was nothing to save$why"
        } catch (e: BrowserActionException) {
            null
        }
    }

    private suspend fun duplicate(
        result: Results,
        rows: TextRows,
        input: AssertionInput,
    ): AssertionResult {
        val observed = "${rows.alike} rows that say the same"
        val again =
            try {
                sentAgain(input)
            } catch (e: RequestsUnknownException) {
                return result.of(Verdict.INCONCLUSIVE, observed, "${e.message}: the tester may have sent it twice")
            } ?: return result.of(Verdict.FAILED, observed, "one step left the same thing in the list ${rows.alike} times")
        return result.of(Verdict.INCONCLUSIVE, observed, "the tester's page sent it more than once ($again), so the site may be right")
    }

    /** Whether the page sent something that writes since the step began; null when nobody can tell. */
    private suspend fun wrote(input: AssertionInput): Boolean? {
        val since = input.actionStartedAt ?: return false
        return try {
            input.session
                ?.mutations(since)
                .orEmpty()
                .isNotEmpty()
        } catch (e: RequestsUnknownException) {
            true.takeIf { e.seen.isNotEmpty() }
        }
    }

    /** The accepted request the tester's page sent again after a pause no single click explains; null when there is none. */
    private suspend fun sentAgain(input: AssertionInput): String? {
        val since = input.actionStartedAt ?: return null
        return input.session
            ?.mutations(since)
            .orEmpty()
            .filter { it.status < REFUSED_FROM }
            .groupBy { Triple(it.method, it.origin, it.path) }
            .values
            .firstOrNull { sent -> sent.zipWithNext().any { (first, next) -> first.at.elapsedUntil(next.at) > ONE_CLICK } }
            ?.let { sent -> "${sent.first().describe()}, ${sent.size} times" }
    }

    private suspend fun seen(
        session: BrowserSession,
        text: String,
        within: Duration,
    ): Boolean = if (within >= MIN_WAIT) session.waitForText(text, within).found else session.isTextVisible(text)

    private fun pathOf(url: String): String = url.substringBefore('?').trimEnd('/')

    private class Results(
        private val spec: AssertionSpec,
        private val rendered: AssertionSpec,
    ) {
        fun of(
            verdict: Verdict,
            observed: String?,
            note: String?,
        ) = AssertionResult(spec, verdict, EvidenceSource.RECEIVER, AssertionText.describe(rendered), observed, latency = null, note = note)
    }

    private companion object {
        /** A zero browser timeout would mean "wait forever". */
        val MIN_WAIT = 1.milliseconds
        const val REFUSED_FROM = 400

        /** Fields a browser marks when it does not let a form go; before anybody sends it they are not marked. */
        const val HELD_BACK = ":is(input, select, textarea):user-invalid"

        /** One click's requests go out together; a tester decides to press again only after looking at the page. */
        val ONE_CLICK = 700.milliseconds
    }
}
