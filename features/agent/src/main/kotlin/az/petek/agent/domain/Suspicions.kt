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

package az.petek.agent.domain

import az.petek.browser.domain.PageSnapshot

/**
 * What a tester may say is wrong with a page it worked with. The set is closed because code, never the model, decides
 * whether a claim is true (AGENTS.md rule 2): each relation is one code can look up on the page by itself.
 */
enum class Relation(
    val key: String,
) {
    /** Going back from the last action left the choice it made on the page, although the address is the one before it. */
    BACK("back"),

    /** A reload lost the choice, although the address still asks for it. */
    RELOAD("reload"),

    /** A row of the table does not fit the choice made: its [Claim.column] is not [Claim.comparison] [Claim.value]. */
    ROWS_OBEY("rows_obey"),

    /** A text that a row of the list shows was searched for, and the row is not found. */
    FINDS("finds"),

    /** The number in a line of the page is not the number of rows the list shows. */
    COUNT("count"),

    /** The number in a line of the page is not the sum of a column. */
    SUM("sum"),

    /** What was done makes the site answer with a server error. */
    BREAKS("breaks"),
    ;

    companion object {
        fun fromKey(key: String): Relation? = entries.firstOrNull { it.key == key.trim().lowercase() }
    }
}

/** How a cell must compare with [Claim.value] for a row to belong to the choice made. */
enum class Comparison(
    val key: String,
) {
    IS("is"),
    IS_NOT("is_not"),
    CONTAINS("contains"),
    NOT_CONTAINS("not_contains"),
    STARTS("starts"),
    ENDS("ends"),
    MORE("more"),
    AT_LEAST("at_least"),
    LESS("less"),
    AT_MOST("at_most"),
    EMPTY("empty"),
    NOT_EMPTY("not_empty"),
    ;

    val needsValue: Boolean get() = this != EMPTY && this != NOT_EMPTY

    companion object {
        fun fromKey(key: String): Comparison? = entries.firstOrNull { it.key == key.trim().lowercase() }
    }
}

/**
 * One suspicion, as the model says it: only a proposal of where to look.
 *
 * @property text the choice made (back, reload), the text searched for (finds) or the words of the line with the number
 *   (count, sum), as the page shows them.
 * @property note what the tester thinks is wrong, for the report; code never judges by it.
 */
data class Claim(
    val relation: Relation,
    val note: String,
    val text: String = "",
    val column: String = "",
    val comparison: Comparison? = null,
    val value: String = "",
)

/**
 * Takes the suspicions of a tester that looks for mistakes on its own. It is told every action the tester made on the
 * page, so it can make the same ones again on a page opened anew and see for itself.
 */
interface SuspicionDesk {
    /**
     * Why [action], decided on [snapshot], is not made while looking for mistakes; null when it may be. It is asked before every
     * action, and throws to end the step when the page can no longer be kept from changing something; so does [check].
     */
    suspend fun refusal(
        action: AgentAction,
        snapshot: PageSnapshot,
    ): String?

    /** [action] was made on [snapshot]; [text] is what was really typed or chosen, which must not be shown to anybody. */
    fun did(
        action: AgentAction,
        text: String?,
        snapshot: PageSnapshot,
    )

    /** Tries [claim] and says to the tester what came of it. The page is then the one the tester started on, opened anew. */
    suspend fun check(claim: Claim): String
}
