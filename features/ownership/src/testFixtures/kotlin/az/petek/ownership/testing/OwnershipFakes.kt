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

package az.petek.ownership.testing

import az.petek.core.time.HarnessClock
import az.petek.ownership.application.SiteOwnership
import az.petek.ownership.domain.HostLocality
import az.petek.ownership.domain.OpenTestingLook
import az.petek.ownership.domain.OpenTestingPermission
import az.petek.ownership.domain.OpenTestingProbe
import az.petek.ownership.domain.OpenTestingSource
import az.petek.ownership.domain.OwnershipChallenge
import az.petek.ownership.domain.OwnershipLedger
import az.petek.ownership.domain.OwnershipMethod
import az.petek.ownership.domain.OwnershipProbe
import az.petek.ownership.domain.OwnershipRecord
import az.petek.ownership.domain.OwnershipToken
import az.petek.ownership.domain.OwnershipTokens
import az.petek.ownership.domain.ProofLook
import az.petek.ownership.domain.SiteHosts
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** [OwnershipLedger] in memory. */
class InMemoryOwnershipLedger : OwnershipLedger {
    private val records = ConcurrentHashMap<String, OwnershipRecord>()

    override suspend fun find(host: String): OwnershipRecord? = records[host]

    override suspend fun save(record: OwnershipRecord) {
        records[record.host] = record
    }

    fun all(): List<OwnershipRecord> = records.values.sortedBy { it.host }
}

/** Finds the proof by [found] (null: never finds it) and records every target it was asked about. */
class ScriptedOwnershipProbe(
    @Volatile var found: OwnershipMethod? = OwnershipMethod.WELL_KNOWN_FILE,
) : OwnershipProbe {
    val looks: MutableList<URI> = CopyOnWriteArrayList()

    override suspend fun look(
        target: URI,
        challenge: OwnershipChallenge,
    ): ProofLook {
        looks += target
        return found?.let { ProofLook.Found(it) } ?: ProofLook.Missing(listOf("${challenge.fileUrl}: HTTP 404"))
    }
}

/** Local exactly for the hosts in [local]. */
class FixedHostLocality(
    private val local: Set<String> = emptySet(),
) : HostLocality {
    override suspend fun isLocal(host: String): Boolean = host in local
}

/** Open for testing exactly the hosts in [open], without what is [closed] there; records every target it was asked about. */
class FixedOpenTesting(
    private val open: Set<String>,
    private val closed: List<String> = emptyList(),
) : OpenTestingProbe {
    val looks: MutableList<URI> = CopyOnWriteArrayList()

    override suspend fun look(target: URI): OpenTestingLook {
        looks += target
        val host = SiteHosts.of(target)
        if (host !in open) return OpenTestingLook.NotOpen(listOf("the list of sites open for testing: $host is not on it"))
        return OpenTestingLook.Open(
            OpenTestingPermission(host, OpenTestingSource.LIST, URI("https://$host/about"), closed = closed),
        )
    }
}

/** The same all-zero token for every host. */
object ZeroOwnershipTokens : OwnershipTokens {
    override fun tokenFor(host: String): OwnershipToken = OwnershipToken("0".repeat(32))
}

/** Builds a [SiteOwnership] from fakes for tests of the layers above it. */
object OwnershipTestKit {
    /** Every site is proved to be the caller's (the probe always finds the file), nothing is local. */
    fun owned(clock: HarnessClock): SiteOwnership = siteOwnership(clock, ScriptedOwnershipProbe())

    /** No site is proved (the probe never finds the proof); only [local] hosts are exempt. */
    fun unowned(
        clock: HarnessClock,
        local: Set<String> = emptySet(),
    ): SiteOwnership = siteOwnership(clock, ScriptedOwnershipProbe(found = null), local)

    fun siteOwnership(
        clock: HarnessClock,
        probe: OwnershipProbe,
        local: Set<String> = emptySet(),
        ledger: OwnershipLedger = InMemoryOwnershipLedger(),
        openTesting: OpenTestingProbe = OpenTestingProbe.NONE,
    ): SiteOwnership = SiteOwnership(ZeroOwnershipTokens, ledger, probe, FixedHostLocality(local), clock, openTesting = openTesting)

    /** No site is proved, but every host in [hosts] is open for testing, as its page `https://<host>/about` shows. */
    fun openForTesting(
        clock: HarnessClock,
        vararg hosts: String,
        closed: List<String> = emptyList(),
    ): SiteOwnership = siteOwnership(clock, ScriptedOwnershipProbe(found = null), openTesting = FixedOpenTesting(hosts.toSet(), closed))
}
