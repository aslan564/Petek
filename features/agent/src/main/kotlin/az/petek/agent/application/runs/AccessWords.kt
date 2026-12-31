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

import az.petek.browser.domain.AccessFacts

/** `page_checks`' `access`: what [AccessFacts] says in the words of the outcome, the worst first. */
internal object AccessWords {
    fun problems(facts: AccessFacts): List<String> =
        listOfNotNull(
            facts.unnamedFields.ifNotEmpty { "has field(s) without a label a screen reader could say: ${quoted(it)}" },
            facts.unnamedControls.takeIf { it > 0 }?.let { count ->
                "has $count button(s) or link(s) without a name" +
                    facts.nearUnnamed.ifNotEmpty { " (near ${quoted(it.take(2))})" }.orEmpty()
            },
            facts.mouseOnly.takeIf { it > 0 }?.let {
                "has $it part(s) only a mouse can press, the keyboard never reaches them: ${quoted(facts.firstMouseOnly.take(FEW))}"
            },
            facts.tabJump?.let { (from, to) -> "sends the Tab key back from '$from' to '$to', which stands before it" },
            facts.starred.ifNotEmpty { "marks ${quoted(it)} as needed only by a star, which a screen reader does not say" },
            facts.signs.ifNotEmpty { "has button(s) called only by a sign: ${quoted(it)}" },
            facts.faint.ifNotEmpty { all ->
                "has text that is hard to read on its background: " +
                    all.take(FEW).joinToString { "'${it.text}' (contrast ${it.ratio}, at least 4.5 is needed)" }
            },
        )

    private fun quoted(names: List<String>) = names.joinToString { "'$it'" }

    private inline fun <T> List<T>.ifNotEmpty(say: (List<T>) -> String): String? = if (isEmpty()) null else say(this)

    private const val FEW = 3
}
