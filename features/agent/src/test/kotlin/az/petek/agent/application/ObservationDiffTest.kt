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

package az.petek.agent.application

import az.petek.browser.domain.PageSnapshot
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class ObservationDiffTest {
    @Test
    fun `the same address with different text is one sentence and a new address is not`() {
        val before = page("https://staging.portal.test/home", "Azərbaycan")
        val after = page("https://staging.portal.test/home#top", "English")

        val sentence = ObservationDiff.sentence(before, after).shouldNotBeNull()

        sentence shouldContain "The address stayed the same."
        sentence shouldContain "English"
        sentence shouldContain "Azərbaycan"
        ObservationDiff.sentence(before, page("https://staging.portal.test/other", "English")).shouldBeNull()
        ObservationDiff.sentence(before, before).shouldBeNull()
    }

    @Test
    fun `a new line that was only part of an old line still counts as new text`() {
        val before = page("https://staging.portal.test/home", "Switch to English\nWelcome")
        val after = page("https://staging.portal.test/home", "English\nWelcome")

        val sentence = ObservationDiff.sentence(before, after).shouldNotBeNull()

        sentence shouldContain "New text: English."
        sentence shouldContain "Text no longer shown: Switch to English."
    }

    private fun page(
        url: String,
        text: String,
    ) = PageSnapshot(url, "Portal", emptyList(), text)
}
