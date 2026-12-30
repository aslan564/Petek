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
import az.petek.campaign.domain.DefaultCampaignValidator
import az.petek.core.error.PetekException
import az.petek.core.model.KnownIssue
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate

/** `known_issue: {id, reason, until}` beside one check of `assert`, or in a `db_checks` entry. */
class KnownIssueYamlTest {
    @TempDir
    lateinit var dir: Path

    private val note = "known_issue: {id: BUG-12, reason: \"Ad yerinə nömrə çıxır\", until: 2027-01-31}"
    private val issue = KnownIssue("BUG-12", "Ad yerinə nömrə çıxır", LocalDate.of(2027, 1, 31))

    @Test
    fun `the note belongs to its own check, not to the others of the step`() {
        val campaign = YamlCampaignSource().load(write(campaign(note)))

        val (named, other) = campaign.steps.single().assertions
        named.type shouldBe "visible_text"
        named.knownIssue shouldBe issue
        other.knownIssue shouldBe null
        campaign.dbChecks
            .single()
            .spec.knownIssue shouldBe issue
        DefaultCampaignValidator().validate(campaign, emptySet()).shouldBeEmpty()
    }

    @Test
    fun `every kind of check can carry a note`() {
        val checks =
            listOf(
                "not_visible: {text: x}",
                "oracle: {path: /test/x}",
                "http_status: {path: /x, equals: 200}",
                "count: {selector: li, equals: 1}",
                "saved_once: {text: x, within_s: 5}",
                "download: {name_matches: 'x$', min_bytes: 1}",
                "download: {}",
                "in_view: {text: x}",
                "latency_max: {ms: 100}",
                "only_one_succeeds: {request: \"POST /x\"}",
                "sql: {query: \"select 1\", equals: 1}",
                "db: {query: \"select 1\"}",
            )

        checks.forEach { check ->
            val spec: AssertionSpec =
                YamlCampaignSource()
                    .load(write(campaign(note).replace("visible_text: {text: \"Satış şöbəsi\"}", check)))
                    .steps
                    .single()
                    .assertions
                    .first()
            check.substringBefore(':') shouldBe spec.type
            spec.knownIssue shouldBe issue
        }
    }

    @Test
    fun `a note without its last day, reason or id is refused, so it can never hide a defect for ever`() {
        refused("known_issue: {id: BUG-12, reason: x}") shouldContain "until"
        refused("known_issue: {id: BUG-12, until: 2027-01-31}") shouldContain "reason"
        refused("known_issue: {reason: x, until: 2027-01-31}") shouldContain "'id'"
        refused("known_issue: {id: BUG-12, reason: x, until: next week}") shouldContain "must be a day such as 2027-01-31"
        refused("known_issue: BUG-12") shouldContain "known_issue"
        refused("known_issues: {id: BUG-12, reason: x, until: 2027-01-31}") shouldContain "single assertion"
    }

    @Test
    fun `a blank reason is a validation problem`() {
        val campaign = YamlCampaignSource().load(write(campaign("known_issue: {id: BUG-12, reason: \" \", until: 2027-01-31}")))

        DefaultCampaignValidator().validate(campaign, emptySet()).single().message shouldContain "known_issue.reason must be 1 to 300"
    }

    private fun refused(note: String): String =
        shouldThrow<PetekException> { YamlCampaignSource().load(write(campaign(note))) }.message.orEmpty()

    private fun write(yaml: String): Path = dir.resolve("app.yaml").also { Files.writeString(it, yaml) }

    private fun campaign(note: String): String =
        """
        campaign:
          target: http://127.0.0.1:8080
          testers: 1
          seed: 1
          tenant: none
          roles: {user: 1}
          registration: {self: 1}
          budget: {max_steps_per_agent: 5, max_minutes: 5}
        steps:
          - id: read
            actor: user
            assert:
              - visible_text: {text: "Satış şöbəsi"}
                $note
              - visible_text: {text: "Profil"}
        db_checks:
          - name: names are stored
            query: "select 1"
            known_issue: {id: BUG-12, reason: "Ad yerinə nömrə çıxır", until: 2027-01-31}
        """.trimIndent()
}
