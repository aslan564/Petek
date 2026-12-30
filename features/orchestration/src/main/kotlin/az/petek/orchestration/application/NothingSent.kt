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
import az.petek.core.time.HarnessTimestamp
import kotlinx.coroutines.CancellationException

/**
 * An agent may believe that it sent a form which the browser held back, for a field that is empty or too long, and the
 * page often says nothing that stays. So when an agent says that something was sent, saved or created and its browser saw no
 * request that could have done it, the outcome says so. A fact for whoever reads it: the outcome stays what it was.
 */
internal object NothingSent {
    /** The fields the browser itself holds a form back for. */
    const val INVALID_FIELDS = "input:invalid, select:invalid, textarea:invalid"

    /** That something was sent, saved or created, in the four languages an agent writes. */
    private val SAID_DONE =
        Regex(
            "\\b(?:sent|submitted|saved|created|posted|registered)\\b|" +
                "göndərildi|göndərdim|yaradıldı|yaratdım|saxlanıldı|saxladım|" +
                "отправ(?:ил|лен)|созда(?:л|н)|сохран(?:ил|[её]н)|" +
                "gönderildi|gönderdim|oluşturuldu|oluşturdum|kaydedildi|kaydettim",
            RegexOption.IGNORE_CASE,
        )

    /** [outcome] of an agent's own action begun at [since], with that sentence when it is due. */
    suspend fun note(
        session: BrowserSession,
        outcome: ActionOutcome,
        since: HarnessTimestamp,
    ): ActionOutcome {
        if (!SAID_DONE.containsMatchIn(outcome.summary)) return outcome
        val invalid =
            try {
                if (session.mutations(since).isNotEmpty()) return outcome
                session.count(INVALID_FIELDS)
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
}
