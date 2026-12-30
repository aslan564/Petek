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

/** Failures of the tester's own network connection: whatever did not load meanwhile, the site had no part in it. */
object OwnNetwork {
    private val ERRORS = listOf("ERR_NETWORK_CHANGED", "ERR_INTERNET_DISCONNECTED", "ERR_NETWORK_IO_SUSPENDED")

    /** Whether [error], as the browser words it, says that the tester's own network was away or changed. */
    fun failed(error: String): Boolean = ERRORS.any { it in error }

    private val CLOSED_WAYS =
        listOf(
            "ENOTFOUND",
            "EAI_AGAIN",
            "ERR_NAME_NOT_RESOLVED",
            "ERR_TUNNEL_CONNECTION_FAILED",
            "ERR_PROXY_CONNECTION_FAILED",
            "HTTP Tunneling",
        )

    /**
     * Whether [error] of a request to another site may as well come from the tester's own network, which knows no such name
     * or lets nobody through to it: a company's proxy, a closed test environment.
     */
    fun keepsAway(error: String): Boolean = CLOSED_WAYS.any { it in error }
}
