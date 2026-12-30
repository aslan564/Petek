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

package az.petek.app.panel

import az.petek.dashboard.domain.ExplorationStatus
import az.petek.dashboard.domain.ExplorationView

/**
 * What the exploration before a run did not see, in the owner's words: a run whose scenario was written from half of a site
 * must not read like one of all of it.
 *
 * @property unseen why nothing behind the sign-in was read, when none of the owner's accounts got in.
 * @property unread how many pages that were found stayed unread, when the page limit was used up or the browser was lost.
 * @property cut that the exploration ran out of time.
 */
internal class ScoutingGaps private constructor(
    val unseen: String?,
    val unread: String?,
    val cut: String?,
) {
    companion object {
        fun of(
            explored: ExplorationView,
            refusedAccounts: String?,
        ): ScoutingGaps =
            ScoutingGaps(
                unseen =
                    refusedAccounts?.let {
                        "DİQQƏT: verdiyiniz hesablardan heç biri sayta daxil ola bilmədi ($it); " +
                            "girişdən sonrakı səhifələr öyrənilməyib."
                    },
                // An exploration that finished has a message only when its page limit or a lost browser kept it from something.
                unread =
                    explored.message
                        ?.takeIf { explored.status == ExplorationStatus.FINISHED }
                        ?.let { "Run-dan əvvəlki kəşfiyyat: $it" },
                cut =
                    "Kəşfiyyatın vaxtı bitdi; ssenari onun gördüklərindən yazıldı."
                        .takeIf { explored.status == ExplorationStatus.TIMED_OUT },
            )
    }
}
