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
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private val logger = KotlinLogging.logger {}

/**
 * Runs [trial] while nothing that writes can leave the browser, except what one of [asked] asked when the page was opened; null when
 * the browser cannot promise that. However the trial ends, the page is left before requests are let out again: what it puts off for a
 * moment, or sends again after it failed, must not go out behind the trial, and the steps after this one need to write.
 */
internal suspend fun <T : Any> RunTrace.whileNothingIsSent(
    asked: Set<String>,
    trial: suspend () -> T?,
): T? {
    val session = runtime.session
    try {
        return if (session.holdWrites(asked)) trial() else null
    } finally {
        withContext(NonCancellable) {
            try {
                try {
                    session.reload()
                } catch (_: BrowserActionException) {
                    session.navigate("about:blank")
                }
            } catch (e: BrowserActionException) {
                logger.debug { "The page was not left before writes were let out again: ${e.message}" }
            } finally {
                session.releaseWrites()
            }
        }
    }
}
