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

package az.petek.app.diagnostics

import az.petek.core.error.PetekException
import az.petek.explorer.domain.RobotsRules
import java.net.URI

/**
 * Reads what a site's `robots.txt` asks of automated visitors, before a run writes to a site that is open for testing
 * but not the caller's. No such file (any answer but `200` and a server error) asks nothing; a file that cannot be read
 * now stops the run, since what it closes is not known (RFC 9309, section 2.3.1).
 */
internal class RobotsFile(
    private val http: HttpProbe,
) {
    suspend fun rules(target: URI): RobotsRules {
        val file = target.resolve("/robots.txt")
        return when (val answer = http.get(file)) {
            is HttpCheck.Unreachable -> {
                throw PetekException(
                    "$file cannot be read (${answer.error}), so it is not known which pages it closes to automated visitors.",
                )
            }

            is HttpCheck.Answered -> {
                when {
                    answer.status == OK -> RobotsRules.parse(answer.bodyStart)

                    answer.status >= SERVER_ERROR -> throw PetekException(
                        "$file answers HTTP ${answer.status}, so it is not known which pages it closes.",
                    )

                    else -> RobotsRules.NONE
                }
            }
        }
    }

    companion object {
        /** How much of the file is read: what RFC 9309 asks a crawler to read at least. */
        const val MAX_BYTES = 512 * 1024

        private const val OK = 200
        private const val SERVER_ERROR = 500
    }
}
