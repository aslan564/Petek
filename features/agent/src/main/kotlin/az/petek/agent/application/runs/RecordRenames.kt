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

import az.petek.agent.domain.FailureReason
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * What an edit should not take any more than the form for a new record does: a name another record has, and a name of
 * blanks. Both are tried on two records made for it, so the one the other checks follow keeps its name.
 */
internal class RecordRenames(
    private val trace: RunTrace,
    private val pages: RecordPages,
    private val maker: RecordMaker,
    private val findings: RecordFindings,
) {
    private val session get() = trace.runtime.session

    /** [refusesBlanks] and [refusesSameName] say what the form for a new record refused for its name. */
    suspend fun check(
        refusesBlanks: Boolean,
        refusesSameName: Boolean,
    ) {
        val other = made() ?: return untried()
        val record = made() ?: return untried()
        // Blanks first: where the site takes one name twice, a record without its name would hide behind the other.
        val kept = blanks(record, refusesBlanks)
        sameName(if (kept) record else made() ?: return untried(), other, refusesSameName)
    }

    private fun untried() {
        findings.untried += NAME
    }

    private suspend fun made(): MadeRecord? {
        val name = maker.usual("adını")
        return maker.send("a new record", maker.taken, name = { name })?.takeIf { maker.kept(it) && it.listed != null }
    }

    /** One record gets the name of another: a site refuses that, or shows both. Where one is left, the other was lost. */
    private suspend fun sameName(
        record: MadeRecord,
        other: MadeRecord,
        refusesSameName: Boolean,
    ) {
        if (pages.rowsOf(other) != 1 || !pages.shows(record.name.code, NOW)) return untried()
        val edit = pages.edit(record) ?: return untried()
        // A site that keeps names for good has no such edit.
        if (!edit.named) return
        val result = send(edit, other.name.whole, "the name of another record") ?: return
        findings.judged++
        if (!result.taken) return
        var rows: Int? = null
        repeat(TRIES) { attempt ->
            if (attempt > 0) delay(GAP)
            rows = pages.rowsOf(other) ?: return
            // The old name is still there: the site refused it in its own way.
            if (pages.shows(record.name.code, NOW)) return
            if (rows != 1) return@repeat
        }
        val took = "an edit took the name of another record (${result.describe()})"
        when {
            rows == 1 -> findings.found(FailureReason.RECORD_WRONG, "$took, and the list shows one of the two")
            refusesSameName -> findings.found(FailureReason.RULE_BROKEN, "$took, which the site refuses for a new one")
        }
    }

    /**
     * A refused edit leaves what was typed; one that is taken leaves the record without the name it has to have. Whether the
     * record still has its name.
     */
    private suspend fun blanks(
        record: MadeRecord,
        refusesBlanks: Boolean,
    ): Boolean {
        val edit = pages.edit(record) ?: return true.also { untried() }
        if (!edit.named) return true
        // A name nobody needs may be blank, and a record without one could not be told from others afterwards.
        if (!refusesBlanks && !trace.mustBeFilled(edit.name)) return true
        val beside =
            record.typed
                .filter { it.text != null && it.text.code != record.name.code }
                .mapNotNull { edit.like(it.field) }
                .firstOrNull { it.selector != edit.name.selector && trace.isVisible(it.selector) }
        val text = maker.usual("yanında")
        if (beside != null) trace.fill(beside.selector, text.whole)
        val result = send(edit, BLANKS, "nothing but blanks for its name") ?: return true
        findings.judged++
        if (result.refused && beside != null) {
            // The form has to be there still; another page says nothing.
            if (session.fieldValue(edit.name.selector) == null) return true
            val now = session.fieldValue(beside.selector) ?: return true
            if (text.code !in now) {
                findings.found(
                    FailureReason.UNEXPECTED_RESULT,
                    "an edit refused for its name (${result.describe()}) loses what was typed in '${labelOf(beside)}'",
                )
            }
            return true
        }
        if (!result.taken) return true
        repeat(TRIES) { attempt ->
            if (attempt > 0) delay(GAP)
            if (!pages.openList(record) || pages.shows(record.name.code)) return true
        }
        findings.found(
            FailureReason.RULE_BROKEN,
            "an edit took nothing but blanks for its name (${result.describe()}), " +
                (if (refusesBlanks) "which the site refuses for a new one" else "which the page marks as needed") +
                "; one test record is left on the site without a name",
        )
        return false
    }

    /** Sends [edit] with the name [name]; null when the site broke, which is told. */
    private suspend fun send(
        edit: EditForm,
        name: String,
        what: String,
    ): FormResult? {
        trace.fill(edit.name.selector, name)
        val result = trace.sendForm(edit.submit, emptyList(), mapOf(edit.name.selector to name))
        if (result.writes.none { it.status >= SERVER_ERROR }) return result
        findings.found(FailureReason.UNHEALTHY_PAGE, "the site answered with an error to an edit with $what (${result.describe()})")
        return null
    }

    companion object {
        const val NAME = "another record's name and blanks in an edit"
        private const val BLANKS = "   "
        private const val TRIES = 2
        private const val SERVER_ERROR = 500
        private val NOW = 300.milliseconds
        private val GAP = 2.seconds
    }
}
