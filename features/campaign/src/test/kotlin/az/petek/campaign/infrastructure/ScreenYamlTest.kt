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

import az.petek.campaign.domain.AssertionSpec.InView
import az.petek.campaign.domain.DefaultCampaignValidator
import az.petek.campaign.domain.ScenarioStep
import az.petek.campaign.domain.ScreenSize
import az.petek.core.error.PetekException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/** A step's own window size (`screen`) and the check of what a visitor sees in it (`in_view`). */
class ScreenYamlTest {
    @TempDir
    lateinit var dir: Path

    private fun load(
        screen: String,
        check: String = "count: {selector: li, equals: 1}",
    ): ScenarioStep {
        val file = dir.resolve("app.yaml")
        Files.writeString(
            file,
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
                $screen
                assert:
                  - $check
            """.trimIndent(),
        )
        val campaign = YamlCampaignSource().load(file)
        DefaultCampaignValidator().validate(campaign, emptySet()).shouldBeEmpty()
        return campaign.steps.single()
    }

    private fun refused(
        screen: String,
        check: String = "count: {selector: li, equals: 1}",
    ): String = shouldThrow<PetekException> { load(screen, check) }.message.orEmpty()

    @Test
    fun `a step says how large its window is, and none leaves it as it is`() {
        load("screen: 390x844").screen shouldBe ScreenSize(390, 844)
        load("screen: \"1280 x 720\"").screen shouldBe ScreenSize(1280, 720)
        load("on_fail: continue").screen shouldBe null
    }

    @Test
    fun `a size that is none is refused with an example and the bounds`() {
        listOf("phone", "390", "39x84", "390x84400", "-390x844").forEach { written ->
            refused("screen: $written") shouldContain
                "must be a window size such as 390x844, each side 200 to 5000, was '$written'"
        }
    }

    @Test
    fun `what must be in the window is a text, or a selector when it is written like one`() {
        load("screen: 390x844", "in_view: Save changes").assertions shouldBe listOf(InView("Save changes", null, 5.seconds))
        listOf("#save", "[data-testid=\\\"save\\\"]", "button.primary", "role=button[name=Save]").forEach { selector ->
            load("screen: 390x844", "in_view: \"$selector\"").assertions shouldBe
                listOf(InView(null, selector.replace("\\", ""), 5.seconds))
        }
        load("screen: 390x844", "in_view: {text: \"#12\", within_s: 2}").assertions shouldBe listOf(InView("#12", null, 2.seconds))
    }

    @Test
    fun `a check of the window without its element is refused`() {
        refused("screen: 390x844", "in_view: {text: a, selector: b}") shouldContain "needs exactly one of text or selector"
        // An unquoted '#' begins a comment.
        refused("screen: 390x844", "in_view: #save") shouldContain "needs its parameters"
        shouldThrow<AssertionError> { load("screen: 390x844", "in_view: \"\"") }.message.orEmpty() shouldContain
            "needs exactly one of text or selector"
    }
}
