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

package az.petek.core.model

import java.time.LocalDate

/**
 * A difference of the site the owner already knows about, written beside one check of the scenario
 * (`known_issue: {id, reason, until}`): while the note holds, that check failing does not turn the run red.
 *
 * It covers one check, never a whole step, so an unexpected error of the same step still fails the run. [id] is the
 * tracker's number or link, [reason] says what the site does. [until] is mandatory: the last day the note holds, so a
 * forgotten note cannot hide a defect for ever.
 */
data class KnownIssue(
    val id: String,
    val reason: String,
    val until: LocalDate,
) {
    /** Whether the note still holds on [day]; its last day counts. An unknown day proves nothing, so it does not. */
    fun holdsOn(day: LocalDate?): Boolean = day != null && !day.isAfter(until)

    companion object {
        const val MAX_CHARS = 300
    }
}
