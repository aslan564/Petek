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
import az.petek.campaign.domain.DbQuery
import az.petek.campaign.domain.DefaultCampaignValidator
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

class DbChecksTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `a db check and the run's db_checks are read with their expectations`() {
        val campaign = YamlCampaignSource().load(write(campaign()))

        val db =
            campaign.steps
                .single()
                .assertions
                .single() as AssertionSpec.Db
        db.source shouldBe "employee"
        db.params shouldContainExactly mapOf("email" to "{self.email}")
        db.rows shouldBe 1
        db.equals shouldContainExactly mapOf("status" to "ACTIVE")
        db.matches shouldContainExactly mapOf("hire_date" to "^\\d{4}-\\d{2}-\\d{2}$")
        db.within shouldBe 20.seconds
        val check = campaign.dbChecks.single()
        check.name shouldBe "every tester is active"
        check.scenarioStep shouldBe "db_check:every tester is active"
        check.spec.source shouldBe "auth"
        check.spec.equals shouldContainExactly mapOf("n" to "3")
        DefaultCampaignValidator().validate(campaign, emptySet()).shouldBeEmpty()
    }

    @Test
    fun `parameters that are missing or unused, a bad regex and a bad source name are refused`() {
        val yaml =
            campaign()
                .replace("lower(:email)", "lower(:mail)")
                .replace("source: employee", "source: Employee-DB")
                .replace("\"^\\\\d{4}-\\\\d{2}-\\\\d{2}$\"", "\"([\"")
        val messages = messages(yaml)

        messages.any { "uses :mail, which params does not give" in it } shouldBe true
        messages.any { "params.email is not used" in it } shouldBe true
        messages.any { "matches.hire_date is not a valid regular expression" in it } shouldBe true
        messages.any { "source 'Employee-DB'" in it } shouldBe true
    }

    @Test
    fun `a write, a long wait and an impossible row count are refused`() {
        val messages =
            messages(
                campaign()
                    .replace("select status, hire_date", "delete from employees where 1 = 1 and status = 'x' or hire_date")
                    .replace("within_s: 20", "within_s: 600")
                    .replace("rows: 1", "rows: 0"),
            )

        messages.any { "not read-only" in it || "must be a select" in it } shouldBe true
        messages.any { "within_s is at most 120" in it } shouldBe true
        messages.any { "rows: 0 cannot hold together" in it } shouldBe true
    }

    @Test
    fun `db_checks cannot name a tester's own fields, which they have none of`() {
        val messages = messages(campaign().replace("like 'u%@test.example'", "= '{self.email}'"))

        messages.any { "{self.email} needs a tester or an event" in it } shouldBe true
    }

    @Test
    fun `a public target cannot use db checks`() {
        val messages = messages(campaign().replace("http://127.0.0.1:8080", "https://staging.example.com"))

        messages.any { "db and db_checks run only when campaign.target is a loopback or private host" in it } shouldBe true
    }

    @Test
    fun `parameters are bound in order, a Postgres cast stays, and quoted text is left alone`() {
        val bound =
            DbQuery.bind(
                "select id::text from t where email = :email and note = 'a :b {c}' and id = {last_id} and tag = '{last_id}'",
                mapOf("email" to "{self.email}"),
            ) { "<$it>" } as DbQuery.Binding.Refused

        bound.problem shouldContain "placeholder must stand alone"
        val ok =
            DbQuery.bind(
                "select id::text from t where email = :email and note = 'a :b' and id = {last_id} and tag = '{last_id}' and e2 = :email",
                mapOf("email" to "{self.email}"),
            ) { "<$it>" } as DbQuery.Binding.Bound

        ok.statement shouldBe "select id::text from t where email = ? and note = 'a :b' and id = ? and tag = ? and e2 = ?"
        ok.values.map { it.label to it.value } shouldContainExactly
            listOf(
                ":email" to "<{self.email}>",
                "{last_id}" to "<{last_id}>",
                "{last_id}" to "<{last_id}>",
                ":email" to "<{self.email}>",
            )
    }

    private fun messages(yaml: String): List<String> =
        DefaultCampaignValidator().validate(YamlCampaignSource().load(write(yaml)), emptySet()).map { it.message }

    private fun write(yaml: String): Path = dir.resolve("app.yaml").also { Files.writeString(it, yaml) }

    private fun campaign(): String =
        """
        campaign:
          target: http://127.0.0.1:8080
          testers: 3
          seed: 1
          tenant: none
          roles: {user: 3}
          registration: {self: 3}
          budget: {max_steps_per_agent: 5, max_minutes: 5}
        steps:
          - id: saved
            actor: user
            assert:
              - db:
                  source: employee
                  query: |
                    select status, hire_date from employees where lower(email) = lower(:email)
                  params: {email: "{self.email}"}
                  expect:
                    rows: 1
                    equals: {status: ACTIVE}
                    matches: {hire_date: "^\\d{4}-\\d{2}-\\d{2}$"}
                  within_s: 20
        db_checks:
          - name: every tester is active
            source: auth
            query: "select count(*) as n from users where status = 'ACTIVE' and email like 'u%@test.example'"
            expect: {equals: {n: 3}}
        """.trimIndent()
}
