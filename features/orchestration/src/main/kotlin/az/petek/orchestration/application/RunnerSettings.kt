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

import az.petek.browser.domain.BrowserProxy
import az.petek.identity.domain.GivenAccount
import java.net.URI
import java.nio.file.Path

/**
 * Environment-dependent settings of [DefaultCampaignRunner] (they come from `.env`, not from the campaign).
 *
 * @property mailDomain catch-all test domain used for every generated e-mail, e.g. `test.portal.example`.
 * @property mailbox the owner's own inbox; when set every tester gets its `+` address instead (Faza 16).
 * @property storageRoot directory for per-agent browser storage state: `<storageRoot>/<runId>/<agentId>.json`.
 * @property activatingRunFunctions `run` functions that log an agent in; a successful setup step running one of them
 *   (or any successful setup `do` step, which is how a UI sign-up is written) marks the identity ACTIVE.
 */
data class RunnerSettings(
    val mailDomain: String,
    val storageRoot: Path,
    val mailbox: String? = null,
    /** Send `X-Petek-Correlation-Id` with every tester request (`PETEK_CORRELATION_HEADER`, Faza 14). */
    val correlationHeader: Boolean = false,
    val activatingRunFunctions: Set<String> = DEFAULT_ACTIVATING_RUN_FUNCTIONS,
    /** `run` functions that only check the site: a tester whose setup step of one of them fails has lost nothing and stays. */
    val checkingRunFunctions: Set<String> = DEFAULT_CHECKING_RUN_FUNCTIONS,
    /** The owner's accounts for a target (its profile's `accounts`); `login` testers sign in with them (Faza 18). */
    val accounts: (URI) -> List<GivenAccount> = { emptyList() },
    /**
     * One proxy per live tester (`PETEK_PROXIES`, Faza 21): tester *n* of a wave goes out through proxy *n*. When there
     * are fewer proxies than live testers the run does not start and says so. Empty: every tester shares the machine's IP.
     */
    val proxies: List<BrowserProxy> = emptyList(),
    /**
     * Hosts besides a target's own that its testers may open (its profile's `allowed_hosts`, `PETEK_ALLOWED_HOSTS`): a
     * sign-in service, the host of an e-mail link (Faza 24.9). Every other host is off the site.
     */
    val allowedHosts: (URI) -> Set<String> = { emptySet() },
    /**
     * A target's production hosts (`PETEK_PRODUCTION_HOSTS`, its profile's `production_hosts`): no tester page opens one
     * or writes to one, the target itself excepted when the owner allowed it (AGENTS.md rule 8).
     */
    val productionHosts: (URI) -> Set<String> = { emptySet() },
    /**
     * How many testers this machine is advised to carry at once (`petek capacity`), asked once at each run's start for
     * the run's `capacity` record; null when it cannot tell. [az.petek.orchestration.domain.RunOptions.capacityAdvice]
     * wins when the caller knew it already.
     */
    val capacityAdvice: suspend () -> Int? = { null },
    /**
     * How many testers this machine's memory carries at once, asked once at each run's start for the memory guard; null
     * when it cannot tell, and then nothing is stopped. [az.petek.orchestration.domain.RunOptions.memoryCapacity] wins.
     */
    val memoryCapacity: suspend () -> Int? = { null },
) {
    init {
        require(mailDomain.isNotBlank()) { "mailDomain must not be blank" }
    }

    companion object {
        val DEFAULT_ACTIVATING_RUN_FUNCTIONS: Set<String> = setOf("register_owner", "register_and_login", "login")
        val DEFAULT_CHECKING_RUN_FUNCTIONS: Set<String> =
            setOf(
                "site_health",
                "direct_url",
                "page_checks",
                "empty_form",
                "form_trials",
                "search_form",
                "list_checks",
                "double_click",
                "edit_form",
                "wrong_login",
                "record_checks",
                "basket_checks",
                "form_parts",
                "control_checks",
                "markup_form",
            )
    }
}
