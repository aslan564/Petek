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

package az.petek.campaign.domain

import az.petek.campaign.testing.campaign
import az.petek.campaign.testing.settings
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** How many testers may be on a site that is open for testing but somebody else's. */
class OpenSiteRunTest {
    private fun tooMany(
        testers: Int,
        wave: Int?,
        roles: RoleQuota,
    ) = OpenSiteRun.hasTooManyTesters(campaign(settings = settings(testers = testers, roles = roles).copy(waveSize = wave)))

    @Test
    fun `without waves every tester is there at once`() {
        tooMany(10, null, RoleQuota(1, 3, 6)) shouldBe false
        tooMany(11, null, RoleQuota(1, 3, 7)) shouldBe true
    }

    @Test
    fun `whoever is alone in a role stays for every wave and counts on top of it`() {
        tooMany(40, 10, RoleQuota(1, 1, 38)) shouldBe true
        tooMany(40, 8, RoleQuota(1, 1, 38)) shouldBe false
        tooMany(40, 10, RoleQuota(0, 2, 38)) shouldBe false
    }

    @Test
    fun `a wave larger than the run holds only the run's testers`() {
        tooMany(10, 10, RoleQuota(1, 3, 6)) shouldBe false
        tooMany(5, 50, RoleQuota(1, 1, 3)) shouldBe false
        tooMany(40, Int.MAX_VALUE, RoleQuota(1, 1, 38)) shouldBe true
    }
}
