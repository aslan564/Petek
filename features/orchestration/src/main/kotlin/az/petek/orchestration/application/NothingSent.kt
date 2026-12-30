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

package az.petek.orchestration.application

import az.petek.agent.domain.ActionOutcome
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.FormField
import az.petek.browser.domain.RealtimeTransport
import az.petek.core.time.HarnessTimestamp
import kotlinx.coroutines.CancellationException

/**
 * An agent may believe that it sent a form which the browser held back, for a field that is empty or too long, and the
 * page often says nothing that stays. So when an agent says that something was sent, saved or created and its browser saw no
 * request that could have done it, the outcome says so. A fact for whoever reads it: the outcome stays what it was.
 */
internal object NothingSent {
    private const val DONE = "(?:sent|submitted|saved|created|posted|registered)"

    /**
     * That something was sent, saved or created, in the four languages an agent writes; as something that was done, for a
     * list also has "3 saved items" and a "created" column.
     */
    private val SAID_DONE =
        Regex(
            "\\b(?:I|we|I've|have|has|was|were|been|successfully|and)\\s+$DONE\\b|" +
                "\\b$DONE\\s+(?:the|an?|it|my|this|successfully)\\b|\\b$DONE\\s*(?:[.!;,]|$)|" +
                "göndərildi|göndərdim|yaradıldı|yaratdım|saxlanıldı|saxladım|" +
                "(?:отправил|отправлен|создал|создан|сохранил|сохран[её]н)[аоы]?(?!\\p{L})|" +
                "gönderildi|gönderdim|oluşturuldu|oluşturdum|kaydedildi|kaydettim",
            RegexOption.IGNORE_CASE,
        )

    /** What the page itself says, as the agent quotes it: "the status 'Sent' is shown". */
    private val QUOTED = Regex("«[^»]*»|“[^”]*”|\"[^\"]*\"|(?<!\\p{L})'[^']*'(?!\\p{L})")

    /** [outcome] of an agent's own action begun at [since], with that sentence when it is due. */
    suspend fun note(
        session: BrowserSession,
        outcome: ActionOutcome,
        since: HarnessTimestamp,
    ): ActionOutcome {
        if (!SAID_DONE.containsMatchIn(QUOTED.replace(outcome.summary, " "))) return outcome
        val invalid =
            try {
                if (session.mutations(since).isNotEmpty() || maySendUnseen(session)) return outcome
                session.count(FormField.INVALID)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return outcome
            }
        val fields = if (invalid == 0) "" else "; $invalid field(s) of the page are empty or wrong by the page's own rules"
        return outcome.copy(
            summary = "${outcome.summary} The browser saw no request to the site that saves something during this step$fields.",
        )
    }

    /** Whether the page can send something [BrowserSession.mutations] does not tell: elsewhere, over a socket, or not answered yet. */
    private suspend fun maySendUnseen(session: BrowserSession): Boolean {
        val seen = session.networkObservation()
        return seen.pendingCalls > 0 || seen.otherOrigins.isNotEmpty() || RealtimeTransport.WEBSOCKET in seen.transports
    }
}
