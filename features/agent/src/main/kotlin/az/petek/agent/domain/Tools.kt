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

import kotlinx.serialization.json.JsonObject
import kotlin.time.Duration

/**
 * The complete whitelist of what an LLM agent may do (AGENTS.md rule 3). A new capability is a new subtype
 * here plus its executor — never a prompt change. `text` may contain harness placeholders such as
 * `{self.password}` or `{vars.email_code}`; the harness substitutes them, so secrets never reach the LLM.
 */
sealed interface AgentAction {
    val toolName: String

    data class Navigate(
        val url: String,
    ) : AgentAction {
        override val toolName = "navigate"
    }

    data class Click(
        val ref: Int,
    ) : AgentAction {
        override val toolName = "click"
    }

    /** Presses [key] (for example `Enter` or `Control+A`) on element [ref]. */
    data class Press(
        val ref: Int,
        val key: String,
    ) : AgentAction {
        override val toolName = "press"
    }

    data class Type(
        val ref: Int,
        val text: String,
        val submit: Boolean,
    ) : AgentAction {
        override val toolName = "type"
    }

    data class Select(
        val ref: Int,
        val option: String,
    ) : AgentAction {
        override val toolName = "select"
    }

    /**
     * Attaches one of the test files ([UploadFiles], `PETEK_UPLOADS_DIR`) to the file field or upload button [ref]:
     * [file] is its name in that folder, never a path of the machine.
     */
    data class UploadFile(
        val ref: Int,
        val file: String,
    ) : AgentAction {
        override val toolName = "upload_file"
    }

    /**
     * Fills several fields of one form in a single decision, so a form costs one AI answer instead of one per field.
     * Each field is typed into, or chosen in when the page shows it as a `<select>`, in order; [submitRef], when given,
     * is clicked last. The harness checks every field before it touches any, runs them one by one, records each as its
     * own evidence and stops at the first field that fails or once the page moves to another address.
     */
    data class FillForm(
        val fields: List<FormField>,
        val submitRef: Int?,
    ) : AgentAction {
        override val toolName = "fill_form"

        companion object {
            /** The most fields one `fill_form` may hold. */
            const val MAX_FIELDS = 10
        }
    }

    /**
     * Looks on the current page for the elements whose name, test id or value contains [text] and lists them from now
     * on, however long the page is (a long page's list leaves elements out). Changes nothing on the page.
     */
    data class FindElement(
        val text: String,
    ) : AgentAction {
        override val toolName = "find_element"
    }

    /**
     * Shows the next part of the current page's text from now on: a long page's text does not fit into one prompt. After
     * the last part it starts again. Changes nothing on the page; an action on the page goes back to the first part.
     */
    data object ReadPage : AgentAction {
        override val toolName = "read_page"
    }

    data class ReadText(
        val selector: String,
    ) : AgentAction {
        override val toolName = "read_text"
    }

    /** Waits for [text]; [exact] wants whole words, else a part of a longer word is enough. */
    data class WaitText(
        val text: String,
        val timeout: Duration,
        val exact: Boolean = false,
    ) : AgentAction {
        override val toolName = "wait_text"
    }

    /**
     * Waits [duration] and does nothing else: the site needs time (a rate limit, a job that finishes later). A passed
     * step, never a failure, and pausing again on the same page is not a loop.
     */
    data class Pause(
        val duration: Duration,
    ) : AgentAction {
        override val toolName = "pause"
    }

    /** Harness reads the newest verification e-mail for this agent and stores it as `{vars.email_code}`. */
    data object GetEmailCode : AgentAction {
        override val toolName = "get_email_code"
    }

    /**
     * Harness reads the newest phone code (OTP) sent to this agent's phone from the target's test API
     * (`GET /test/otp/{phone}`, docs/TARGET_CONTRACT.md) and stores it as `{vars.phone_code}`. The test mode sends no
     * SMS, so this is the only way a `do` step can pass the site's phone-verification step.
     */
    data object GetPhoneCode : AgentAction {
        override val toolName = "get_phone_code"
    }

    /**
     * Something looks wrong: [claim] is handed to the step's [SuspicionDesk], where code tries it. Offered only to a tester
     * that looks for mistakes on its own (`suspicions`); what the model thinks of the page is never a finding by itself.
     */
    data class Suspect(
        val claim: Claim,
    ) : AgentAction {
        override val toolName = "suspect"
    }

    data class Done(
        val summary: String,
        val success: Boolean,
        val objectId: String?,
    ) : AgentAction {
        override val toolName = "done"
    }

    data class ReportProblem(
        val kind: ProblemKind,
        val note: String,
    ) : AgentAction {
        override val toolName = "report_problem"
    }
}

/** One field of [AgentAction.FillForm]: element [ref] of the snapshot gets [text] (placeholders allowed). */
data class FormField(
    val ref: Int,
    val text: String,
)

enum class ProblemKind(
    val key: String,
) {
    BUG("bug"),
    BLOCKED("blocked"),
    PERMISSION_DENIED("permission_denied"),
    UNEXPECTED_UI("unexpected_ui"),
    OTHER("other"),
    ;

    companion object {
        fun fromKey(key: String): ProblemKind = entries.firstOrNull { it.key == key.trim().lowercase() } ?: OTHER
    }
}

data class AgentDecision(
    val reason: String,
    val action: AgentAction,
)

sealed interface DecisionParse {
    data class Valid(
        val decision: AgentDecision,
    ) : DecisionParse

    /** The model produced something outside the whitelist or with missing arguments. */
    data class Invalid(
        val error: String,
    ) : DecisionParse
}

/**
 * The single JSON shape the model must answer with, and its strict parser.
 * Shape: `{"reason": str, "tool": enum, ...tool args}`; unknown tools or missing args -> [DecisionParse.Invalid].
 */
interface DecisionProtocol {
    val toolNames: List<String>

    /** Whether the tester may hand in suspicions ([AgentAction.Suspect]). */
    val suspects: Boolean get() = false

    fun responseSchema(): JsonObject

    /** Human-readable tool reference for the system prompt. */
    fun describeTools(): String

    fun parse(output: JsonObject): DecisionParse
}

/** Detects the agent going in circles: the same action on the same page again and again (see [RepeatedStateLoopDetector]). */
interface LoopDetector {
    /** Returns true when [action], chosen on [page] (a fingerprint of what the model saw), completes a loop. */
    fun register(
        action: AgentAction,
        page: String,
    ): Boolean

    fun reset()
}
