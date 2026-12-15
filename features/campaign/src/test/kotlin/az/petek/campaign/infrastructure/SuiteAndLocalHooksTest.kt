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

package az.petek.campaign.infrastructure

import az.petek.campaign.domain.AssertionSpec
import az.petek.campaign.domain.CampaignValidationException
import az.petek.campaign.domain.DefaultCampaignValidator
import az.petek.campaign.domain.ReadOnlySql
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class SuiteAndLocalHooksTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `a local campaign keeps before_run and a select`() {
        val file = write(localCampaign)
        val campaign = YamlCampaignSource().load(file)
        campaign.settings.beforeRun
            .single()
            .argv shouldContainExactly listOf("./reset-db.sh")
        campaign.settings.afterRun
            .single()
            .argv shouldContainExactly listOf("./check.sh", "--once")
        val sql =
            campaign.steps
                .single()
                .assertions
                .single() as AssertionSpec.Sql
        sql.query shouldBe "select count(*) from orders"
        sql.equals shouldBe "1"
        DefaultCampaignValidator().validate(campaign, emptySet()).let { issues ->
            issues.map { it.message }.none { "loopback" in it } shouldBe true
        }
    }

    @Test
    fun `a public target cannot name a local command or a sql check`() {
        val campaign = YamlCampaignSource().load(write(localCampaign.replace("http://127.0.0.1:8080", "https://staging.example.com")))
        val messages = DefaultCampaignValidator().validate(campaign, emptySet()).map { it.message }
        messages.any { "loopback" in it } shouldBe true
    }

    @Test
    fun `a write is not a read-only query`() {
        ReadOnlySql.problem("delete from orders") shouldContain "select"
        ReadOnlySql.problem("select 1; select 2") shouldContain "one statement"
    }

    @Test
    fun `words and marks inside a quoted value are data, not statements`() {
        ReadOnlySql.problem("select count(*) from orders where status = 'update'") shouldBe null
        ReadOnlySql.problem("select count(*) from notes where body = 'a; b -- c'") shouldBe null
        ReadOnlySql.problem("select count(*) from notes where body = 'it''s'") shouldBe null
        ReadOnlySql.problem("select 1 from orders where id = 'x'; delete from orders") shouldContain "one statement"
        ReadOnlySql.problem("select 1 from orders where id = 'x") shouldContain "quote"
    }

    @Test
    fun `a suite lists scenario files and their own before_run`() {
        val scenario = write(localCampaign, "register.yaml")
        val suite =
            dir.resolve("nightly.yaml").also {
                Files.writeString(
                    it,
                    """
                    suite:
                      name: nightly
                    scenarios:
                      - ${scenario.fileName}
                      - file: ${scenario.fileName}
                        before_run: ["./reset-db.sh"]
                    """.trimIndent(),
                )
            }
        val loaded = YamlSuiteSource().load(suite)
        loaded.name shouldBe "nightly"
        loaded.scenarios.map { it.file.fileName.toString() } shouldContainExactly listOf("register.yaml", "register.yaml")
        loaded.scenarios[0].beforeRun.size shouldBe 0
        loaded.scenarios[1]
            .beforeRun
            .single()
            .argv shouldContainExactly listOf("./reset-db.sh")
    }

    @Test
    fun `a missing scenario file is refused`() {
        val suite =
            dir.resolve("missing.yaml").also {
                Files.writeString(
                    it,
                    """
                    suite:
                      name: nightly
                    scenarios:
                      - gone.yaml
                    """.trimIndent(),
                )
            }
        shouldThrow<CampaignValidationException> { YamlSuiteSource().load(suite) }.issues.single().message shouldContain "does not exist"
    }

    private fun write(
        yaml: String,
        name: String = "app.yaml",
    ): Path = dir.resolve(name).also { Files.writeString(it, yaml.trimIndent()) }

    private val localCampaign =
        """
        campaign:
          target: http://127.0.0.1:8080
          testers: 1
          seed: 1
          tenant: none
          roles: {user: 1}
          registration: {guest: 1}
          budget: {max_steps_per_agent: 5, max_minutes: 5}
          before_run: ["./reset-db.sh"]
          after_run:
            - ["./check.sh", "--once"]
        steps:
          - id: stored
            actor: user
            assert:
              - sql: {query: "select count(*) from orders", equals: 1}
        """.trimIndent()
}
