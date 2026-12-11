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

import az.petek.app.config.PetekConfig
import az.petek.app.config.ResolvedAccount
import az.petek.app.config.ResolvedTarget
import az.petek.campaign.domain.TargetSpec
import az.petek.core.security.Secret
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.net.URI
import java.nio.file.Path

class DoctorConfigurationTest {
    private val site = URI("https://stage.shop.example")

    private fun config(vararg accounts: ResolvedAccount) =
        PetekConfig(
            target = site,
            identitySecret = Secret("doctor-configuration-test-secret"),
            evidenceDir = Path.of("evidence"),
            targets = listOf(ResolvedTarget(TargetSpec("shop", site), null, accounts.toList())),
        )

    @Test
    fun `an account whose password equals its login is named, because its login is masked wherever it is shown`() {
        val row =
            Doctor.configurationValid(
                config(
                    ResolvedAccount("admin", "owner@shop.example", Secret("owner@shop.example"), null),
                    ResolvedAccount("viewer", "viewer@shop.example", Secret("another-password"), null),
                ),
            )

        row.status shouldBe CheckStatus.OK
        row.detail shouldContain "the password of account 'admin' (shop) equals its login"
        row.detail shouldNotContain "viewer"
        row.detail shouldNotContain "owner@shop.example"
    }

    @Test
    fun `accounts with their own passwords add nothing`() {
        val row = Doctor.configurationValid(config(ResolvedAccount("admin", "owner@shop.example", Secret("another-password"), null)))

        row.detail shouldNotContain "equals its login"
    }
}
