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
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserContextLostException
import az.petek.evidence.domain.StepStatus

/**
 * [RunTrace.opens] for a page a check looks at on the way (an entry of a list, its next page): false, with a note, also when
 * the browser could not open it. One such page must not cost what was found on all the others.
 */
internal suspend fun RunTrace.opensOrSkips(pathRef: String): Boolean =
    try {
        opens(pathRef)
    } catch (e: BrowserContextLostException) {
        throw e
    } catch (e: BrowserActionException) {
        note("open $pathRef", StepStatus.SKIPPED, e.message)
        false
    }
