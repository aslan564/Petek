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

package az.petek.core.security

import java.net.Inet6Address
import java.net.InetAddress

/**
 * A host that is this machine or a private network: loopback, the unspecified address, link-local, the private IPv4
 * ranges and IPv6 unique-local addresses. `localhost` and `*.localhost` count even before a lookup. Shared carrier
 * space (100.64/10) does not: other customers of the same carrier can sit there.
 */
object LocalHosts {
    fun isLocal(host: String): Boolean {
        val name = host.trim().removePrefix("[").removeSuffix("]")
        if (name.equals("localhost", ignoreCase = true) || name.endsWith(".localhost", ignoreCase = true)) return true
        val address =
            try {
                InetAddress.getByName(name)
            } catch (_: Exception) {
                return false
            }
        return address.isLoopbackAddress ||
            address.isAnyLocalAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            isUniqueLocal(address)
    }

    private fun isUniqueLocal(address: InetAddress): Boolean =
        address is Inet6Address && (address.address[0].toInt() and UNIQUE_LOCAL_MASK) == UNIQUE_LOCAL_PREFIX

    private const val UNIQUE_LOCAL_MASK = 0xFE
    private const val UNIQUE_LOCAL_PREFIX = 0xFC
}
