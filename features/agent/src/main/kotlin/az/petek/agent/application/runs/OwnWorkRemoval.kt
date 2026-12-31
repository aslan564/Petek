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
import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.PageElement
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Deletes [work] by the button of its own page, and nothing else. The press is tried first while nothing that writes can leave the
 * browser: only when what it would send takes away [work] alone ([OwnWork.takesAwayAlone]) is it pressed for good, and then nothing
 * but such a request goes out.
 */
internal class OwnWorkRemoval(
    private val trace: RunTrace,
    private val work: OwnWork,
    private val guard: OwnGuard,
    private val findings: RecordFindings,
) {
    private val session get() = trace.runtime.session

    /** The page said that something is wrong since the last press. */
    private var wrong = false

    /** What the page said is wrong before anything was pressed, and what it says with its question open. */
    private var stood: Map<String, Int> = emptyMap()
    private var question: Map<String, Int> = emptyMap()

    suspend fun check() {
        var way: List<String>? = null
        val changes =
            guard.trial { page ->
                way = pressDelete(null)
                page.wanted()
            }
        if (changes == null) return untried("its page could not be tried without changing something")
        val tried = way ?: return untried("its page offers no way")
        if (changes.isEmpty() || !changes.all(work::takesAwayAlone)) return untried("it was not sure that only it would go")
        val sent = changes.map { it.name }.toSet()
        guard.letting(emptyList(), { work.takesAwayAlone(it) && it.name in sent }) { remove(tried, sent) }
    }

    /** Deletes it by the way that was [tried]; [sent] is what that sends. */
    private suspend fun remove(
        tried: List<String>,
        sent: Set<String>,
    ) {
        if (!work.open()) return untried("its page did not open")
        val said = BuildWords.goneIn(session.snapshot().visibleText)
        stood = session.refusals()
        val since = guard.begin()
        wrong = false
        question = emptyMap()
        pressDelete(tried) ?: return untried("its page offered another way than before")
        var answers = emptyList<ObservedMutation>()
        for (look in 0..ANSWER_LOOKS) {
            answers = session.mutations(since).filter { work.isAbout(it) && work.requestOf(it) in sent }
            if (answers.isNotEmpty()) break
            delay(ANSWERED)
        }
        // A word of refusal may be the page's answer to what was held back.
        if (guard.heldBack()) return untried(HELD)
        // "The last one cannot be deleted", said beside an answer that all is well.
        if (wrong || hears()) return untried("the page says that something is wrong")
        val told = answers.joinToString { it.describe() }.ifEmpty { "no answer was seen" }
        if (answers.none(work::tookNow)) return untried(told)
        for (wait in LOOKS) {
            delay(wait)
            val shown = work.open()
            // A page of the bin that says so, and offers to put it back, is how many sites keep what was deleted.
            if (!work.isHere() || saysGone(said)) {
                findings.judged++
                return
            }
            if (!shown) return untried("its page does not show it any more and does not say why")
        }
        findings.judged++
        findings.found(
            FailureReason.RECORD_WRONG,
            "the site took the deletion of ${work.kind} ($told), but its page still shows it as before",
        )
    }

    private suspend fun saysGone(before: Map<String, Int>) =
        BuildWords.goneIn(session.snapshot().visibleText).any { (word, times) -> times > (before[word] ?: 0) }

    /**
     * Presses "Delete" of the open page, in its menu when it stands there, and says yes when it asks; what was pressed on the way, or null
     * when there is none. With [known], what a trial pressed, nothing else is: a list that loads late may bring a "Delete" of its own.
     */
    private suspend fun pressDelete(known: List<String>?): List<String>? {
        val way = mutableListOf<String>()

        fun isKnown(step: String): Boolean {
            way += step
            return known == null || known.getOrNull(way.lastIndex) == step
        }
        val before = session.snapshot().elements
        val direct = before.filter { it.enabled && BuildWords.deletes(it) }
        val button = if (direct.isEmpty()) trace.inMenu(before, BuildWords::deletes) else direct.singleOrNull()
        if (button == null || leads(button)) return null
        if (!isKnown(
                "${if (direct.isEmpty()) "menu" else "page"} ${button.role} '${button.name}' under '${button.section.orEmpty()}'",
            )
        ) {
            return null
        }
        // No other look at the page since the button was found: each numbers its elements anew.
        trace.paced("press '${button.name}'") { session.click(button.ref) }
        val heard = hears()
        val asked = session.snapshot()
        val fresh = Confirmation.fresh(before, asked.elements).filter { it.inDialog && it.enabled }
        val yes = fresh.filter { BuildWords.deletes(it) || Confirmation.says(it) }
        if (yes.isNotEmpty()) {
            val one = yes.singleOrNull()?.takeUnless { leads(it) } ?: return null
            if (!isKnown("yes ${one.role} '${one.name}'")) return null
            trace.paced("press '${one.name}'") { session.click(one.ref) }
            // The question may stay until the answer is there.
            question = refusalsIn(asked.visibleText)
            wrong = hears()
        } else {
            // "This cannot be undone" of a question is no refusal; without one it is.
            wrong = heard
        }
        return way
    }

    /** Waits for the answer to a press; whether the page said meanwhile that something is wrong: a word may go again after a moment. */
    private suspend fun hears(): Boolean {
        var said = false
        repeat(ANSWERED_LOOKS) {
            delay(ANSWERED / ANSWERED_LOOKS)
            said = said || saysWrong()
        }
        return said
    }

    /** "This cannot be undone" is no refusal while the question is open; once it is gone, "cannot" is a word of the answer. */
    private suspend fun saysWrong(): Boolean {
        val isOpen = question.isNotEmpty() && session.snapshot().elements.any { it.inDialog }
        return session.saysWrong(if (isOpen) stood + question.mapValues { (word, times) -> maxOf(times, stood[word] ?: 0) } else stood)
    }

    /** A link is a question to the server, which nothing holds back, also when it is called an entry of a menu. */
    private suspend fun leads(element: PageElement) =
        element.role == "link" || session.readAttribute("[data-petek-ref=\"${element.ref}\"]", "href") != null

    private fun untried(why: String) {
        findings.untried += "deleting ${work.kind} ($why)"
    }

    private companion object {
        const val ANSWER_LOOKS = 4
        const val ANSWERED_LOOKS = 5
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
