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
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.StoppedWrite
import az.petek.browser.domain.VisitCounters
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Deletes [work] by the button of its own page, and nothing else. The press is tried first while nothing that writes can leave the
 * browser: only when what it would send takes away [work] alone ([OwnWork.takesAwayAlone]) is it pressed for good.
 */
internal class OwnWorkRemoval(
    private val trace: RunTrace,
    private val work: OwnWork,
    private val findings: RecordFindings,
) {
    private val session get() = trace.runtime.session

    suspend fun check() {
        session.mutations(trace.now())
        val before = trace.now()
        if (!work.open()) return untried("its page did not open")
        val asked = session.mutations(before).map { "${it.method} ${it.origin.orEmpty()}${it.path}" }.toSet()
        var offered = false
        val stopped =
            trace.whileNothingIsSent(asked) {
                if (!work.open() || !session.stillHoldsWrites()) return@whileNothingIsSent null
                val opening = session.stoppedRequests().map { it.name }.toSet()
                offered = pressDelete()
                session.stoppedRequests().filterNot { it.name in opening }
            }
        if (stopped != null && !offered) return untried("its page offers no way")
        val changes = stopped.orEmpty().filterNot { BuildWords.asks(it.name) || isCounter(it) }
        if (changes.isEmpty() || !changes.all(work::takesAwayAlone)) return untried("it was not sure that only it would go")
        if (!work.open()) return untried("its page did not open")
        val said = BuildWords.goneIn(session.snapshot().visibleText)
        session.mutations(trace.now())
        val since = trace.now()
        if (!pressDelete()) return untried("its page offers no way now")
        val answers = session.mutations(since).filter(work::isAbout)
        val told = answers.joinToString { it.describe() }.ifEmpty { "no answer was seen" }
        // Taken for later (202) says nothing about now.
        if (answers.none { it.status < REFUSED_FROM } || answers.any { it.status == LATER }) return untried(told)
        findings.judged++
        for (wait in LOOKS) {
            delay(wait)
            // A page of the bin that says so, and offers to put it back, is how many sites keep what was deleted.
            if (!work.open() || !work.isHere() || saysGone(said)) return
        }
        findings.found(
            FailureReason.RECORD_WRONG,
            "the site took the deletion of ${work.kind} ($told), but its page still shows it as before",
        )
    }

    private suspend fun saysGone(before: Map<String, Int>) =
        BuildWords.goneIn(session.snapshot().visibleText).any { (word, times) -> times > (before[word] ?: 0) }

    private fun isCounter(write: StoppedWrite) = VisitCounters.covers(write.name.substringAfter(' '))

    /** Presses "Delete" of the open page, in its menu when it stands there, and says yes when it asks. */
    private suspend fun pressDelete(): Boolean {
        val before = session.snapshot().elements
        val direct = before.filter { it.enabled && BuildWords.deletes(it) }
        val button =
            when (direct.size) {
                1 -> direct.single()
                0 -> trace.inMenu(before, BuildWords::deletes)
                else -> null
            } ?: return false
        val standing = session.snapshot().elements
        trace.paced("press '${button.name}'") { session.click(button.ref) }
        delay(ANSWERED)
        val fresh = Confirmation.fresh(standing, session.snapshot().elements).filter { it.inDialog && it.enabled }
        val yes = fresh.filter { it.role != "link" && (BuildWords.deletes(it) || Confirmation.says(it)) }
        if (yes.isNotEmpty()) {
            val one = yes.singleOrNull() ?: return false
            trace.paced("press '${one.name}'") { session.click(one.ref) }
            delay(ANSWERED)
        }
        return true
    }

    private fun untried(why: String) {
        findings.untried += "deleting ${work.kind} ($why)"
    }

    private companion object {
        const val LATER = 202
        val ANSWERED = 1500.milliseconds
        val LOOKS = listOf(0.seconds, 2.seconds, 4.seconds)
    }
}

/** The one entry like [which] in a menu of the page; the menus are opened one after another, the last of the page first. */
internal suspend fun RunTrace.inMenu(
    before: List<PageElement>,
    which: (PageElement) -> Boolean,
): PageElement? {
    val session = runtime.session
    for (menu in before.filter(BuildWords::opensMenu).asReversed().take(MOST_MENUS)) {
        val now =
            session
                .snapshot()
                .elements
                .lastOrNull { it.role == menu.role && it.name == menu.name } ?: continue
        paced("press '${now.name}'") { session.click(now.ref) }
        delay(MENU_OPENS)
        val entries = session.snapshot().elements.filter { it.enabled && which(it) }
        if (entries.isNotEmpty()) return entries.singleOrNull()
        paced("press Escape") { session.pressSelector("body", "Escape") }
        delay(MENU_CLOSES)
    }
    return null
}

private const val MOST_MENUS = 4
private val MENU_OPENS = 600.milliseconds
private val MENU_CLOSES = 300.milliseconds
