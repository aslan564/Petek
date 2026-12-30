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

package az.petek.ownership.domain

import java.net.URI

/** Remembers the hosts whose ownership was proved. */
interface OwnershipLedger {
    suspend fun find(host: String): OwnershipRecord?

    /** Stores [record], replacing an earlier one for the same host. */
    suspend fun save(record: OwnershipRecord)
}

/** Looks for the published proof of [OwnershipChallenge] for a target. Never throws for what it finds on the network. */
fun interface OwnershipProbe {
    suspend fun look(
        target: URI,
        challenge: OwnershipChallenge,
    ): ProofLook
}

/** Says whether every address of a host is local ([LocalAddresses]); a host that does not resolve is not local. */
fun interface HostLocality {
    suspend fun isLocal(host: String): Boolean

    /** Whether a connection to [host] could end at a local address: one is enough, unlike for [isLocal]. */
    suspend fun mayBeLocal(host: String): Boolean = isLocal(host)
}

/** The ownership token of a host; the same for every machine that shares the key it is derived from. */
fun interface OwnershipTokens {
    fun tokenFor(host: String): OwnershipToken
}
