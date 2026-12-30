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

package az.petek.browser.domain

/** Failures of the tester's own network, away for a moment or closed by its proxy: the site had no part in what did not load. */
object OwnNetwork {
    private val ERRORS = listOf("ERR_NETWORK_CHANGED", "ERR_INTERNET_DISCONNECTED", "ERR_NETWORK_IO_SUSPENDED")

    /** Whether [error], as the browser words it, says that the tester's own network was away or changed. */
    fun failed(error: String): Boolean = ERRORS.any { it in error }

    /** The tester's own way out refused the address: nothing the site did or can mend. */
    private val PROXY = listOf("ERR_TUNNEL_CONNECTION_FAILED", "ERR_PROXY_CONNECTION_FAILED")

    /**
     * Whether [error] says that the tester's own proxy let nobody through to the address. A name nobody knows
     * (`ERR_NAME_NOT_RESOLVED`) is no such proof: a visitor may not get there either.
     */
    fun keptAway(error: String): Boolean = PROXY.any { it in error }
}
