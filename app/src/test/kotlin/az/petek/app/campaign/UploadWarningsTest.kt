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

package az.petek.app.campaign

import az.petek.agent.application.UploadFolder
import az.petek.campaign.infrastructure.YamlCampaignSource
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/** A missing test file is said before the run, not at the tester's upload an hour into it. */
class UploadWarningsTest {
    @TempDir
    lateinit var dir: Path

    private fun warnings(): List<String> {
        val file = dir.resolve("campaign.yaml")
        Files.writeString(
            file,
            """
            campaign:
              name: uploads
              testers: 3
              seed: 42
              departments: [IT]
              roles: {admin: 1, manager: 1, employee: 1}
              registration: {invite: 1, company_code: 1}
              budget: {max_steps_per_agent: 5, max_minutes: 2}
            target_profile:
              flows:
                attach:
                  params: [file]
                  steps:
                    - if_visible:
                        selector: "#open"
                        then:
                          - upload: {selector: "#file", file: "{args.file}"}
                photo:
                  - upload: {selector: "#photo", file: "face.png"}
            steps:
              - id: named
                actor: employee[*]
                run: {function: attach, args: {file: "report.pdf"}}
              - id: own
                actor: employee[*]
                run: {function: attach, args: {file: "{self.agent_id}.pdf"}}
              - id: photo
                actor: employee[*]
                run: photo
            """.trimIndent(),
        )
        val campaign = YamlCampaignSource(URI("https://staging.portal.test")).load(file)
        return UploadWarnings.of(campaign, UploadFolder(Files.createDirectories(dir.resolve("uploads"))))
    }

    @Test
    fun `every missing file whose name is known now is named with its step, and nothing once they are there`() {
        val missing = warnings()

        missing shouldHaveSize 2
        missing[0] shouldContain "step 'named'"
        missing[0] shouldContain "there is no test file 'report.pdf'"
        missing[1] shouldContain "face.png"

        Files.writeString(dir.resolve("uploads/report.pdf"), "x")
        Files.writeString(dir.resolve("uploads/face.png"), "x")
        warnings() shouldBe emptyList()
    }
}
